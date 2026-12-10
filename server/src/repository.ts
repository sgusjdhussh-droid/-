/**
 * Repository contract. Two implementations exist:
 *  - PgRepository   → production (Supabase Postgres)
 *  - MemoryRepository → local demo / CI without a database
 *
 * Everything above this layer is database-agnostic, which is what lets the app
 * boot for a design review with zero infrastructure and still ship the same
 * code path to production.
 */
import type {
  CrisisResource,
  Message,
  ModerationState,
  PublicUser,
  ReportReason,
  ReportStatus,
  Room,
  User,
} from './protocol.js';

export interface NewMessage {
  roomId: string;
  authorId: string;
  kind: Message['kind'];
  body: string;
  mediaUrl?: string | null;
  replyTo?: string | null;
  clientId: string;
}

export interface UpsertUserInput {
  deviceHash: string;
  pseudonym: string;
  avatarSeed: number;
}

export interface ReportRow {
  id: string;
  messageId: string;
  reporterId: string | null;
  reason: ReportReason;
  note: string | null;
  status: ReportStatus;
  createdAt: string;
  messageExcerpt: string | null;
  authorPseudonym: string | null;
}

export interface Repository {
  readonly kind: 'postgres' | 'memory';
  init(): Promise<void>;

  /** Finds the anonymous user for a device hash, creating one on first contact. */
  upsertUser(input: UpsertUserInput): Promise<User>;
  getUser(id: string): Promise<User | null>;
  setPseudonym(userId: string, pseudonym: string, avatarSeed: number): Promise<User>;
  touchUser(userId: string): Promise<void>;

  defaultRoom(): Promise<Room>;
  listRooms(): Promise<Room[]>;

  history(roomId: string, opts: { afterId?: string; limit: number }): Promise<{
    messages: Message[];
    truncated: boolean;
  }>;
  /** Idempotent on (authorId, clientId). */
  insertMessage(input: NewMessage, moderation?: ModerationState): Promise<Message>;
  getMessage(id: string): Promise<Message | null>;
  setModeration(messageId: string, state: ModerationState): Promise<void>;

  /** Adds the reaction if absent, removes it if present. Returns the new state. */
  toggleReaction(messageId: string, userId: string, emoji: string): Promise<Message | null>;

  insertReport(input: {
    messageId: string;
    reporterId: string | null;
    reason: ReportReason;
    note?: string | null;
  }): Promise<void>;

  /** Counts a user's recent events of one action, for authoritative rate limits. */
  countRecentEvents(userId: string, action: string, windowSeconds: number): Promise<number>;
  recordEvent(userId: string, action: string): Promise<void>;

  crisisResources(countryCode: string | null): Promise<CrisisResource[]>;

  /** Admin surface. */
  listReports(status: ReportStatus | 'all', limit: number): Promise<ReportRow[]>;
  setReportStatus(reportId: string, status: ReportStatus): Promise<void>;
  setBan(userId: string, banned: boolean, reason?: string): Promise<void>;
  /** Returns the pseudonym-hashed user row for a moderation action. */
  findUserByPseudonym(pseudonym: string): Promise<User | null>;
}

export type { PublicUser };
