/**
 * Hamama wire protocol — the single source of truth shared by the Node backend,
 * the React web client, and (mirrored by hand) the Kotlin client.
 *
 * Anonymous by design: a client never has a name, phone number or email. It has
 * an opaque session token bound to a `User` row that only an admin can unmask,
 * and a self-chosen pseudonym that it can rotate at will.
 */

export type MessageKind = 'text' | 'image' | 'voice' | 'system';
export type ModerationState = 'visible' | 'hidden' | 'removed';
export type ReportReason =
  | 'harassment'
  | 'self_harm'
  | 'spam'
  | 'hate'
  | 'sexual'
  | 'violence'
  | 'other';
export type ReportStatus = 'open' | 'reviewing' | 'actioned' | 'dismissed';

export interface User {
  id: string;
  pseudonym: string;
  avatarSeed: number;
  createdAt: string;
  lastSeenAt: string;
  trustScore: number;
  /** Present on the profile payload; never sent for other users. */
  mutedUntil?: string | null;
}
export type PublicUser = Pick<User, 'id' | 'pseudonym' | 'avatarSeed'>;

export interface Room {
  id: string;
  slug: string;
  titleAr: string;
  introAr: string;
  isDefault: boolean;
}

export interface Reaction {
  emoji: string;
  count: number;
  /** True when the caller is one of the reactors. */
  mine: boolean;
}

export interface Message {
  id: string;
  roomId: string;
  kind: MessageKind;
  body: string;
  mediaUrl: string | null;
  /** Denormalised so a bubble never needs a second round-trip. */
  author: PublicUser | null;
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

/* ── Client → server socket frames ──────────────────────────────────────────── */

export interface JoinFrame {
  t: 'join';
  /** Incremental sync: only messages newer than this id are sent. */
  afterId?: string;
}

export interface SendFrame {
  t: 'send';
  /** Client-generated UUID; makes retries idempotent. */
  clientId: string;
  body: string;
  replyTo?: string;
  kind?: Extract<MessageKind, 'text'>;
}

export interface ReactFrame {
  t: 'react';
  messageId: string;
  emoji: string;
}

export interface TypingFrame {
  t: 'typing';
  typing: boolean;
}

export interface ReportFrame {
  t: 'report';
  messageId: string;
  reason: ReportReason;
  note?: string;
}

export interface RotateIdentityFrame {
  t: 'rotate';
  /** Omit to get a server-generated pseudonym. */
  pseudonym?: string;
}

/** WebRTC voice room signalling — the server never touches media, only SDP/ICE. */
export interface RtcOfferFrame {
  t: 'rtc:offer';
  to: string;
  sdp: unknown;
}
export interface RtcAnswerFrame {
  t: 'rtc:answer';
  to: string;
  sdp: unknown;
}
export interface RtcIceFrame {
  t: 'rtc:ice';
  to: string;
  candidate: unknown;
}

export type ClientFrame =
  | JoinFrame
  | SendFrame
  | ReactFrame
  | TypingFrame
  | ReportFrame
  | RotateIdentityFrame
  | RtcOfferFrame
  | RtcAnswerFrame
  | RtcIceFrame;

/* ── Server → client frames ─────────────────────────────────────────────────── */

export interface ReadyFrame {
  t: 'ready';
  me: User;
  room: Room;
  onlineCount: number;
  crisis: CrisisResource[];
}

export interface HistoryFrame {
  t: 'history';
  messages: Message[];
  /** True when the room had more backlog than one page. */
  truncated: boolean;
}

export interface MessageFrame {
  t: 'message';
  message: Message;
}

export interface MessageRemovedFrame {
  t: 'message:removed';
  id: string;
  moderation: ModerationState;
}

export interface PresenceFrame {
  t: 'presence';
  onlineCount: number;
}

export interface TypingBroadcastFrame {
  t: 'typing';
  userId: string;
  pseudonym: string;
  typing: boolean;
}

export interface IdentityFrame {
  t: 'identity';
  me: User;
}

export interface ErrorFrame {
  t: 'error';
  code: string;
  messageAr: string;
  /** Rate-limit retry hint, in seconds. */
  retryAfter?: number;
}

export interface RtcSignalFrame {
  t: 'rtc:offer' | 'rtc:answer' | 'rtc:ice';
  from: string;
  pseudonym: string;
  sdp?: unknown;
  candidate?: unknown;
}

export type ServerFrame =
  | ReadyFrame
  | HistoryFrame
  | MessageFrame
  | MessageRemovedFrame
  | PresenceFrame
  | TypingBroadcastFrame
  | IdentityFrame
  | ErrorFrame
  | RtcSignalFrame;

/* ── Limits ─────────────────────────────────────────────────────────────────── */

export const LIMITS = {
  bodyMax: 2000,
  pseudonymMin: 3,
  pseudonymMax: 24,
  messagePerMinute: 6,
  reportsPerDay: 20,
  historyPage: 80,
} as const;
