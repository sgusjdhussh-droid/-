package app.ishara

/**
 * Thresholds for whole-hand commands. Level 1 is the most sensitive (smallest moves,
 * shortest holds) and level 5 the most deliberate. Defaults match the tuned 1.6 build.
 */
internal data class Tuning(
    val swipe: Double,
    val flick: Double,
    val minGapMs: Long,
    val holdPlayMs: Long,
    val holdPauseMs: Long,
    val cooldownMs: Long,
    val bothHoldMs: Long,
    /** How long to keep the hand raised/displaced before a volume swipe repeats. */
    val repeatMs: Long,
    /** Dragging the timeline: how many milliseconds of video one screen-height of hand travel covers. */
    val seekScreenMsPerHeight: Double
) {
    companion object {
        const val MIN_LEVEL = 1
        const val MAX_LEVEL = 5
        fun of(level: Int): Tuning = when (level.coerceIn(MIN_LEVEL, MAX_LEVEL)) {
            1 -> Tuning(swipe = .07, flick = .05, minGapMs = 30, holdPlayMs = 220, holdPauseMs = 150, cooldownMs = 240, bothHoldMs = 700, repeatMs = 300, seekScreenMsPerHeight = 1_800_000.0)
            2 -> Tuning(swipe = .08, flick = .06, minGapMs = 40, holdPlayMs = 260, holdPauseMs = 175, cooldownMs = 280, bothHoldMs = 800, repeatMs = 340, seekScreenMsPerHeight = 1_500_000.0)
            3 -> Tuning(swipe = .09, flick = .07, minGapMs = 45, holdPlayMs = 300, holdPauseMs = 200, cooldownMs = 320, bothHoldMs = 900, repeatMs = 380, seekScreenMsPerHeight = 1_200_000.0)
            4 -> Tuning(swipe = .11, flick = .08, minGapMs = 55, holdPlayMs = 380, holdPauseMs = 250, cooldownMs = 420, bothHoldMs = 1000, repeatMs = 460, seekScreenMsPerHeight = 900_000.0)
            else -> Tuning(swipe = .13, flick = .09, minGapMs = 65, holdPlayMs = 460, holdPauseMs = 300, cooldownMs = 520, bothHoldMs = 1200, repeatMs = 560, seekScreenMsPerHeight = 700_000.0)
        }
    }
}
