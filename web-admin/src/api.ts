/** Thin typed wrappers over the HTTP API. Relative URLs only — the Vite dev
 *  server (and Vercel in production) proxies /api to the Node backend. */
import type { Lobby, ReportRow, SessionResponse } from './protocol';

async function json<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, {
    ...init,
    headers: { 'content-type': 'application/json', ...(init?.headers ?? {}) },
  });
  if (!res.ok) {
    const text = await res.text().catch(() => '');
    throw new Error(`${res.status} ${path} ${text.slice(0, 200)}`);
  }
  return (await res.json()) as T;
}

export const api = {
  lobby: () => json<Lobby>('/api/lobby'),

  session: (deviceSecret?: string, pseudonym?: string) =>
    json<SessionResponse>('/api/session', {
      method: 'POST',
      body: JSON.stringify({ deviceSecret, pseudonym }),
    }),

  me: (token: string) =>
    json<{ user: SessionResponse['user'] }>('/api/me', {
      headers: { authorization: `Bearer ${token}` },
    }),

  adminReports: (token: string, status = 'open') =>
    json<{ reports: ReportRow[] }>(`/api/admin/reports?status=${encodeURIComponent(status)}`, {
      headers: { 'x-admin-token': token },
    }),

  adminSetReport: (token: string, id: string, status: string) =>
    json<{ ok: boolean }>(`/api/admin/reports/${encodeURIComponent(id)}`, {
      method: 'POST',
      headers: { 'x-admin-token': token },
      body: JSON.stringify({ status }),
    }),

  adminModerate: (token: string, messageId: string, action: 'hide' | 'restore' | 'remove') =>
    json<{ ok: boolean; moderation: string }>(
      `/api/admin/messages/${encodeURIComponent(messageId)}/${action}`,
      { method: 'POST', headers: { 'x-admin-token': token } },
    ),
};
