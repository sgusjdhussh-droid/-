/**
 * Safety is a product feature here, not an afterthought.
 *
 * Hamama is explicitly for young people talking about loneliness and bad days.
 * That means some messages will be about self-harm. We never auto-censor those;
 * we surface a crisis card to the author and flag the message for a human. The
 * goal is to help, not to silence.
 */
import type { ReportReason } from './protocol.js';

/**
 * Arabic + Arabizi phrases that indicate acute distress. Deliberately narrow:
 * a false positive shows a caring card that the user can dismiss, which is a
 * cheap mistake, while a false negative is expensive.
 *
 * Dialect coverage: Egyptian, Gulf, Levantine, and common Arabizi (3arabizi).
 */
const CRISIS_PATTERNS: RegExp[] = [
  // MSA / formal
  /انتحار|أنتحر|الانتحار|أنهي حياتي|أنهي حيا(?:ت|ة)ي|مش عايز أعيش|لا أريد العيش/,
  // Egyptian
  /هقتل نفسي|هأنهي حياتي|عايز أموت|مش قادر أكمل|مفيش فايدة من حياتي|خلصت خلاص/,
  // Gulf / Levant
  /بدي أموت|بده يموت|أريد أن أموت|بموت من جوا|ما بتحمل الحياة|تعبت من الحياة/,
  // Arabizi
  /(?:3awez|3ayez|badde|bade) (?:amout|amoot)|(?:mosh|mesh) (?:3ayesh|3aish)|kill my ?self|suicidal?/i,
  // Indirect but high-signal
  /مش هتفرق لو اختفيت|حد هيحس لو مشيت|أخر مرة تكلم(?:ي|وا) معايا/,
];

/**
 * Urgency words that raise a distress hit from "supportive" to "urgent".
 * Used only to change which card we show, never to moderate the message.
 */
const URGENT_PATTERNS: RegExp[] = [/الليلة|دلوقتي|حالاً|حالا|النهاردة|now|tonight/i];

export interface SafetySignal {
  /** The message suggests the author is in distress. */
  crisis: boolean;
  /** …and possibly in immediate danger. */
  urgent: boolean;
  /** Which pattern families matched — useful for the admin queue, not the user. */
  matches: string[];
}

export function detectCrisis(text: string): SafetySignal {
  if (!text) return { crisis: false, urgent: false, matches: [] };
  const matches: string[] = [];
  for (const [i, re] of CRISIS_PATTERNS.entries()) {
    if (re.test(text)) matches.push(`crisis:${i}`);
  }
  const urgent = matches.length > 0 && URGENT_PATTERNS.some((re) => re.test(text));
  return { crisis: matches.length > 0, urgent, matches };
}

/**
 * Auto-flags a message for the human review queue without hiding it.
 * 'self_harm' has its own queue order: it is triaged before spam.
 */
export function autoFlagForReview(signal: SafetySignal): ReportReason | null {
  if (signal.urgent) return 'self_harm';
  if (signal.crisis) return 'self_harm';
  return null;
}

/**
 * Deterministic, dependency-free fixed-window rate limiter.
 *
 * In-memory on purpose: a single Node process owns the socket fan-out, and the
 * authoritative per-user limits also live in Postgres (`rate_events`). This class
 * is the cheap first line that absorbs floods before they touch the database.
 */
export class RateLimiter {
  private hits = new Map<string, number[]>();

  constructor(
    private readonly limit: number,
    private readonly windowMs: number,
  ) {}

  /** Records a hit. Returns 0 when allowed, else seconds until the next slot. */
  take(key: string, now = Date.now()): number {
    const cutoff = now - this.windowMs;
    const list = (this.hits.get(key) ?? []).filter((t) => t > cutoff);
    if (list.length >= this.limit) {
      const oldest = list[0]!;
      this.hits.set(key, list);
      return Math.max(1, Math.ceil((oldest + this.windowMs - now) / 1000));
    }
    list.push(now);
    this.hits.set(key, list);
    return 0;
  }

  /** Frees memory for users who left. */
  prune(now = Date.now()): void {
    const cutoff = now - this.windowMs;
    for (const [key, list] of this.hits) {
      const kept = list.filter((t) => t > cutoff);
      if (kept.length === 0) this.hits.delete(key);
      else this.hits.set(key, kept);
    }
  }
}

/**
 * PII scrubbing. The room is public and permanent, so phone numbers and emails
 * are masked before storage. This is not moderation — it is protecting the very
 * anonymity the product sells.
 *
 * Deliberately conservative about *what counts as a phone number*: a young user
 * venting may well write a date, a price, a score, or an ID. Masking those would
 * corrupt an innocent message, which is its own kind of harm. So a number is only
 * treated as a phone number when it is
 *   · a standalone token (not glued to a word by a hyphen or letter), and
 *   · long enough to be a real number (10–15 digits), and
 *   · written as one run, optionally with a `+` country prefix or separators.
 *
 * `(?<![\w-])` is what saves "smoke-1751234567890" and "آية 2:255" from being
 * eaten, while "رقمي 01123456789" and "+20 101 234 5678" are still caught.
 */
export function scrubPII(text: string): string {
  return (
    text
      // Phone numbers: 10–15 digits, optional +, optional single spaces/hyphens.
      .replace(/(?<![\w-])\+?\d(?:[\s-]?\d){9,14}(?![\w-])/g, '•••••')
      // Emails.
      .replace(/[\w.+-]+@[\w-]+\.[\w.]{2,}/g, '•••@•••')
  );
}
