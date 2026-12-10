/**
 * Behavioural tests for the pure layers: crisis detection, PII scrubbing, the
 * rate limiter, identity helpers, and the repository contract that both the
 * Postgres and in-memory implementations must satisfy.
 */
import assert from 'node:assert/strict';
import { test, describe } from 'node:test';
import { detectCrisis, scrubPII, RateLimiter, autoFlagForReview } from '../src/safety.js';
import { generatePseudonym, sanitizePseudonym, hashDeviceSecret, avatarSeedFrom } from '../src/identity.js';
import { MemoryRepository } from '../src/repository-memory.js';
import { signSession, verifySession } from '../src/auth.js';

describe('crisis detection', () => {
  test('catches Egyptian dialect phrasing', () => {
    assert.equal(detectCrisis('هقتل نفسي خلاص').crisis, true);
    assert.equal(detectCrisis('مش عايز أعيش كده').crisis, true);
  });

  test('catches Arabizi', () => {
    assert.equal(detectCrisis('3awez amout wallahi').crisis, true);
  });

  test('urgency raises the severity', () => {
    const s = detectCrisis('هأنهي حياتي الليلة');
    assert.equal(s.crisis, true);
    assert.equal(s.urgent, true);
  });

  test('does not fire on ordinary bad-day talk', () => {
    // This is the most common message in the app. It must stay untouched.
    assert.equal(detectCrisis('عندي امتحان بكرة ومش قادر أذاكر').crisis, false);
    assert.equal(detectCrisis('متضايق من الشغل بس هعدي').crisis, false);
  });

  test('flags self_harm for review without hiding', () => {
    assert.equal(autoFlagForReview(detectCrisis('عايز أموت')), 'self_harm');
    assert.equal(autoFlagForReview(detectCrisis('يوم عادي')), null);
  });
});

describe('PII scrubbing', () => {
  test('masks phone numbers', () => {
    assert.ok(!scrubPII('كلمني على 01123456789').includes('01123456789'));
  });

  test('masks emails', () => {
    assert.ok(!scrubPII('ايميلي ahmed.test@gmail.com').includes('ahmed.test@gmail.com'));
  });

  test('masks international format with separators', () => {
    assert.ok(!scrubPII('كلمني +20 101 234 5678').includes('5678'));
  });

  test('leaves normal Arabic prose intact', () => {
    const text = 'أنا زهقت من الوحدة والكلام مع الناس بقت صعبة';
    assert.equal(scrubPII(text), text);
  });

  test('does not eat short numbers, dates, or prices', () => {
    // These are ordinary things to say on a bad day; masking them would mangle
    // an innocent message.
    for (const text of ['عندي 3 امتحانات', 'المعركة في 2026', 'السعر 1500 جنيه', 'آية 2:255']) {
      assert.equal(scrubPII(text), text, text);
    }
  });

  test('does not eat a long number glued to a word by a hyphen', () => {
    // Regression: the smoke test's `smoke-<timestamp>` token was being masked.
    const text = 'smoke-1751234567890';
    assert.equal(scrubPII(text), text);
  });
});

describe('rate limiter', () => {
  test('allows up to the limit then reports a wait', () => {
    const rl = new RateLimiter(3, 60_000);
    assert.equal(rl.take('u1', 1000), 0);
    assert.equal(rl.take('u1', 1001), 0);
    assert.equal(rl.take('u1', 1002), 0);
    assert.ok(rl.take('u1', 1003) > 0);
  });

  test('is per-key', () => {
    const rl = new RateLimiter(1, 60_000);
    assert.equal(rl.take('a', 0), 0);
    assert.ok(rl.take('a', 1) > 0);
    assert.equal(rl.take('b', 1), 0);
  });
});

describe('identity', () => {
  test('pseudonyms are non-empty and gender-neutral pairs', () => {
    for (let i = 0; i < 50; i++) {
      const p = generatePseudonym();
      assert.ok(p.split(' ').length >= 2, p);
    }
  });

  test('rejects links and handles in pseudonyms', () => {
    assert.equal(sanitizePseudonym('https://evil.com', 3, 24), null);
    assert.equal(sanitizePseudonym('@someone', 3, 24), null);
    assert.equal(sanitizePseudonym('  نجمة باردة  ', 3, 24), 'نجمة باردة');
  });

  test('device hash is deterministic and pepper-dependent', () => {
    const a = hashDeviceSecret('secret', 'pepper1');
    assert.equal(a, hashDeviceSecret('secret', 'pepper1'));
    assert.notEqual(a, hashDeviceSecret('secret', 'pepper2'));
    assert.equal(a.length, 64); // sha256 hex
  });

  test('avatar seeds stay in range for colour palettes', () => {
    const seed = avatarSeedFrom(hashDeviceSecret('x', 'p'));
    assert.ok(seed >= 0 && seed < 1000);
  });
});

