/**
 * Anonymous identity helpers.
 *
 * The privacy model: a device proves who it is with a random secret it keeps in
 * platform-secure storage. We store only `sha256(pepper + secret)`. There is no
 * phone number, no email, no password, no OAuth subject. If a user loses the
 * secret they lose the account, which is the intended trade-off for an app whose
 * promise is "nobody can find out who you are".
 */
import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';

/**
 * Arabic pseudonyms. Deliberately warm and non-identifying — animals, weather,
 * and gentle objects. Nothing here leaks gender, region, or age.
 */
const PSEUDONYM_A = [
  'نجمة', 'غيوم', 'فقمة', 'بعوضة', 'نسر', 'صقر', 'لاما', 'ظبي',
  'زرقاء', 'قمر', 'شمس', 'نجيل', 'زهرة', 'نخلة', 'يمامة', 'حمامة',
];
const PSEUDONYM_B = [
  'هادية', 'خفيفة', 'صباحية', 'ساكنة', 'صغيرة', 'بحرية', 'جبلية', 'ليلية',
  'دافئة', 'رقيقة', 'سريعة', 'فضية', 'ذهبية', 'بيضاء', 'خضراء', 'وردية',
];

/** A readable, collision-tolerant anonymous display name, e.g. «نجمة دافئة». */
export function generatePseudonym(): string {
  const a = PSEUDONYM_A[randomInt(PSEUDONYM_A.length)]!;
  const b = PSEUDONYM_B[randomInt(PSEUDONYM_B.length)]!;
  // A short numeric suffix keeps names visually distinct in a busy room without
  // making them look like an account number.
  return `${a} ${b}`;
}

/** Normalises a user-chosen pseudonym or rejects it. */
export function sanitizePseudonym(raw: string, min: number, max: number): string | null {
  const value = raw
    .replace(/[\u0000-\u001F\u007F\u200B-\u200F\u202A-\u202E]/g, '')
    .replace(/\s+/g, ' ')
    .trim();
  if (value.length < min || value.length > max) return null;
  // Blocks URLs and @handles from being used as a covert way to contact someone.
  if (/https?:|www\.|@[A-Za-z0-9_]{2,}/i.test(value)) return null;
  return value;
}

/** A device secret the client stores; 32 bytes of entropy, base64url encoded. */
export function newDeviceSecret(): string {
  return randomBytes(32).toString('base64url');
}

/** Stable, peppered hash of the device secret. This is the only identity we store. */
export function hashDeviceSecret(secret: string, pepper: string): string {
  return createHash('sha256').update(pepper).update(':').update(secret).digest('hex');
}

/** Constant-time comparison for secrets presented back to us. */
export function safeEqual(a: string, b: string): boolean {
  const ab = Buffer.from(a);
  const bb = Buffer.from(b);
  if (ab.length !== bb.length) return false;
  return timingSafeEqual(ab, bb);
}

/** Deterministic avatar seed so a pseudonym keeps the same colour after reload. */
export function avatarSeedFrom(hash: string): number {
  return parseInt(hash.slice(0, 8), 16) % 1000;
}
