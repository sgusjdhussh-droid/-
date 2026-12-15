package com.wesal.chat

/** Pure mappings for the status editor's player-backed seek bar. */
internal object StatusTimeline {
    const val PROGRESS_MAX = 1_000

    fun toProgress(positionMs: Long, durationMs: Long): Int {
        if (durationMs <= 0L) return 0
        return ((positionMs.coerceIn(0L, durationMs).toDouble() / durationMs) * PROGRESS_MAX)
            .toInt().coerceIn(0, PROGRESS_MAX)
    }

    fun toPosition(progress: Int, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        return ((progress.coerceIn(0, PROGRESS_MAX).toDouble() / PROGRESS_MAX) * durationMs)
            .toLong().coerceIn(0L, durationMs)
    }

    fun maxMusicStart(trackDurationMs: Long, videoDurationMs: Long): Long =
        (trackDurationMs.coerceAtLeast(0L) - videoDurationMs.coerceAtLeast(0L)).coerceAtLeast(0L)

    fun format(positionMs: Long): String {
        val totalSeconds = (positionMs.coerceAtLeast(0L) / 1_000L)
        return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
    }
}
