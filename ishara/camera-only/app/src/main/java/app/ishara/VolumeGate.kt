package app.ishara

/** No Android API here. Only explicitly enabled, fresh, stable thumb gestures may change volume. */
internal class VolumeGate {
    var enabled = false
        private set
    private var engine = freshEngine()

    fun enable(value: Boolean) {
        enabled = value
        engine = freshEngine() // arming or disarming never inherits an earlier pose
    }
    fun read(hands: List<Hand>, width: Int, height: Int, frameAt: Long, deliveredAt: Long): Action? {
        if (!enabled) return null
        if (deliveredAt - frameAt !in 0..500) {
            engine = freshEngine() // delayed frames must not fire a command
            return null
        }
        val signal = engine.step(hands, width, height, frameAt)
        return when {
            signal.pose == Pose.UP && signal.action == Action.LOUDER -> Action.LOUDER
            signal.pose == Pose.DOWN && signal.action == Action.QUIETER -> Action.QUIETER
            else -> null
        }
    }
    private fun freshEngine() = GestureEngine(Options(pointer = false, scroll = false))
}
