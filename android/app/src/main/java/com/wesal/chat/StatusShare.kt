package com.wesal.chat

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }

        root.addView(TextView(activity).apply {
            text = "📤 ابعت الحالة لمين؟"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setPadding(dp(4), 0, dp(4), dp(8))
        })

        val input = EditText(activity).apply {
            hint = "دوّر بالاسم 🔍"
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(input)

        val statusLine = TextView(activity).apply {
            text = "بيجيب أصدقائك..."
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        root.addView(statusLine)

        val list = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val scroller = android.widget.ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(list)
        }
        root.addView(scroller)

        sheet.setContentView(root)
        Motion.pressAll(root)

        val store = try { LocalStore(activity) } catch (_: Throwable) { null }

        // The people we already know: the accepted friends first, then
        // the chats that exist.
        val people = LinkedHashMap<String, PhoneUser>()

        fun personRow(user: PhoneUser) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(8), dp(6), dp(8))
            }
            val avatar = TextView(activity).apply {
                text = user.displayName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(android.graphics.Color.WHITE)
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_music_art_circle)
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            }
            UiKit.avatarGradient(avatar, user.phoneHash)
            row.addView(avatar)
            row.addView(TextView(activity).apply {
                text = store?.getCustomName(user.phoneHash)?.ifBlank { user.displayName }
                    ?: user.displayName
                textSize = 14.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                ).apply { marginStart = dp(10) }
            })
            if (user.isFriend) {
                row.addView(TextView(activity).apply {
                    text = "✓ صديق"
                    textSize = 11.5f
                    setTextColor(ContextCompat.getColor(activity, R.color.status_online))
                })
            }
            Motion.ripple(row)
            row.setOnClickListener {
                sheet.dismiss()
                onPicked(user)
            }
            list.addView(row)
        }

        fun render() {
            list.removeAllViews()
            val q = input.text?.toString()?.trim().orEmpty()
            val filtered = if (q.isBlank()) people.values.toList()
            else people.values.filter {
                it.displayName.contains(q, ignoreCase = true) ||
                    store?.getCustomName(it.phoneHash)?.contains(q, ignoreCase = true) == true
            }
            if (filtered.isEmpty()) {
                list.addView(TextView(activity).apply {
                    text = if (q.isBlank()) "مفيش أصدقاء لسه — ابعت طلب صداقة من شاشة الأصدقاء"
                    else "مفيش حد بالاسم ده"
                    textSize = 13f
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                    setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
                })
                return
            }
            filtered.forEach { personRow(it) }
        }

        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = render()
        })

        sheet.setOnDismissListener { }
        sheet.show()
        sheet.behavior?.apply {
            peekHeight = (activity.resources.displayMetrics.heightPixels * 0.62).toInt()
            isFitToContents = false
            state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }

        // The local chats come first, so the list is never empty.
        try {
            store?.getRooms()?.forEach { room ->
                if (!room.isPhoneDm() || room.partnerPhoneHash.isBlank()) return@forEach
                if (room.blockedMe || room.iBlocked) return@forEach
                people[room.partnerPhoneHash] = PhoneUser(
                    phoneHash = room.partnerPhoneHash,
                    phoneDisplay = room.partnerPhoneDisplay,
                    displayName = store.getCustomName(room.partnerPhoneHash)
                        .ifBlank { room.effectiveTitle() },
                    identityPubSpki = room.partnerPubSpki,
                    roomHash = room.roomHash
                )
            }
        } catch (_: Throwable) {
        }
        render()

        // The accepted friends arrive from the server.
        activity.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                try {
                    SupabaseApi.listFriends(store?.getMyPhoneHash().orEmpty(), store?.getAuthTokenHash().orEmpty())
                } catch (_: Throwable) {
                    null
                }
            }
            if (res is ApiResult.Success) {
                for (f in res.data) {
                    if (f.phoneHash.isBlank()) continue
                    people[f.phoneHash] = PhoneUser(
                        phoneHash = f.phoneHash,
                        phoneDisplay = f.phoneDisplay,
                        displayName = store?.getCustomName(f.phoneHash)?.ifBlank { f.displayName }
                            ?: f.displayName,
                        identityPubSpki = f.identityPubSpki,
                        isFriend = true
                    )
                }
                statusLine.text = "${people.size} شخص — اختار واحد وابعتله"
            } else {
                statusLine.text = "مش شايفين كل الأصدقاء دلوقتي — الموجودين في محادثاتك ظاهرين"
            }
            render()
        }
    }
}
