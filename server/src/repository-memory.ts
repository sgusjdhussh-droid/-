/**
 * In-memory repository — for `npm run dev` without Postgres, for the automated
 * tests, and for demoing the UI. Mirrors PgRepository semantics exactly, including
 * idempotent inserts on client_id and toggle-style reactions, so behaviour that
 * passes here also passes against the real database.
 */
import { randomUUID } from 'node:crypto';
import type {
  CrisisResource,
  Message,
  ModerationState,
  ReportReason,
  ReportStatus,
  Room,
  User,
} from './protocol.js';
import type { NewMessage, ReportRow, Repository, UpsertUserInput } from './repository.js';

interface MsgRow {
  id: bigint;
  roomId: string;
  authorId: string;
  kind: Message['kind'];
  body: string;
  mediaUrl: string | null;
  replyTo: string | null;
  clientId: string | null;
  moderation: ModerationState;
  createdAt: string;
}

interface ReportInternal {
  id: string;
  messageId: string;
  reporterId: string | null;
  reason: ReportReason;
  note: string | null;
  status: ReportStatus;
  createdAt: string;
}

const DEFAULT_ROOM: Room = {
  id: '00000000-0000-4000-8000-000000000001',
  slug: 'general',
  titleAr: 'الغرفة العامة',
  introAr: 'كلنا هنا مجهولين. احكي اللي مضايقك، واسمع حد تاني.',
  isDefault: true,
};

export class MemoryRepository implements Repository {
  readonly kind = 'memory' as const;

  private users = new Map<string, User & { deviceHash: string; banned?: boolean }>();
  private byDevice = new Map<string, string>();
  private messages: MsgRow[] = [];
  private nextId = 1n;
  private reactions = new Map<string, Map<string, Set<string>>>(); // msgId → emoji → users
  private reports: ReportInternal[] = [];
  private events: { userId: string; action: string; at: number }[] = [];
  private crisis: CrisisResource[] = [
    { id: 1, countryCode: 'EG', labelAr: 'خط نجدة الصحة النفسية (مصر)', contact: '08008880700', url: null },
    { id: 2, countryCode: 'SA', labelAr: 'الاستشارات النفسية (السعودية)', contact: '937', url: null },
  ];

  async init(): Promise<void> {
    /* nothing to warm */
  }

  async upsertUser(input: UpsertUserInput): Promise<User> {
    const existing = this.byDevice.get(input.deviceHash);
    if (existing) {
      const user = this.users.get(existing)!;
      user.lastSeenAt = new Date().toISOString();
      return this.publicUser(user);
    }
    const now = new Date().toISOString();
    const user: User & { deviceHash: string } = {
      id: randomUUID(),
      deviceHash: input.deviceHash,
      pseudonym: input.pseudonym,
      avatarSeed: input.avatarSeed,
      createdAt: now,
      lastSeenAt: now,
      trustScore: 0,
      mutedUntil: null,
    };
    this.users.set(user.id, user);
    this.byDevice.set(input.deviceHash, user.id);
    return this.publicUser(user);
  }

  async getUser(id: string): Promise<User | null> {
    const u = this.users.get(id);
    return u ? this.publicUser(u) : null;
  }

  async findUserByPseudonym(pseudonym: string): Promise<User | null> {
    for (const u of this.users.values()) if (u.pseudonym === pseudonym) return this.publicUser(u);
    return null;
  }

  async setPseudonym(userId: string, pseudonym: string, avatarSeed: number): Promise<User> {
    const u = this.users.get(userId);
    if (!u) throw new Error('user not found');
    u.pseudonym = pseudonym;
    u.avatarSeed = avatarSeed;
    return this.publicUser(u);
  }

  async touchUser(): Promise<void> {
    /* no-op: presence is tracked in the socket hub */
  }

  async defaultRoom(): Promise<Room> {
    return DEFAULT_ROOM;
  }

  async listRooms(): Promise<Room[]> {
    return [DEFAULT_ROOM];
  }

  async history(roomId: string, opts: { afterId?: string; limit: number }) {
    const after = opts.afterId ? BigInt(opts.afterId) : null;
    const all = this.messages
      .filter((m) => m.roomId === roomId && m.moderation !== 'removed')
      .filter((m) => (after === null ? true : m.id > after))
      .sort((a, b) => (a.id < b.id ? 1 : -1));
    const truncated = all.length > opts.limit;
    const page = all.slice(0, opts.limit).reverse();
    return { messages: page.map((m) => this.toMessage(m)), truncated };
  }

  async getMessage(id: string): Promise<Message | null> {
    const row = this.messages.find((m) => m.id === BigInt(id));
    return row ? this.toMessage(row) : null;
  }

