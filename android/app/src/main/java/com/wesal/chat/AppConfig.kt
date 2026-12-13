package com.wesal.chat

object AppConfig {
    // Public Supabase project endpoint (eu-west-1).
    // All tables have RLS enabled with zero direct client table access;
    // every operation goes through SECURITY DEFINER RPCs and all message
    // contents are encrypted client-side with AES-256-GCM.
    const val SUPABASE_URL = "https://rwxfdtlsllzdgxrujcsb.supabase.co"
    const val SUPABASE_ANON_KEY =
        "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InJ3eGZkdGxzbGx6ZGd4cnVqY3NiIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTE5MjEyOTgsImV4cCI6MjEwNzQ5NzI5OH0.WHKZXHsKpA9EuizJFTivOHOQKgxETKzotkrmGceMN80"

    const val PBKDF2_ITERATIONS = 10_000
    const val MAX_VOICE_SECONDS = 45
    const val MAX_IMAGE_BYTES = 260_000
    const val MAX_AUDIO_BYTES = 280_000

    // ── The delivery cadence ───────────────────────────────────────────
    //
    // The app does not poll any more. It listens for ONE event ("this
    // room moved") and reacts to it; the numbers below are only the
    // safety nets for the rare case where that event was lost (a dead
    // socket, a phone that was asleep, a server restart).
    //
    // Before v1.121 an open chat asked the server every 1.8 seconds, the
    // home screen every 8, and a permanent foreground service every 10
    // to 30 — all of them asking the same question over and over. The
    // event is the answer; the safety net only has to catch what the
    // event missed.

    /** Open chat, the event path is alive: the safety net is generous. */
    const val CHAT_SAFETY_SYNC_MS = 10_000L

    /** Open chat, the event path is NOT proven alive: fall back to a real poll. */
    const val CHAT_SAFETY_SYNC_MS_DEGRADED = 2_000L

    /** Open chat, nobody is typing and the event path is alive. */
    const val CHAT_IDLE_SAFETY_SYNC_MS = 25_000L

    /** The home list: a safety net only. */
    const val HOME_SAFETY_SYNC_MS = 30_000L
    const val HOME_SAFETY_SYNC_MS_DATA_SAVER = 120_000L

    // ── The three speeds the user picks ───────────────────────────────
    //
    // "سريع" is the default: the complaint was that the messages came
    // with the ordinary sync and that it was slow. The event path still
    // does the real work — these numbers only decide how quickly the
    // safety net notices that the event path is NOT working.

    /** The fastest setting: the safety net is barely a safety net. */
    const val CHAT_SAFETY_SYNC_MS_FAST = 5_000L
    const val CHAT_SAFETY_SYNC_MS_DEGRADED_FAST = 1_200L
    const val CHAT_IDLE_SAFETY_SYNC_MS_FAST = 12_000L
    const val HOME_SAFETY_SYNC_MS_FAST = 12_000L
    const val HOME_SAFETY_SYNC_MS_DATA_SAVER_FAST = 60_000L

    /** The careful setting: the phone sleeps as much as it can. */
    const val CHAT_SAFETY_SYNC_MS_SAVER = 30_000L
    const val CHAT_SAFETY_SYNC_MS_DEGRADED_SAVER = 8_000L
    const val CHAT_IDLE_SAFETY_SYNC_MS_SAVER = 120_000L
    const val HOME_SAFETY_SYNC_MS_SAVER = 180_000L
    const val HOME_SAFETY_SYNC_MS_DATA_SAVER_SAVER = 300_000L

    /** The last-resort background sweep (the phone may not be running at all). */
    const val BACKGROUND_FALLBACK_MINUTES = 30L

    /**
     * How long the "last seen" of a silent conversation stays fresh.
     *
     * The incremental listing only answers with what changed, so every
     * so often the phone asks for the whole list once more.
     */
    const val FULL_REFRESH_MS = 10 * 60_000L

    /**
     * The oldest safety net there is: how long the app may stay quiet
     * before it checks once by itself. It only matters when the push
     * channel is not available yet (no Firebase project attached).
     */
    const val FALLBACK_INTERVAL_MS = BACKGROUND_FALLBACK_MINUTES * 60_000L

    /** Exponential backoff after consecutive sync failures (no network). */
    const val FAILURE_BACKOFF_BASE_MS = 4_000L
    const val FAILURE_BACKOFF_MAX_MS = 30_000L

    /**
     * How many messages one sync may bring back. The sync is a delta
     * (everything after the revision the phone already has), so this is
     * only a safety limit — the phone asks for the next slice if there
     * is more. It used to be 150, which meant one answer could carry
     * 150 encrypted bodies.
     */
    const val SYNC_PAGE_LIMIT = 40

    /** Always the newest release — invites must never point at an old APK. */
    const val APK_DOWNLOAD_URL =
        "https://github.com/sgusjdhussh-droid/-/releases/latest"
}
