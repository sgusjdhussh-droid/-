/**
 * The room hub: one public room, everyone sees everyone, nobody knows anyone.
 *
 * Fan-out is a flat broadcast to every socket in the room. That is the simplest
 * thing that can work and it matches the product: a single shared conversation.
 * When Hamama grows past a few thousand concurrent sockets this is the exact
 * layer to shard, and nothing above it changes.
 */
import { WebSocket } from 'ws';
import type { Config } from './config.js';
import { avatarSeedFrom, generatePseudonym, sanitizePseudonym } from './identity.js';
import { LIMITS, type ClientFrame, type Message, type ServerFrame, type User } from './protocol.js';
import { RateLimiter, autoFlagForReview, detectCrisis, scrubPII } from './safety.js';
import type { Repository } from './repository.js';

export interface HubDeps {
  repo: Repository;
  config: Config;
  /** Optional hook so the HTTP layer can push a "someone needs help" ping. */
  onCrisisFlag?: (info: { messageId: string; userId: string }) => void;
}

interface Conn {
  ws: WebSocket;
  user: User;
  roomId: string;
  typing: boolean;
  alive: boolean;
}

export class RoomHub {
  private conns = new Map<WebSocket, Conn>();
  private byUser = new Map<string, Set<WebSocket>>();
  private limiter: RateLimiter;
  private heartbeat: NodeJS.Timeout | null = null;

  constructor(private readonly deps: HubDeps) {
    this.limiter = new RateLimiter(LIMITS.messagePerMinute, 60_000);
  }

  /* ── lifecycle ───────────────────────────────────────────────────────────── */

  start(): void {
    // Dropping dead sockets is not optional: without it presence numbers drift
    // upward forever and broadcasts write to closed handles.
    this.heartbeat = setInterval(() => {
      for (const conn of this.conns.values()) {
        if (!conn.alive) {
          conn.ws.terminate();
          continue;
        }
        conn.alive = false;
        try {
          conn.ws.ping();
        } catch {
          conn.ws.terminate();
        }
      }
      this.limiter.prune();
    }, 30_000);
  }

  stop(): void {
    if (this.heartbeat) clearInterval(this.heartbeat);
    this.heartbeat = null;
  }

  onlineCount(): number {
    return this.conns.size;
  }

  /* ── connection ──────────────────────────────────────────────────────────── */

  async attach(ws: WebSocket, userId: string): Promise<void> {
    const user = await this.deps.repo.getUser(userId);
    if (!user) {
      this.send(ws, { t: 'error', code: 'unknown_user', messageAr: 'الجلسة انتهت، افتح التطبيق تاني.' });
      ws.close(4001, 'unknown user');
      return;
    }
    const room = await this.deps.repo.defaultRoom();
    const conn: Conn = { ws, user, roomId: room.id, typing: false, alive: true };
    this.conns.set(ws, conn);
    const set = this.byUser.get(user.id) ?? new Set<WebSocket>();
    set.add(ws);
    this.byUser.set(user.id, set);

    ws.on('pong', () => {
      conn.alive = true;
    });
    ws.on('message', (data) => void this.onFrame(conn, data.toString()));
    ws.on('close', () => this.detach(ws));
    ws.on('error', () => this.detach(ws));

    const crisis = await this.deps.repo.crisisResources(null);
    this.send(ws, {
      t: 'ready',
      me: user,
      room,
      onlineCount: this.conns.size,
      crisis,
    });
    void this.deps.repo.touchUser(user.id);
    this.broadcastPresence();
  }

  private detach(ws: WebSocket): void {
    const conn = this.conns.get(ws);
    if (!conn) return;
    this.conns.delete(ws);
    const set = this.byUser.get(conn.user.id);
    set?.delete(ws);
    if (set && set.size === 0) this.byUser.delete(conn.user.id);
    if (conn.typing) this.broadcast({ t: 'typing', userId: conn.user.id, pseudonym: conn.user.pseudonym, typing: false }, ws);
    this.broadcastPresence();
  }

  /* ── frames ──────────────────────────────────────────────────────────────── */

