package com.wesal.chat

/**
 * The exact format of a voice note in this app.
 *
 * The user wants to replace the recorded clip with their own file, so
 * the format has to be written down — exactly, not "an audio file".
 *
 * The facts below are the ones the recorder really uses (see
 * MediaHelper.VoiceRecorder) and the ones the player accepts.
 */
object VoiceFormat {

    /** The container: MPEG-4 audio, the same as an .m4a file. */
    const val CONTAINER = "MPEG-4 (m4a)"

    /** The codec inside the container. */
    const val CODEC = "AAC-LC"

    /** One channel — a voice, not a concert. */
    const val CHANNELS = 1

    /** The sample rate in Hz. */
    const val SAMPLE_RATE_HZ = 16_000

    /** The bit rate in bits per second. */
    const val BITRATE_BPS = 24_000

    /** The longest clip, in seconds. */
    const val MAX_SECONDS = AppConfig.MAX_VOICE_SECONDS

    /** The biggest file, in bytes. */
    const val MAX_BYTES = AppConfig.MAX_AUDIO_BYTES

    /** The MIME type that travels with the message. */
    const val MIME = "audio/mp4"

    /** The file name the app gives its own recordings. */
    const val FILE_NAME = "rec_<time>.m4a"

    /** The extension of the file. */
    const val EXTENSION = ".m4a"

    /**
     * The formats the player accepts when a clip arrives from
     * somewhere else (a file the user picked, a forwarded note).
     */
    val ACCEPTED = listOf("m4a / mp4 (AAC)", "mp3", "wav", "ogg / opus", "flac")

    /**
     * The explanation, in Arabic, for the user who wants to bring
     * their own recording.
     */
    fun explain(): String = """
🎤 صيغة الرسالة الصوتية في وصال

اللي التطبيق بيسجله:
• الحاوية: $CONTAINER
• الترميز: $CODEC
• القنوات: $CHANNELS (صوت واحد)
• معدل العينات: ${SAMPLE_RATE_HZ / 1000} كيلو هرتز
• معدل البت: ${BITRATE_BPS / 1000} كيلو بت
• أقصى مدة: $MAX_SECONDS ثانية
• أقصى حجم: ${MAX_BYTES / 1024} كيلوبايت
• النوع في الرسالة: $MIME

📥 عايز تحط تسجيلك انت؟
1) سجّل صوتك بأي برنامج (حتى مسجل الموبايل) بصيغة m4a أو mp3 أو wav أو ogg.
2) مدّته $MAX_SECONDS ثانية على الأكثر، وحجمه ${MAX_BYTES / 1024} كيلوبايت على الأكثر.
3) ابعته في المحادثة من زرار 📎 ← «ملف» (أو «صوت»).
4) التطبيق بيبعتّه زي ما هو، والطرف التاني بيسمعه عادي.

⚠️ لو الملف كبير أو مدّته طويلة، التطبيق بيرفضه — استخدم التحويل:
ffmpeg -i my-voice.m4a -ac 1 -ar 16000 -b:a 24k -t 45 voice.m4a
    """.trimIndent()

    /** The short version, for a toast. */
    fun short(): String = "m4a · AAC · 16kHz · 24kbps · أقصى $MAX_SECONDS ثانية"
}
