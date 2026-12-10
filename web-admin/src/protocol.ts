/**
 * Client-side mirror of the server wire protocol.
 * Kept structurally identical to `server/src/protocol.ts`; in a monorepo with
 * project references this file would be `export * from '@hamama/server/protocol'`.
 */

export type MessageKind = 'text' | 'image' | 'voice' | 'system';
export type ModerationState = 'visible' | 'hidden' | 'removed';

export interface User {
  id: string;
  pseudonym: string;
  avatarSeed: number;
  createdAt: string;
  lastSeenAt: string;
  trustScore: number;
}

export interface Room {
  id: string;
  slug: string;
  titleAr: string;
  introAr: string;
  isDefault: boolean;
}

export interface Reaction { emoji: string; count: number; mine: boolean }

export interface Message {
  id: string;
  roomId: string;
  kind: MessageKind;
  body: string;
  mediaUrl: string | null;
  author: { id: string; pseudonym: string; avatarSeed: number } | null;
  replyTo: { id: string; excerpt: string; pseudonym: string } | null;
  reactions: Reaction[];
  moderation: ModerationState;
  createdAt: string;
  editedAt: string | null;
}

export interface CrisisResource {
  id: number;
  countryCode: string;
  labelAr: string;
  contact: string;
  url: string | null;
}

export interface Lobby {
  rooms: Room[];
  crisis: CrisisResource[];
  intro: {
    titleAr: string;
    taglineAr: string;
    stepsAr: string[];
    rulesAr: string[];
  };
}

export interface SessionResponse {
  token: string;
  user: User;
  deviceSecret?: string;
  storage: 'postgres' | 'memory';
}

export type ServerFrame =
  | { t: 'ready'; me: User; room: Room; onlineCount: number; crisis: CrisisResource[] }
  | { t: 'history'; messages: Message[]; truncated: boolean }
  | { t: 'message'; message: Message }
  | { t: 'message:removed'; id: string; moderation: ModerationState }
  | { t: 'presence'; onlineCount: number }
  | { t: 'typing'; userId: string; pseudonym: string; typing: boolean }
  | { t: 'identity'; me: User }
  | { t: 'error'; code: string; messageAr: string; retryAfter?: number }
  | { t: 'rtc:offer' | 'rtc:answer' | 'rtc:ice'; from: string; pseudonym: string; sdp?: unknown; candidate?: unknown };

export interface ReportRow {
  id: string;
  messageId: string;
  reporterId: string | null;
  reason: string;
  note: string | null;
  status: string;
  createdAt: string;
  messageExcerpt: string | null;
  authorPseudonym: string | null;
}

export const LIMITS = { bodyMax: 2000, pseudonymMin: 3, pseudonymMax: 24 } as const;