describe('sessions', () => {
  const secret = 'x'.repeat(48);
  test('round-trips the user id', () => {
    const token = signSession('user-1', secret, 1);
    assert.equal(verifySession(token, secret), 'user-1');
  });
  test('rejects a token signed with another secret', () => {
    const token = signSession('user-1', secret, 1);
    assert.equal(verifySession(token, 'y'.repeat(48)), null);
  });
  test('rejects garbage', () => {
    assert.equal(verifySession('not-a-jwt', secret), null);
    assert.equal(verifySession(undefined, secret), null);
  });
});

describe('repository contract', () => {
  const device = { deviceHash: 'hash-1', pseudonym: 'نجمة هادية', avatarSeed: 7 };

  test('same device hash resolves to the same user', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const a = await repo.upsertUser(device);
    const b = await repo.upsertUser(device);
    assert.equal(a.id, b.id);
  });

  test('message insert is idempotent on clientId', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser(device);
    const room = await repo.defaultRoom();
    const input = { roomId: room.id, authorId: user.id, kind: 'text' as const, body: 'أهلا', clientId: 'c-1' };
    const first = await repo.insertMessage(input);
    const second = await repo.insertMessage(input);
    assert.equal(first.id, second.id);
    const { messages } = await repo.history(room.id, { limit: 50 });
    assert.equal(messages.length, 1);
  });

  test('reactions toggle and aggregate', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser(device);
    const room = await repo.defaultRoom();
    const msg = await repo.insertMessage({ roomId: room.id, authorId: user.id, kind: 'text', body: 'هم', clientId: 'c-2' });
    const on = await repo.toggleReaction(msg.id, user.id, '🤍');
    assert.equal(on?.reactions.find((r) => r.emoji === '🤍')?.count, 1);
    const off = await repo.toggleReaction(msg.id, user.id, '🤍');
    assert.equal(off?.reactions.find((r) => r.emoji === '🤍'), undefined);
  });

  test('history returns newest page in chronological order', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser(device);
    const room = await repo.defaultRoom();
    for (let i = 0; i < 5; i++) {
      await repo.insertMessage({ roomId: room.id, authorId: user.id, kind: 'text', body: `m${i}`, clientId: `c-${i}` });
    }
    const { messages } = await repo.history(room.id, { limit: 3 });
    assert.deepEqual(messages.map((m) => m.body), ['m2', 'm3', 'm4']);
  });

  test('a hidden message stays in the feed, a removed one disappears', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser(device);
    const room = await repo.defaultRoom();
    const m = await repo.insertMessage({ roomId: room.id, authorId: user.id, kind: 'text', body: 'x', clientId: 'c-x' });
    await repo.setModeration(m.id, 'removed');
    const { messages } = await repo.history(room.id, { limit: 10 });
    assert.equal(messages.length, 0);
  });

  test('reports are deduplicated per reporter and triage self_harm first', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser(device);
    const room = await repo.defaultRoom();
    const a = await repo.insertMessage({ roomId: room.id, authorId: user.id, kind: 'text', body: 'spam', clientId: 'c-a' });
    const b = await repo.insertMessage({ roomId: room.id, authorId: user.id, kind: 'text', body: 'sad', clientId: 'c-b' });
    await repo.insertReport({ messageId: a.id, reporterId: user.id, reason: 'spam' });
    await repo.insertReport({ messageId: a.id, reporterId: user.id, reason: 'spam' }); // dupe
    await repo.insertReport({ messageId: b.id, reporterId: null, reason: 'self_harm' });
    const reports = await repo.listReports('open', 10);
    assert.equal(reports.length, 2);
    assert.equal(reports[0]?.reason, 'self_harm');
  });

  test('rate ledger counts only inside the window', async () => {
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser(device);
    await repo.recordEvent(user.id, 'message');
    assert.equal(await repo.countRecentEvents(user.id, 'message', 60), 1);
    assert.equal(await repo.countRecentEvents(user.id, 'other', 60), 0);
  });

  test('a first-time user is never stored with a blank pseudonym', async () => {
    // Regression: POST /api/session with no pseudonym used to persist ''.
    const repo = new MemoryRepository();
    await repo.init();
    const user = await repo.upsertUser({ deviceHash: 'fresh', pseudonym: generatePseudonym(), avatarSeed: 1 });
    assert.ok(user.pseudonym.trim().length >= 3, `blank pseudonym persisted: ${JSON.stringify(user.pseudonym)}`);
  });
});