  private async onFrame(conn: Conn, raw: string): Promise<void> {
    let frame: ClientFrame;
    try {
      frame = JSON.parse(raw) as ClientFrame;
    } catch {
      this.send(conn.ws, { t: 'error', code: 'bad_json', messageAr: 'رسالة غير مفهومة.' });
      return;
    }
    // A banned user keeps their socket but cannot write.
    const banned = await this.isBanned(conn.user.id);
    if (banned && frame.t !== 'join') {
      this.send(conn.ws, { t: 'error', code: 'banned', messageAr: 'تم إيقاف حسابك.' });
      return;
    }

    try {
      switch (frame.t) {
        case 'join':
          return await this.onJoin(conn, frame.afterId);
        case 'send':
          return await this.onSend(conn, frame);
        case 'react':
          return await this.onReact(conn, frame);
        case 'typing':
          return this.onTyping(conn, frame.typing);
        case 'report':
          return await this.onReport(conn, frame);
        case 'rotate':
          return await this.onRotate(conn, frame.pseudonym);
        case 'rtc:offer':
        case 'rtc:answer':
        case 'rtc:ice':
          return this.onRtc(conn, frame);
        default:
          this.send(conn.ws, { t: 'error', code: 'unknown_frame', messageAr: 'طلب غير معروف.' });
      }
    } catch (err) {
      console.error('[hub] frame failed', frame.t, err);
      this.send(conn.ws, { t: 'error', code: 'server_error', messageAr: 'حصل خطأ، جرّب تاني.' });
    }
  }

  private async onJoin(conn: Conn, afterId?: string): Promise<void> {
    const { messages, truncated } = await this.deps.repo.history(conn.roomId, {
      afterId,
      limit: LIMITS.historyPage,
    });
    // Reactions on history need to know which ones are the caller's.
    const mine = messages.map((m) => ({
      ...m,
      reactions: m.reactions.map((r) => ({ ...r, mine: false })),
    }));
    this.send(conn.ws, { t: 'history', messages: mine, truncated });
  }

  private async onSend(conn: Conn, frame: { clientId: string; body: string; replyTo?: string }): Promise<void> {
    const raw = typeof frame.body === 'string' ? frame.body : '';
    const body = scrubPII(raw).trim();

    if (!body) {
      this.send(conn.ws, { t: 'error', code: 'empty', messageAr: 'اكتب حاجة الأول.' });
      return;
    }
    if (body.length > LIMITS.bodyMax) {
      this.send(conn.ws, {
        t: 'error',
        code: 'too_long',
        messageAr: `الرسالة طويلة أوي (الحد ${LIMITS.bodyMax} حرف).`,
      });
      return;
    }
    if (!frame.clientId || typeof frame.clientId !== 'string') {
      this.send(conn.ws, { t: 'error', code: 'no_client_id', messageAr: 'معرّف الرسالة ناقص.' });
      return;
    }

    // Two-layer anti-flood: cheap in-process window, then the durable table.
    const wait = this.limiter.take(conn.user.id);
    if (wait > 0) {
      this.send(conn.ws, {
        t: 'error',
        code: 'rate_limited',
        messageAr: `استنى ${wait} ثانية قبل ما تبعت تاني.`,
        retryAfter: wait,
      });
      return;
    }
    const recent = await this.deps.repo.countRecentEvents(conn.user.id, 'message', 60);
    if (recent >= LIMITS.messagePerMinute) {
      this.send(conn.ws, {
        t: 'error',
        code: 'rate_limited',
        messageAr: 'بتبعت بسرعة أوي، خد نفس وارجع.',
        retryAfter: 60,
      });
      return;
    }

    const signal = detectCrisis(body);
    const message = await this.deps.repo.insertMessage({
      roomId: conn.roomId,
      authorId: conn.user.id,
      kind: 'text',
      body,
      replyTo: frame.replyTo ?? null,
      clientId: frame.clientId,
    });
    await this.deps.repo.recordEvent(conn.user.id, 'message');

    this.broadcast({ t: 'message', message });
    if (conn.typing) this.onTyping(conn, false);

    // Distress never auto-hides the message. It opens a review ticket and tells
    // the author, privately, that help exists.
    const flag = autoFlagForReview(signal);
    if (flag && message.id) {
      await this.deps.repo.insertReport({
        messageId: message.id,
        reporterId: null,
        reason: flag,
        note: `auto:${signal.matches.join(',')}${signal.urgent ? ':urgent' : ''}`,
      });
      this.deps.onCrisisFlag?.({ messageId: message.id, userId: conn.user.id });
      const crisis = await this.deps.repo.crisisResources(null);
      this.send(conn.ws, {
        t: 'error',
        code: 'support_available',
        messageAr:
          'إحنا سامعينك. اللي بتحسه تقيل ومش لازم تعدّي بيه لوحدك. لو في خطر على نفسك دلوقتي، كلم حد من الأرقام دي: ' +
          crisis.map((c) => `${c.labelAr}: ${c.contact}`).join(' — '),
      });
    }
  }

