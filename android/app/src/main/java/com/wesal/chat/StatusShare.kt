package com.wesal.chat

import android.content.Context
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import java.io.File

/**
 * Sending a status onward to a person.
 *
 * A status is a picture, a video, a song or a voice clip — and the
 * user wants to hand it to somebody as a normal chat message. The
 * content travels through a private file (never through the intent
 * extras: a video is bigger than an intent may ever be) and lands in
 * the chat as the message it really is.
 */
object StatusShare {

    /** What a shared status becomes in the chat. */
    enum class Kind { MUSIC, PHOTO, VIDEO, VOICE, TEXT }

    /** One message of a shared status. */
    data class Part(val kind: Kind, val caption: String = "")

    /**
     * The messages a status becomes when it is sent to a person.
     *
     * The song goes first (it is what the status was playing), then
     * the picture / video / voice clip, and the caption rides with the
     * media. A status that is only words is just a message.
     */
    fun partsOf(content: StatusContent): List<Part> {
        val out = ArrayList<Part>(2)
        if (content.music != null) out.add(Part(Kind.MUSIC))
        val caption = content.text.trim()
        when (content.kind) {
            "photo" -> out.add(Part(Kind.PHOTO, caption))
            "video" -> out.add(Part(Kind.VIDEO, caption))
            "voice" -> out.add(Part(Kind.VOICE, caption))
            else -> if (caption.isNotEmpty()) out.add(Part(Kind.TEXT, caption))
        }
        return out
    }

    /**
     * Writes the status into a private file and returns it.
     * The file is deleted by the reader as soon as it is used.
     */
    fun writePayload(context: Context, content: StatusContent): File? = try {
        val dir = File(context.cacheDir, "shared_status").apply { mkdirs() }
        val file = File(dir, "status_${System.currentTimeMillis()}.json")
        file.writeText(content.toJson())
        file
    } catch (_: Throwable) {
        null
    }

    /** Reads the payload back (and forgets the file). */
    fun readPayload(file: File): StatusContent? = try {
        val text = file.readText()
        file.delete()
        val json = JSONObject(text)
        StatusContent.fromJson(json)
    } catch (_: Throwable) {
        null
    }

    /**
     * The sheet: "who gets this status?"
     *
     * The list is the accepted friends — the server knows for sure who
     * they are — and the chats that already exist, so a person is never
     * hard to find.
     */
    fun pickPerson(activity: AppCompatActivity, onPicked: (PhoneUser) -> Unit) {
        PeoplePicker.pick(activity, "📤 ابعت الحالة لمين؟", onPicked = onPicked)
    }
}
