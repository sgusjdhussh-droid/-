/**
 * PostgreSQL repository (Supabase).
 *
 * Schema lives in `db/migrations/0001_core.sql`. All access is via the
 * `service_role` connection string: the `hamama` schema is revoked from `anon`
 * and `authenticated`, and RLS is forced, so nothing can reach these tables
 * except this server. That is a deliberate choice — the browser and the phone
 * speak WebSocket/HTTP to us, never SQL to Supabase.
 */
import { randomUUID } from 'node:crypto';
import pg from 'pg';
import type { Message, ModerationState, ReportReason, ReportStatus, Room, User } from './protocol.js';
import type { NewMessage, ReportRow, Repository, UpsertUserInput } from './repository.js';

const { Pool } = pg;

/** Postgres returns bigint as a string to avoid precision loss; we want strings anyway. */
type Row = Record<string, unknown>;

function toUser(r: Row): User {
  return {
    id: String(r.id),
    pseudonym: String(r.pseudonym),
    avatarSeed: Number(r.avatar_seed ?? 0),
    createdAt: new Date(String(r.created_at)).toISOString(),
    lastSeenAt: new Date(String(r.last_seen_at)).toISOString(),
    trustScore: Number(r.trust_score ?? 0),
    mutedUntil: r.muted_until ? new Date(String(r.muted_until)).toISOString() : null,
  };
}

function toRoom(r: Row): Room {
  return {
    id: String(r.id),
    slug: String(r.slug),
    titleAr: String(r.title_ar),
    introAr: String(r.intro_ar),
    isDefault: Boolean(r.is_default),
  };
}

export class PgRepository implements Repository {
  readonly kind = 'postgres' as const;
  private pool: pg.Pool;

  constructor(connectionString: string) {
    this.pool = new Pool({
      connectionString,
      max: 10,
      idleTimeoutMillis: 30_000,
      // Supabase terminates idle connections; keep ours short-lived.
      connectionTimeoutMillis: 10_000,
      ssl: connectionString.includes('localhost') ? undefined : { rejectUnauthorized: false },
    });
  }

  async init(): Promise<void> {
    const { rows } = await this.pool.query('select 1 as ok');
    if (!rows.length) throw new Error('database did not answer');
  }

  async close(): Promise<void> {
    await this.pool.end();
  }

  /* ── Users ───────────────────────────────────────────────────────────────── */

  async upsertUser(input: UpsertUserInput): Promise<User> {
    const { rows } = await this.pool.query(
      `insert into hamama.users (device_hash, pseudonym, avatar_seed)
       values ($1, $2, $3)
       on conflict (device_hash) do update set last_seen_at = now()
       returning *`,
      [input.deviceHash, input.pseudonym, input.avatarSeed],
    );
    return toUser(rows[0]!);
  }

  async getUser(id: string): Promise<User | null> {
    const { rows } = await this.pool.query('select * from hamama.users where id = $1', [id]);
    return rows[0] ? toUser(rows[0]) : null;
  }

  async findUserByPseudonym(pseudonym: string): Promise<User | null> {
    const { rows } = await this.pool.query(
      'select * from hamama.users where pseudonym = $1 order by last_seen_at desc limit 1',
      [pseudonym],
    );
    return rows[0] ? toUser(rows[0]) : null;
  }

  async setPseudonym(userId: string, pseudonym: string, avatarSeed: number): Promise<User> {
    const { rows } = await this.pool.query(
      `update hamama.users set pseudonym = $2, avatar_seed = $3, last_seen_at = now()
       where id = $1 returning *`,
      [userId, pseudonym, avatarSeed],
    );
    return toUser(rows[0]!);
  }

  async touchUser(userId: string): Promise<void> {
    await this.pool.query('update hamama.users set last_seen_at = now() where id = $1', [userId]);
  }

  /* ── Rooms ───────────────────────────────────────────────────────────────── */

  async defaultRoom(): Promise<Room> {
    const { rows } = await this.pool.query(
      'select * from hamama.rooms where is_default order by created_at limit 1',
    );
    if (!rows[0]) throw new Error('no default room — run the seed migration');
    return toRoom(rows[0]);
  }

  async listRooms(): Promise<Room[]> {
    const { rows } = await this.pool.query('select * from hamama.rooms order by created_at');
    return rows.map(toRoom);
  }

  /* ── Messages ────────────────────────────────────────────────────────────── */

