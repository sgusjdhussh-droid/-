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
    // Foreground cadences. The ACTIVE cadence stays fast even in data
    // saver: an open chat must still deliver messages instantly.
    const val ACTIVE_SYNC_MS = 1_800L
    const val IDLE_SYNC_MS = 4_500L
    /** Idle (open chat, nobody typing) — slower when data saver is on. */
    const val IDLE_SYNC_MS_DATA_SAVER = 12_000L
    const val HOME_SYNC_MS = 8_000L
    const val HOME_SYNC_MS_DATA_SAVER = 20_000L
    const val BG_SERVICE_SCREEN_ON_MS = 10_000L
    const val BG_SERVICE_SCREEN_OFF_MS = 30_000L

    /**
     * The background safety poll when the Realtime fast path is proven
     * alive: the push wakes the app the moment something happens, so the
     * poll only has to be a safety net.
     */
    const val BG_SERVICE_SCREEN_ON_MS_RELAXED = 25_000L
    const val BG_SERVICE_SCREEN_OFF_MS_RELAXED = 60_000L
    /** Background service (app closed / another screen) — data saver halves+ the traffic. */
    const val BG_SERVICE_SCREEN_ON_MS_DATA_SAVER = 25_000L
    const val BG_SERVICE_SCREEN_OFF_MS_DATA_SAVER = 90_000L
    /** Exponential backoff after consecutive sync failures (no network). */
    const val FAILURE_BACKOFF_BASE_MS = 4_000L
    const val FAILURE_BACKOFF_MAX_MS = 30_000L
    /** Always the newest release — invites must never point at an old APK. */
    const val APK_DOWNLOAD_URL =
        "https://github.com/sgusjdhussh-droid/-/releases/latest"
}