  private async onReact(conn: Conn, frame: { messageId: string; emoji: string }): Promise<void> {
    const emoji = String(frame.emoji ?? '').slice(0, 8);
    if (!emoji || !frame.messageId) return;
    const wait = this.limiter.take(`react:${conn.user.id}`);
    if (wait > 0) return;
    const updated = await this.deps.repo.toggleReaction(String(frame.messageId), conn.user.id, emoji);
    if (updated) this.broadcast({ t: 'message', message: updated });
  }

  private onTyping(conn: Conn, typing: boolean): void {
    const next = Boolean(typing);
    if (conn.typing === next) return;
    conn.typing = next;
    this.broadcast(
      { t: 'typing', userId: conn.user.id, pseudonym: conn.user.pseudonym, typing: next },
      conn.ws,
    );
  }

  private async onReport(
    conn: Conn,
    frame: { messageId: string; reason: Message['kind'] extends never ? never : string; note?: string },
  ): Promise<void> {
    const allowed = new Set(['harassment', 'self_harm', 'spam', 'hate', 'sexual', 'violence', 'other']);
    if (!allowed.has(frame.reason)) {
      this.send(conn.ws, { t: 'error', code: 'bad_reason', messageAr: 'سبب الإبلاغ غير معروف.' });
      return;
    }
    const recent = await this.deps.repo.countRecentEvents(conn.user.id, 'report', 86_400);
    if (recent >= LIMITS.reportsPerDay) {
      this.send(conn.ws, { t: 'error', code: 'rate_limited', messageAr: 'بلّغت كتير النهاردة.' });
      return;
    }
    await this.deps.repo.insertReport({
      messageId: frame.messageId,
      reporterId: conn.user.id,
      reason: frame.reason as never,
      note: frame.note ? String(frame.note).slice(0, 500) : null,
    });
    await this.deps.repo.recordEvent(conn.user.id, 'report');
    this.send(conn.ws, { t: 'error', code: 'report_received', messageAr: 'وصلنا بلاغك، شكراً إنك بتساعد تحافظ على المكان.' });
  }

  private async onRotate(conn: Conn, pseudonym?: string): Promise<void> {
    const desired = pseudonym
      ? sanitizePseudonym(pseudonym, LIMITS.pseudonymMin, LIMITS.pseudonymMax)
      : null;
    if (pseudonym && !desired) {
      this.send(conn.ws, {
        t: 'error',
        code: 'bad_pseudonym',
        messageAr: `الاسم لازم يكون بين ${LIMITS.pseudonymMin} و${LIMITS.pseudonymMax} حرف ومن غير روابط.`,
      });
      return;
    }
    const finalName = desired ?? generatePseudonym();
    const user = await this.deps.repo.setPseudonym(
      conn.user.id,
      finalName,
      avatarSeedFrom(finalName + conn.user.id),
    );
    conn.user = user;
    this.send(conn.ws, { t: 'identity', me: user });
  }

  private onRtc(conn: Conn, frame: { t: 'rtc:offer' | 'rtc:answer' | 'rtc:ice'; to: string; sdp?: unknown; candidate?: unknown }): void {
    // Peer-to-peer only: the server relays signalling and never records media.
    const targets = this.byUser.get(frame.to);
    if (!targets) {
      this.send(conn.ws, { t: 'error', code: 'peer_offline', messageAr: 'الطرف التاني مش موجود.' });
      return;
    }
    for (const ws of targets) {
      this.send(ws, {
        t: frame.t,
        from: conn.user.id,
        pseudonym: conn.user.pseudonym,
        sdp: frame.sdp,
        candidate: frame.candidate,
      } as ServerFrame);
    }
  }

  /* ── plumbing ────────────────────────────────────────────────────────────── */

  private async isBanned(userId: string): Promise<boolean> {
    if (this.deps.repo.kind !== 'postgres') return false;
    const user = await this.deps.repo.getUser(userId);
    return Boolean((user as (User & { banned_at?: string }) | null)?.banned_at);
  }

  private broadcastPresence(): void {
    this.broadcast({ t: 'presence', onlineCount: this.conns.size });
  }

  broadcast(frame: ServerFrame, except?: WebSocket): void {
    const payload = JSON.stringify(frame);
    for (const [ws] of this.conns) {
      if (ws === except) continue;
      if (ws.readyState === WebSocket.OPEN) ws.send(payload);
    }
  }

  pushToUser(userId: string, frame: ServerFrame): void {
    const payload = JSON.stringify(frame);
    for (const ws of this.byUser.get(userId) ?? []) {
      if (ws.readyState === WebSocket.OPEN) ws.send(payload);
    }
  }

  private send(ws: WebSocket, frame: ServerFrame): void {
    if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify(frame));
  }
}
