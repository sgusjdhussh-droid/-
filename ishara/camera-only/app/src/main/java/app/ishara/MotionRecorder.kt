package app.ishara

/**
 * Collects hand shapes for a few seconds while the user performs a movement, then turns them
 * into a [Template]. Pure Kotlin so the sampling rules are unit tested.
 */
internal class MotionRecorder(private val command: MediaCommand, private val now: Long) {
    private val frames = mutableListOf<Pair<Long, Shape>>()
    private var finished: Template? = null
    private var rejected: String? = null
    private val minSpan = 0.35
    private val minFrames = 4

    fun offer(hand: Hand?, frameAt: Long): Boolean {
        if (finished != null || rejected != null) return false
        if (hand != null && frameAt in now..(now + 5000)) {
            Motion.normalize(hand)?.let { frames.add(frameAt to it) }
        }
        if (frameAt - now < 1200) return false
        // Two and a half seconds of movement is plenty; stop early once a usable path exists.
        if (frameAt - now < 2500 && frames.size < 12) return false
        finish(frameAt)
        return true
    }

    /** Called when the recording time is over even if no frames arrived. */
    fun timeout(frameAt: Long) {
        if (finished != null || rejected != null) return
        finish(frameAt)
    }

    private fun finish(frameAt: Long) {
        val duration = ((frames.lastOrNull()?.first ?: frameAt) - now).coerceAtLeast(300L)
        if (frames.size < minFrames) { rejected = "مفيش إيد واضحة اتسجلت. جرّب وأيدك كاملة قدّام الكاميرا." ; return }
        val shapes = Motion.resample(frames, duration)
        val span = Motion.span(shapes)
        if (span < minSpan) { rejected = "الحركة صغيرة أوي. اعمل حركة أوضح لمسافة أكبر." ; return }
        finished = Template(command, duration, shapes, span)
    }

    fun result(): Template? = finished
    fun error(): String? = rejected
    val done: Boolean get() = finished != null || rejected != null
}