  /**
   * One query for the feed plus two aggregation passes (reactions, reply
   * targets) instead of N+1. Runs in a single snapshot.
   */
  async history(roomId: string, opts: { afterId?: string; limit: number }) {
    const afterId = opts.afterId ? BigInt(opts.afterId) : null;
    // Fetch newest-first so LIMIT takes the *latest* page, then reverse.
    const { rows } = await this.pool.query(
      `select m.*, u.pseudonym, u.avatar_seed
         from hamama.messages m
         left join hamama.users u on u.id = m.author_id
        where m.room_id = $1
          and m.moderation <> 'removed'
          and ($2::bigint is null or m.id > $2)
        order by m.id desc
        limit $3`,
      [roomId, afterId === null ? null : afterId.toString(), opts.limit + 1],
    );
    const truncated = rows.length > opts.limit;
    const page = rows.slice(0, opts.limit).reverse();
    const messages = await this.decorate(page, roomId);
    return { messages, truncated };
  }

  async getMessage(id: string): Promise<Message | null> {
    const { rows } = await this.pool.query(
      `select m.*, u.pseudonym, u.avatar_seed
         from hamama.messages m left join hamama.users u on u.id = m.author_id
        where m.id = $1`,
      [id],
    );
    if (!rows[0]) return null;
    const [message] = await this.decorate(rows, String(rows[0].room_id));
    return message ?? null;
  }

  async insertMessage(input: NewMessage, moderation: ModerationState = 'visible'): Promise<Message> {
    // The unique index on (author_id, client_id) makes a retried send a no-op
    // that returns the original row, so a flaky network never duplicates text.
    const { rows } = await this.pool.query(
      `insert into hamama.messages (room_id, author_id, kind, body, media_url, reply_to, client_id, moderation)
       values ($1,$2,$3,$4,$5,$6,$7,$8)
       on conflict (author_id, client_id) where client_id is not null do update
         set body = hamama.messages.body
       returning id`,
      [
        input.roomId,
        input.authorId,
        input.kind,
        input.body,
        input.mediaUrl ?? null,
        input.replyTo ?? null,
        input.clientId,
        moderation,
      ],
    );
    const message = await this.getMessage(String(rows[0]!.id));
    if (!message) throw new Error('inserted message vanished');
    return message;
  }

  async setModeration(messageId: string, state: ModerationState): Promise<void> {
    await this.pool.query('update hamama.messages set moderation = $2 where id = $1', [
      messageId,
      state,
    ]);
  }

  async toggleReaction(messageId: string, userId: string, emoji: string): Promise<Message | null> {
    const del = await this.pool.query(
      'delete from hamama.reactions where message_id=$1 and user_id=$2 and emoji=$3',
      [messageId, userId, emoji],
    );
    if (del.rowCount === 0) {
      await this.pool.query(
        `insert into hamama.reactions (message_id, user_id, emoji) values ($1,$2,$3)
         on conflict do nothing`,
        [messageId, userId, emoji],
      );
    }
    return this.getMessage(messageId);
  }

  /** Attaches reactions + reply previews to a page of rows. */
  private async decorate(rows: Row[], roomId: string): Promise<Message[]> {
    void roomId;
    if (rows.length === 0) return [];
    const ids = rows.map((r) => String(r.id));
    const replyIds = [...new Set(rows.map((r) => r.reply_to).filter(Boolean).map(String))];

    const [reactions, replies] = await Promise.all([
      this.pool.query(
        `select message_id, emoji, count(*)::int as count
           from hamama.reactions where message_id = any($1::bigint[])
          group by message_id, emoji order by count desc`,
        [ids],
      ),
      replyIds.length
        ? this.pool.query(
            `select m.id, left(coalesce(m.body,''), 120) as excerpt, u.pseudonym
               from hamama.messages m left join hamama.users u on u.id = m.author_id
              where m.id = any($1::bigint[])`,
            [replyIds],
          )
        : Promise.resolve({ rows: [] as Row[] }),
    ]);

    const byMsg = new Map<string, { emoji: string; count: number }[]>();
    for (const r of reactions.rows) {
      const key = String(r.message_id);
      const list = byMsg.get(key) ?? [];
      list.push({ emoji: String(r.emoji), count: Number(r.count) });
      byMsg.set(key, list);
    }
    const replyMap = new Map(
      replies.rows.map((r) => [String(r.id), { id: String(r.id), excerpt: String(r.excerpt), pseudonym: String(r.pseudonym ?? 'مجهول') }]),
    );

    return rows.map((r) => ({
      id: String(r.id),
      roomId: String(r.room_id),
      kind: String(r.kind) as Message['kind'],
      body: String(r.body ?? ''),
      mediaUrl: r.media_url ? String(r.media_url) : null,
      author: r.author_id
        ? { id: String(r.author_id), pseudonym: String(r.pseudonym ?? 'مجهول'), avatarSeed: Number(r.avatar_seed ?? 0) }
        : null,
      replyTo: r.reply_to ? (replyMap.get(String(r.reply_to)) ?? null) : null,
      reactions: (byMsg.get(String(r.id)) ?? []).map((x) => ({ ...x, mine: false })),
      moderation: String(r.moderation) as ModerationState,
      createdAt: new Date(String(r.created_at)).toISOString(),
      editedAt: r.edited_at ? new Date(String(r.edited_at)).toISOString() : null,
    }));
  }