  async insertMessage(input: NewMessage, moderation: ModerationState = 'visible'): Promise<Message> {
    const duplicate = input.clientId
      ? this.messages.find((m) => m.authorId === input.authorId && m.clientId === input.clientId)
      : undefined;
    if (duplicate) return this.toMessage(duplicate);

    const row: MsgRow = {
      id: this.nextId++,
      roomId: input.roomId,
      authorId: input.authorId,
      kind: input.kind,
      body: input.body,
      mediaUrl: input.mediaUrl ?? null,
      replyTo: input.replyTo ?? null,
      clientId: input.clientId,
      moderation,
      createdAt: new Date().toISOString(),
    };
    this.messages.push(row);
    return this.toMessage(row);
  }

  async setModeration(messageId: string, state: ModerationState): Promise<void> {
    const row = this.messages.find((m) => m.id === BigInt(messageId));
    if (row) row.moderation = state;
  }

  async toggleReaction(messageId: string, userId: string, emoji: string): Promise<Message | null> {
    let byEmoji = this.reactions.get(messageId);
    if (!byEmoji) {
      byEmoji = new Map();
      this.reactions.set(messageId, byEmoji);
    }
    const users = byEmoji.get(emoji) ?? new Set<string>();
    if (users.has(userId)) users.delete(userId);
    else users.add(userId);
    if (users.size === 0) byEmoji.delete(emoji);
    else byEmoji.set(emoji, users);
    return this.getMessage(messageId);
  }

  async insertReport(input: {
    messageId: string;
    reporterId: string | null;
    reason: ReportReason;
    note?: string | null;
  }): Promise<void> {
    const dup = this.reports.some(
      (r) => r.messageId === input.messageId && r.reporterId === input.reporterId,
    );
    if (dup) return;
    this.reports.push({
      id: randomUUID(),
      messageId: input.messageId,
      reporterId: input.reporterId,
      reason: input.reason,
      note: input.note ?? null,
      status: 'open',
      createdAt: new Date().toISOString(),
    });
  }

  async listReports(status: ReportStatus | 'all', limit: number): Promise<ReportRow[]> {
    return this.reports
      .filter((r) => status === 'all' || r.status === status)
      .sort((a, b) => {
        // Self-harm is triaged first, then newest.
        const aw = a.reason === 'self_harm' ? 0 : 1;
        const bw = b.reason === 'self_harm' ? 0 : 1;
        return aw - bw || (a.createdAt < b.createdAt ? 1 : -1);
      })
      .slice(0, limit)
      .map((r) => {
        const msg = this.messages.find((m) => m.id === BigInt(r.messageId));
        const author = msg ? this.users.get(msg.authorId) : undefined;
        return {
          id: r.id,
          messageId: r.messageId,
          reporterId: r.reporterId,
          reason: r.reason,
          note: r.note,
          status: r.status,
          createdAt: r.createdAt,
          messageExcerpt: msg?.body?.slice(0, 140) ?? null,
          authorPseudonym: author?.pseudonym ?? null,
        };
      });
  }

  async setReportStatus(reportId: string, status: ReportStatus): Promise<void> {
    const r = this.reports.find((x) => x.id === reportId);
    if (r) r.status = status;
  }

  async countRecentEvents(userId: string, action: string, windowSeconds: number): Promise<number> {
    const cutoff = Date.now() - windowSeconds * 1000;
    return this.events.filter((e) => e.userId === userId && e.action === action && e.at > cutoff)
      .length;
  }

  async recordEvent(userId: string, action: string): Promise<void> {
    this.events.push({ userId, action, at: Date.now() });
  }

  async setBan(userId: string, banned: boolean): Promise<void> {
    const u = this.users.get(userId);
    if (u) u.banned = banned;
  }

  async crisisResources(countryCode: string | null): Promise<CrisisResource[]> {
    return countryCode ? this.crisis.filter((c) => c.countryCode === countryCode) : this.crisis;
  }

  /* ── helpers ─────────────────────────────────────────────────────────────── */

  private publicUser(u: User): User {
    const { ...rest } = u as User;
    return { ...rest };
  }

  private toMessage(row: MsgRow): Message {
    const author = this.users.get(row.authorId);
    const parent = row.replyTo ? this.messages.find((m) => m.id === BigInt(row.replyTo!)) : undefined;
    const parentAuthor = parent ? this.users.get(parent.authorId) : undefined;
    const byEmoji = this.reactions.get(String(row.id)) ?? new Map<string, Set<string>>();
    return {
      id: String(row.id),
      roomId: row.roomId,
      kind: row.kind,
      body: row.body,
      mediaUrl: row.mediaUrl,
      author: author
        ? { id: author.id, pseudonym: author.pseudonym, avatarSeed: author.avatarSeed }
        : null,
      replyTo: parent
        ? {
            id: String(parent.id),
            excerpt: parent.body.slice(0, 120),
            pseudonym: parentAuthor?.pseudonym ?? 'مجهول',
          }
        : null,
      reactions: [...byEmoji.entries()]
        .map(([emoji, users]) => ({ emoji, count: users.size, mine: false }))
        .sort((a, b) => b.count - a.count),
      moderation: row.moderation,
      createdAt: row.createdAt,
      editedAt: null,
    };
  }
}
