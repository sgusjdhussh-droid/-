/**
 * Anonymous session tokens.
 *
 * The token is a normal JWT, but the subject is an opaque user id and the payload
 * carries nothing else — no name, no email, no device fingerprint. Losing the
 * token means losing the account, by design.
 */
import jwt from 'jsonwebtoken';

export interface SessionClaims {
  sub: string;
}

export function signSession(userId: string, secret: string, ttlDays: number): string {
  return jwt.sign({ sub: userId }, secret, {
    expiresIn: `${ttlDays}d`,
    issuer: 'hamama',
    audience: 'hamama-client',
  });
}

/** Returns the user id, or null when the token is missing/invalid/expired. */
export function verifySession(token: string | undefined, secret: string): string | null {
  if (!token) return null;
  try {
    const payload = jwt.verify(token, secret, {
      issuer: 'hamama',
      audience: 'hamama-client',
    });
    if (typeof payload === 'string' || !payload.sub) return null;
    return String(payload.sub);
  } catch {
    return null;
  }
}

/** Bearer-token extraction shared by HTTP and the socket upgrade path. */
export function bearerFrom(header: string | string[] | undefined): string | undefined {
  const raw = Array.isArray(header) ? header[0] : header;
  if (!raw) return undefined;
  const match = /^Bearer\s+(.+)$/i.exec(raw.trim());
  return match?.[1];
}