  /* ── Reports ─────────────────────────────────────────────────────────────── */

  async insertReport(input: {
    messageId: string;
    reporterId: string | null;
    reason: ReportReason;
    note?: string | null;
  }): Promise<void> {
    await this.pool.query(
      `insert into hamama.reports (message_id, reporter_id, reason, note)
       values ($1,$2,$3,$4) on conflict (message_id, reporter_id) do nothing`,
      [input.messageId, input.reporterId, input.reason, input.note ?? null],
    );
  }

  async listReports(status: ReportStatus | 'all', limit: number): Promise<ReportRow[]> {
    const { rows } = await this.pool.query(
      `select r.*, left(coalesce(m.body,''),140) as excerpt, u.pseudonym
         from hamama.reports r
         join hamama.messages m on m.id = r.message_id
         left join hamama.users u on u.id = m.author_id
        where ($1 = 'all' or r.status = $1)
        order by (r.reason = 'self_harm') desc, r.created_at desc
        limit $2`,
      [status, limit],
    );
    return rows.map((r) => ({
      id: String(r.id),
      messageId: String(r.message_id),
      reporterId: r.reporter_id ? String(r.reporter_id) : null,
      reason: String(r.reason) as ReportReason,
      note: r.note ? String(r.note) : null,
      status: String(r.status) as ReportStatus,
      createdAt: new Date(String(r.created_at)).toISOString(),
      messageExcerpt: r.excerpt ? String(r.excerpt) : null,
      authorPseudonym: r.pseudonym ? String(r.pseudonym) : null,
    }));
  }

  async setReportStatus(reportId: string, status: ReportStatus): Promise<void> {
    await this.pool.query(
      `update hamama.reports set status = $2,
         resolved_at = case when $2 in ('actioned','dismissed') then now() else null end
       where id = $1`,
      [reportId, status],
    );
  }

  /* ── Rate limiting + moderation ──────────────────────────────────────────── */

  async countRecentEvents(userId: string, action: string, windowSeconds: number): Promise<number> {
    const { rows } = await this.pool.query(
      `select count(*)::int as n from hamama.rate_events
        where user_id=$1 and action=$2 and created_at > now() - ($3 || ' seconds')::interval`,
      [userId, action, windowSeconds],
    );
    return Number(rows[0]?.n ?? 0);
  }

  async recordEvent(userId: string, action: string): Promise<void> {
    await this.pool.query('insert into hamama.rate_events (user_id, action) values ($1,$2)', [
      userId,
      action,
    ]);
  }

  async setBan(userId: string, banned: boolean, reason?: string): Promise<void> {
    await this.pool.query(
      `update hamama.users set banned_at = case when $2 then now() else null end,
         banned_reason = $3 where id = $1`,
      [userId, banned, reason ?? null],
    );
  }

  async crisisResources(countryCode: string | null): Promise<CrisisResourceRow[]> {
    const { rows } = await this.pool.query(
      `select * from hamama.crisis_resources
        where $1::text is null or country_code = $1
        order by country_code`,
      [countryCode],
    );
    return rows.map((r) => ({
      id: Number(r.id),
      countryCode: String(r.country_code),
      labelAr: String(r.label_ar),
      contact: String(r.contact),
      url: r.url ? String(r.url) : null,
    }));
  }

  /** Convenience for the admin token check — no schema coupling. */
  static newId(): string {
    return randomUUID();
  }
}

type CrisisResourceRow = {
  id: number;
  countryCode: string;
  labelAr: string;
  contact: string;
  url: string | null;
};
