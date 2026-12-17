package com.wesal.chat

import android.graphics.Typeface
import android.view.Gravity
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

/**
 * "Who gets it?" — the sheet that picks the person a piece of content
 * travels to.
 *
 * The list is the accepted friends — the server knows for sure who they
 * are — and the chats that already exist, so a person is never hard to
 * find. A name typed in the box filters the list as you type.
 *
 * The status flow and the chat-audio flow share this sheet: whoever is
 * picked, the content lands in their chat the same way.
 */
object PeoplePicker {

    /**
     * Opens the sheet and calls [onPicked] with EVERY chosen person.
     *
     * This is the same sheet as [pick] — the same people, the same
     * search, the same look — only with more than one box to tick. The
     * audience of a status is picked exactly the way a friend is
     * picked when something is sent to them.
     */
    fun pickMany(
        activity: AppCompatActivity,
        title: String,
        emptyHint: String = "مفيش أصدقاء لسه — ابعت طلب صداقة من شاشة الأصدقاء",
        preSelected: Set<String> = emptySet(),
        confirmLabel: String = "تمام",
        onPicked: (Set<String>) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }

        root.addView(TextView(activity).apply {
            text = title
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

        // The chosen ones.
        val chosen = LinkedHashSet<String>().apply { addAll(preSelected) }
        val countLabel = TextView(activity).apply {
            textSize = 13.5f
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
        }
        val confirmBtn = com.google.android.material.button.MaterialButton(activity).apply {
            text = confirmLabel
            minHeight = dp(48)
            setOnClickListener {
                val picked = chosen.toSet()
                sheet.dismiss()
                onPicked(picked)
            }
        }
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), dp(4), 0)
            addView(countLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(confirmBtn)
        }
        root.addView(bar)

        sheet.setContentView(root)
        Motion.pressAll(root)

        val store = try { LocalStore(activity) } catch (_: Throwable) { null }
        val people = LinkedHashMap<String, PhoneUser>()

        fun refreshCount() {
            countLabel.text = if (chosen.isEmpty()) "مختاريتش حد" else "اخترت ${chosen.size}"
        }

        fun personRow(user: PhoneUser) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(8), dp(6), dp(8))
            }
            val tick = TextView(activity).apply {
                text = if (chosen.contains(user.phoneHash)) "☑" else "☐"
                textSize = 19f
                setTextColor(ContextCompat.getColor(activity, R.color.brand_primary))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }
            row.addView(tick)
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
            row.isClickable = true
            row.isFocusable = true
            row.isSelected = chosen.contains(user.phoneHash)
            row.contentDescription = "اختيار ${user.displayName}، ${if (row.isSelected) "محدد" else "غير محدد"}"
            Motion.ripple(row)
            row.setOnClickListener {
                if (!chosen.remove(user.phoneHash)) chosen.add(user.phoneHash)
                tick.text = if (chosen.contains(user.phoneHash)) "☑" else "☐"
                row.isSelected = chosen.contains(user.phoneHash)
                row.contentDescription = "اختيار ${user.displayName}، ${if (row.isSelected) "محدد" else "غير محدد"}"
                refreshCount()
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
                    text = if (q.isBlank()) emptyHint else "مفيش حد بالاسم ده"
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

        sheet.show()
        sheet.behavior?.apply {
            peekHeight = (activity.resources.displayMetrics.heightPixels * 0.62).toInt()
            isFitToContents = false
            state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }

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
        refreshCount()
        render()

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
                statusLine.text = "${people.size} شخص — اختار اللي عايز"
            } else {
                statusLine.text = "مش شايفين كل الأصدقاء دلوقتي — الموجودين في محادثاتك ظاهرين"
            }
            render()
        }
    }

    /**
     * Opens the sheet and calls [onPicked] with the chosen person.
     *
     * @param title the headline of the sheet.
     * @param emptyHint what the list says when there is nobody to show.
     */
    fun pick(
        activity: AppCompatActivity,
        title: String,
        emptyHint: String = "مفيش أصدقاء لسه — ابعت طلب صداقة من شاشة الأصدقاء",
        onPicked: (PhoneUser) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }

        root.addView(TextView(activity).apply {
            text = title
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
            row.isClickable = true
            row.isFocusable = true
            row.contentDescription = "فتح محادثة مع ${user.displayName}"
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
                    text = if (q.isBlank()) emptyHint else "مفيش حد بالاسم ده"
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
