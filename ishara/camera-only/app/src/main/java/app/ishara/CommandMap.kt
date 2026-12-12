package app.ishara

/** What the hand actually does; the user then decides which command each one runs. */
internal enum class Gesture(val title: String) {
    PALM_UP("كف لفوق"),
    PALM_DOWN("كف لتحت"),
    PALM_RIGHT("كف ليمين"),
    PALM_LEFT("كف لشمال"),
    PALM_HOLD("كف ثابت"),
    FIST("قبضة"),
    TWO_PALMS("كفّين مفتوحين");

    companion object {
        val DEFAULT = mapOf(
            PALM_UP to MediaCommand.VOLUME_UP,
            PALM_DOWN to MediaCommand.VOLUME_DOWN,
            PALM_RIGHT to MediaCommand.FAST_FORWARD,
            PALM_LEFT to MediaCommand.REWIND,
            PALM_HOLD to MediaCommand.PLAY,
            FIST to MediaCommand.PAUSE,
            TWO_PALMS to MediaCommand.STOP
        )
        /** Commands offered per gesture; the picker lists them in this order. */
        val CHOICES = MediaCommand.entries
        fun label(command: MediaCommand): String = when (command) {
            MediaCommand.VOLUME_UP -> "رفع الصوت"
            MediaCommand.VOLUME_DOWN -> "خفض الصوت"
            MediaCommand.PLAY -> "تشغيل"
            MediaCommand.PAUSE -> "إيقاف مؤقت"
            MediaCommand.FAST_FORWARD -> "تقديم"
            MediaCommand.REWIND -> "ترجيع"
            MediaCommand.STOP -> "إيقاف الكاميرا"
        }
    }
}

/** Gesture-to-command assignments, kept in memory and persisted by [CommandMapStore]. */
internal class CommandMap private constructor(private val map: Map<Gesture, MediaCommand>) {
    fun command(gesture: Gesture): MediaCommand = map[gesture] ?: Gesture.DEFAULT.getValue(gesture)
    fun assign(gesture: Gesture, command: MediaCommand): CommandMap = CommandMap(map + (gesture to command))
    fun toStorage(): Map<Gesture, MediaCommand> = map
    /** A command assigned to two gestures would fire twice by accident; this tells the UI. */
    fun duplicate(command: MediaCommand): List<Gesture> = Gesture.entries.filter { command(it) == command }

    companion object {
        fun default(): CommandMap = CommandMap(Gesture.DEFAULT)
        fun of(entries: Map<Gesture, MediaCommand>): CommandMap = CommandMap(entries.filterValues { true })
    }
}
