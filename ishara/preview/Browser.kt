@file:OptIn(ExperimentalJsExport::class)

import app.ishara.*

// Input from MediaPipe Web. Only the event/feedback data goes back to the view.
@JsExport
class Trainer(options: dynamic) {
    private val machine = GestureEngine(Options(
        Pose.entries.filter { it.adjustable }.associateWith { Action.valueOf(options.bindings[it.name] as String) },
        options.dwell as Int, options.pointer as Boolean, options.scroll as Boolean
    ))

    fun read(input: dynamic, width: Int, height: Int, time: Double): dynamic {
        val hands = List(input.length as Int) { i ->
            val item = input[i]
            val hand = Hand(List(21) { j ->
                val point = item.points[j]
                Point((point[0] as Double) * width, (point[1] as Double) * height)
            }, item.right as Boolean)
            item.fingers = hand.fingers
            hand
        }
        val signal = machine.step(hands, width, height, time.toLong())
        val frame = js("({})")
        frame.width = width
        frame.height = height
        frame.hands = input
        frame.action = signal.action?.name
        frame.pose = signal.pose.name
        frame.progress = signal.progress
        frame.cursor = signal.cursor?.let { arrayOf(it.x, it.y) }
        return frame
    }
}
