/**
 * useRoom — owns the socket lifecycle for the client.
 *
 * Deliberately hand-rolled instead of pulling a socket library: the reconnect
 * policy is a product decision here (back off gently, keep what the user typed,
 * re-sync only what was missed via `afterId`), and it is ~100 lines.
 */
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type { CrisisResource, Message, ServerFrame, User } from './protocol';

export type ConnState = 'idle' | 'connecting' | 'open' | 'reconnecting' | 'closed';

export interface Notice {
  kind: 'support' | 'warn' | 'error';
  text: string;
  at: number;
  /** Dismissable notices (support cards) vs. transient errors. */
  sticky: boolean;
}

const LAST_ID_KEY = 'hamama.lastMessageId';

export function useRoom(token: string | null) {
  const [state, setState] = useState<ConnState>('idle');
  const [messages, setMessages] = useState<Message[]>([]);
  const [me, setMe] = useState<User | null>(null);
  const [online, setOnline] = useState(0);
  const [crisis, setCrisis] = useState<CrisisResource[]>([]);
  const [typingWho, setTypingWho] = useState<string | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);

  const wsRef = useRef<WebSocket | null>(null);
  const retryRef = useRef(0);
  const timerRef = useRef<number | null>(null);
  const closedByUs = useRef(false);
  const typingTimer = useRef<number | null>(null);

  const pushNotice = useCallback((n: Omit<Notice, 'at'>) => {
    setNotice({ ...n, at: Date.now() });
  }, []);

  const applyIncoming = useCallback((incoming: Message[]) => {
    setMessages((prev) => {
      const byId = new Map(prev.map((m) => [m.id, m]));
      for (const m of incoming) byId.set(m.id, m);
      // The wire id is a bigint string; sort numerically, not lexically, or
      // "10" lands before "9".
      const merged = [...byId.values()].sort((a, b) => {
        const x = BigInt(a.id);
        const y = BigInt(b.id);
        return x < y ? -1 : x > y ? 1 : 0;
      });
      return merged.slice(-400); // keep the DOM bounded
    });
  }, []);

  useEffect(() => {
    if (!token) return;
    closedByUs.current = false;
    let disposed = false;

    const connect = () => {
      if (disposed) return;
      setState(retryRef.current === 0 ? 'connecting' : 'reconnecting');
      const proto = location.protocol === 'https:' ? 'wss' : 'ws';
      // Browsers cannot set headers on a WebSocket, so the token travels in the
      // subprotocol slot: ['hamama', token]. The server reads it from
      // Sec-WebSocket-Protocol and echoes 'hamama' back.
      const ws = new WebSocket(`${proto}://${location.host}/ws`, ['hamama', token]);
      wsRef.current = ws;

      /**
       * The session token cannot ride in a browser WebSocket header, so it goes
       * in the subprotocol slot, which the server reads as the bearer token.
       */
      ws.onopen = () => {
        retryRef.current = 0;
        setState('open');
        ws.send(JSON.stringify({ t: 'join' }));
        const afterId = sessionStorage.getItem(LAST_ID_KEY);
        if (afterId) ws.send(JSON.stringify({ t: 'join', afterId }));
      };

      ws.onmessage = (ev) => {
        let frame: ServerFrame;
        try {
          frame = JSON.parse(ev.data as string) as ServerFrame;
        } catch {
          return;
        }
        switch (frame.t) {
          case 'ready':
            setMe(frame.me);
            setOnline(frame.onlineCount);
            setCrisis(frame.crisis);
            break;
          case 'history':
            applyIncoming(frame.messages);
            break;
          case 'message':
            applyIncoming([frame.message]);
            sessionStorage.setItem(LAST_ID_KEY, frame.message.id);
            break;
          case 'message:removed':
            setMessages((prev) =>
              frame.moderation === 'removed'
                ? prev.filter((m) => m.id !== frame.id)
                : prev.map((m) => (m.id === frame.id ? { ...m, moderation: frame.moderation } : m)),
            );
            break;
          case 'presence':
            setOnline(frame.onlineCount);
            break;
          case 'typing':
            setTypingWho(frame.typing ? frame.pseudonym : null);
            if (typingTimer.current) window.clearTimeout(typingTimer.current);
            if (frame.typing) {
              typingTimer.current = window.setTimeout(() => setTypingWho(null), 3000);
            }
            break;
          case 'identity':
            setMe(frame.me);
            break;
          case 'error':
            if (frame.code === 'support_available' || frame.code === 'report_received') {
              pushNotice({ kind: 'support', text: frame.messageAr, sticky: true });
            } else if (frame.code === 'rate_limited') {
              pushNotice({ kind: 'warn', text: frame.messageAr, sticky: false });
            } else {
              pushNotice({ kind: 'error', text: frame.messageAr, sticky: false });
            }
            break;
        }
      };

      ws.onclose = () => {
        if (disposed || closedByUs.current) {
          setState('closed');
          return;
        }
        // Exponential backoff capped at 20s, with jitter so a hundred phones
        // coming back from a network blip do not stampede the server.
        const attempt = retryRef.current++;
        const delay = Math.min(20_000, 800 * 2 ** attempt) + Math.random() * 400;
        setState('reconnecting');
        timerRef.current = window.setTimeout(connect, delay);
      };

      ws.onerror = () => ws.close();
    };

    connect();

    return () => {
      disposed = true;
      closedByUs.current = true;
      if (timerRef.current) window.clearTimeout(timerRef.current);
      if (typingTimer.current) window.clearTimeout(typingTimer.current);
      wsRef.current?.close();
      wsRef.current = null;
    };
  }, [token, applyIncoming, pushNotice]);

  /* ── actions ─────────────────────────────────────────────────────────────── */

  const send = useCallback(
    (body: string, replyTo?: string) => {
      const ws = wsRef.current;
      if (!ws || ws.readyState !== WebSocket.OPEN) {
        pushNotice({ kind: 'error', text: 'النت وقع. بنحاول نوصل تاني…', sticky: false });
        return false;
      }
      ws.send(
        JSON.stringify({
          t: 'send',
          // crypto.randomUUID makes the retry idempotent server-side.
          clientId: crypto.randomUUID(),
          body,
          replyTo,
        }),
      );
      return true;
    },
    [pushNotice],
  );

  const react = useCallback((messageId: string, emoji: string) => {
    const ws = wsRef.current;
    if (ws?.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ t: 'react', messageId, emoji }));
    }
  }, []);

  const setTyping = useCallback((typing: boolean) => {
    const ws = wsRef.current;
    if (ws?.readyState === WebSocket.OPEN) ws.send(JSON.stringify({ t: 'typing', typing }));
  }, []);

  const report = useCallback((messageId: string, reason: string) => {
    const ws = wsRef.current;
    if (ws?.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ t: 'report', messageId, reason }));
    }
  }, []);

  const rotate = useCallback((pseudonym?: string) => {
    const ws = wsRef.current;
    if (ws?.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ t: 'rotate', pseudonym }));
    }
  }, []);

  return useMemo(
    () => ({
      state,
      messages,
      me,
      online,
      crisis,
      typingWho,
      notice,
      dismissNotice: () => setNotice(null),
      send,
      react,
      setTyping,
      report,
      rotate,
    }),
    [state, messages, me, online, crisis, typingWho, notice, send, react, setTyping, report, rotate],
  );
}
