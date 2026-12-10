/**
 * App shell. Three states: the explainer, the room, and the moderation console.
 * The device secret is the user's whole account, so it lives in localStorage and
 * is never displayed or logged.
 */
import { useCallback, useEffect, useState } from 'react';
import { Admin } from './Admin';
import { Intro } from './Intro';
import { Room } from './Room';
import { api } from './api';
import type { Lobby } from './protocol';
import { useRoom } from './useRoom';

const SECRET_KEY = 'hamama.deviceSecret';
const TOKEN_KEY = 'hamama.token';

export default function App() {
  const [lobby, setLobby] = useState<Lobby | null>(null);
  const [token, setToken] = useState<string | null>(() => localStorage.getItem(TOKEN_KEY));
  const [entering, setEntering] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [view, setView] = useState<'room' | 'admin'>(() =>
    location.hash === '#admin' ? 'admin' : 'room',
  );

  const room = useRoom(view === 'room' ? token : null);

  useEffect(() => {
    api.lobby().then(setLobby).catch(() => setError('السيرفر مش متاح دلوقتي. جرّب تحديث الصفحة.'));
  }, []);

  useEffect(() => {
    const onHash = () => setView(location.hash === '#admin' ? 'admin' : 'room');
    window.addEventListener('hashchange', onHash);
    return () => window.removeEventListener('hashchange', onHash);
  }, []);

  const enter = useCallback(async () => {
    setEntering(true);
    setError(null);
    try {
      const stored = localStorage.getItem(SECRET_KEY) ?? undefined;
      const session = await api.session(stored);
      // Only the very first call returns a new secret; store it immediately.
      if (session.deviceSecret) localStorage.setItem(SECRET_KEY, session.deviceSecret);
      localStorage.setItem(TOKEN_KEY, session.token);
      setToken(session.token);
    } catch {
      setError('مش قادرين نفتح لك جلسة. اتأكد إن السيرفر شغال.');
    } finally {
      setEntering(false);
    }
  }, []);

  const leave = useCallback(() => {
    // Leaving the room keeps the account (the secret) but drops the session.
    localStorage.removeItem(TOKEN_KEY);
    setToken(null);
  }, []);

  const header = (
    <header className="topbar">
      <div className="brandmark" aria-hidden>🕊</div>
      <div>
        <h1>حمامة</h1>
        <div className="sub">
          {view === 'admin' ? 'لوحة المراجعة' : token ? 'الغرفة العامة' : 'مجهول بالكامل'}
        </div>
      </div>
      <div className="spacer" />
      {view === 'room' && token && (
        <>
          <span className={`pill ${room.state === 'open' ? 'live' : 'off'}`}>
            {room.state === 'open' ? `${room.online} أونلاين` : 'بينقطع'}
          </span>
          <button
            className="btn-sm"
            onClick={() => room.rotate()}
            title="غيّر اسمك المستعار"
          >
            اسم جديد
          </button>
          <button className="btn-sm" onClick={leave}>خروج</button>
        </>
      )}
      <button
        className="btn-sm"
        onClick={() => {
          location.hash = view === 'admin' ? '' : '#admin';
        }}
      >
        {view === 'admin' ? 'الغرفة' : 'المراجعة'}
      </button>
    </header>
  );

  return (
    <div className="app">
      {header}
      {view === 'admin' ? (
        <Admin />
      ) : token ? (
        <Room room={room} />
      ) : (
        <Intro lobby={lobby} busy={entering} error={error} onEnter={() => void enter()} />
      )}
    </div>
  );
}
