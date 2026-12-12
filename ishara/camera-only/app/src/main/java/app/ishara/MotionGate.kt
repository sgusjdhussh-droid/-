package app.ishara

/**
 * Watches a sliding window of hand shapes and fires when the window matches a recorded template.
 * Pure Kotlin: all timestamps are milliseconds supplied by the caller.
 */
internal class MotionGate(
    private val windowMs: Long = 900,
    private val maxFrames: Int = 20,
    private val tolerance: Double = 0.16
) {
    var enabled = false
        private set
    var templates: List<Template> = emptyList()
        private set
    private val frames = ArrayDeque<Pair<Long, Shape>>()
    private var lastAt = -1L
    private var cooldownUntil = 0L
    /** Set when something fires so the same movement cannot repeat until the hand calms down. */
    private var firedFor = -1L

    fun enable(value: Boolean) {
        enabled = value
        clear()
    }

    fun load(value: List<Template>) {
        templates = value
        clear()
    }

    fun clear() {
        frames.clear(); lastAt = -1L; cooldownUntil = 0; firedFor = -1L
    }

    /** Adds a frame; returns the command when the movement just completed a template. */
    fun read(hand: Hand?, frameAt: Long, now: Long): MediaCommand? {
        if (!enabled) return null
        if (hand == null || now - frameAt !in 0..500) { clear(); return null }
        if (lastAt >= 0 && frameAt - lastAt !in 0..600) { clear(); return null }
        lastAt = frameAt
        val shape = Motion.normalize(hand) ?: return null
        frames.addLast(frameAt to shape)
        while (frames.isNotEmpty() && frameAt - frames.first().first > windowMs) frames.removeFirst()
        while (frames.size > maxFrames) frames.removeFirst()
        if (frameAt < cooldownUntil || templates.isEmpty() || frames.size < 4) return null
        val worst = bestMatch(frameAt) ?: return null
        firedFor = frameAt
        cooldownUntil = frameAt + worst.first.durationMs.coerceAtLeast(400L)
        frames.clear()
        return worst.first.command
    }

    private fun bestMatch(frameAt: Long): Pair<Template, Double>? {
        var best: Pair<Template, Double>? = null
        for (template in templates) {
            // Try a few window lengths around the recorded duration plus the whole window.
            val lengths = listOf(template.durationMs, template.durationMs * 2, windowMs)
            for (length in lengths) {
                val start = frameAt - length.coerceIn(200L, windowMs)
                val slice = frames.filter { it.first >= start }
                if (slice.size < 4) continue
                val shapes = Motion.resample(slice, length.coerceIn(200L, windowMs))
                if (Motion.span(shapes) < 0.12) continue
                val score = Motion.bestDistance(shapes, template.shapes)
                if (score <= tolerance && (best == null || score < best.second)) best = template to score
            }
        }
        return best
    }
}
