/**
 * The room itself: one feed, one composer, no names that identify anyone.
 * Presence and typing are shown because they make the space feel alive; nothing
 * here reveals *who* anyone is.
 */
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { LIMITS, type Message } from './protocol';
import type { useRoom } from './useRoom';

const QUICK_REACTIONS = ['🤍', '🫂', '😢', '💪', '😂'];

/** Deterministic pastel avatar per user, so a person is visually stable in-session. */
function avatarStyle(seed: number): React.CSSProperties {
  const hue = (seed * 137.508) % 360;
  return {
    background: `linear-gradient(150deg, hsl(${hue} 62% 62%), hsl(${(hue + 28) % 360} 66% 52%))`,
  };
}

function timeAr(iso: string): string {
  const d = new Date(iso);
  return d.toLocaleTimeString('ar-EG', { hour: '2-digit', minute: '2-digit' });
}

function MessageRow({
  m,
  mine,
  onReact,
  onReply,
  onReport,
}: {
  m: Message;
  mine: boolean;
  onReact: (id: string, emoji: string) => void;
  onReply: (m: Message) => void;
  onReport: (id: string) => void;
}) {
  return (
    <article className={`msg${mine ? ' mine' : ''}`} aria-label={`رسالة من ${m.author?.pseudonym ?? 'مجهول'}`}>
      <div className="avatar" style={avatarStyle(m.author?.avatarSeed ?? 0)} aria-hidden>
        {(m.author?.pseudonym ?? '؟').trim().charAt(0)}
      </div>
      <div className="bubble-wrap">
        <div className="who">{mine ? 'انت' : m.author?.pseudonym ?? 'مجهول'}</div>
        <div className="bubble">
          {m.replyTo && (
            <div className="reply-quote">
              <strong>{m.replyTo.pseudonym}:</strong> {m.replyTo.excerpt}
            </div>
          )}
          {m.body}
        </div>
        <div className="meta">
          <span className="time">{timeAr(m.createdAt)}</span>
          {m.reactions.length > 0 && (
            <div className="reactions">
              {m.reactions.map((r) => (
                <button
                  key={r.emoji}
                  className={`reaction${r.mine ? ' mine' : ''}`}
                  onClick={() => onReact(m.id, r.emoji)}
                  aria-label={`${r.count} تفاعل ${r.emoji}`}
                >
                  {r.emoji} {r.count}
                </button>
              ))}
            </div>
          )}
          <div className="react-bar">
            {QUICK_REACTIONS.map((emoji) => (
              <button key={emoji} onClick={() => onReact(m.id, emoji)} aria-label={`تفاعل ${emoji}`}>
                {emoji}
              </button>
            ))}
            <button onClick={() => onReply(m)} aria-label="رد">↩</button>
            {!mine && (
              <button onClick={() => onReport(m.id)} aria-label="إبلاغ" title="إبلاغ">
                ⚑
              </button>
            )}
          </div>
        </div>
      </div>
    </article>
  );
}

export function Room({ room }: { room: ReturnType<typeof useRoom> }) {
  const { messages, me, online, typingWho, notice, dismissNotice, send, react, setTyping, report } = room;
  const [draft, setDraft] = useState('');
  const [replyTo, setReplyTo] = useState<Message | null>(null);
  const feedRef = useRef<HTMLDivElement>(null);
  const stickToBottom = useRef(true);
  const typingSent = useRef(false);

  // Keep the newest message in view unless the user has scrolled up to read.
  useLayoutEffect(() => {
    const el = feedRef.current;
    if (el && stickToBottom.current) el.scrollTop = el.scrollHeight;
  }, [messages, typingWho]);

  const onScroll = () => {
    const el = feedRef.current;
    if (!el) return;
    stickToBottom.current = el.scrollHeight - el.scrollTop - el.clientHeight < 80;
  };

  // Tell the room you are typing, at most once per 2s, and stop when idle.
  useEffect(() => {
    if (!draft) {
      if (typingSent.current) {
        setTyping(false);
        typingSent.current = false;
      }
      return;
    }
    if (!typingSent.current) {
      setTyping(true);
      typingSent.current = true;
    }
    const t = window.setTimeout(() => {
      setTyping(false);
      typingSent.current = false;
    }, 2500);
    return () => window.clearTimeout(t);
  }, [draft, setTyping]);

  const submit = () => {
    const text = draft.trim();
    if (!text) return;
    if (text.length > LIMITS.bodyMax) return;
    if (send(text, replyTo?.id)) {
      setDraft('');
      setReplyTo(null);
      stickToBottom.current = true;
    }
  };

  const over = draft.length > LIMITS.bodyMax;

  return (
    <div className="room">
      {notice && (
        <div className={`banner ${notice.kind}`} role="status">
          <div style={{ display: 'flex', gap: 10, alignItems: 'flex-start' }}>
            <span style={{ flex: 1 }}>{notice.text}</span>
            <button onClick={dismissNotice} aria-label="إغلاق" style={{ fontSize: 16, lineHeight: 1 }}>
              ×
            </button>
          </div>
        </div>
      )}

      <div className="feed" ref={feedRef} onScroll={onScroll} aria-live="polite">
        <div className="day-sep">الغرفة العامة · {online} موجودين دلوقتي</div>
        {messages.length === 0 && (
          <p className="empty">الغرفة لسه فاضية. ابدأ انت — قول حاجة عن يومك.</p>
        )}
        {messages.map((m) => (
          <MessageRow
            key={m.id}
            m={m}
            mine={m.author?.id === me?.id}
            onReact={react}
            onReply={setReplyTo}
            onReport={(id) => {
              report(id, 'other');
            }}
          />
        ))}
      </div>

      <div className="composer">
        <div className="typing">{typingWho ? `${typingWho} بيكتب…` : '\u00A0'}</div>
        {replyTo && (
          <div className="reply-preview">
            <span>بترد على {replyTo.author?.pseudonym ?? 'مجهول'}: {replyTo.body.slice(0, 60)}</span>
            <button onClick={() => setReplyTo(null)} aria-label="إلغاء الرد">
              ×
            </button>
          </div>
        )}
        <div className="composer-row">
          <textarea
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey) {
                e.preventDefault();
                submit();
              }
            }}
            placeholder="اكتب اللي في دماغك… (Enter يبعت)"
            rows={1}
            aria-label="نص الرسالة"
          />
          <button className="send" onClick={submit} disabled={!draft.trim() || over} aria-label="إرسال">
            ➤
          </button>
        </div>
        {draft.length > LIMITS.bodyMax * 0.8 && (
          <div className={`counter${over ? ' over' : ''}`}>
            {draft.length} / {LIMITS.bodyMax}
          </div>
        )}
      </div>
    </div>
  );
}
