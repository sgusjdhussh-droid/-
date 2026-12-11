package com.wesal.chat

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.wesal.chat.databinding.ActivityNotificationsBinding
import kotlinx.coroutines.launch

/**
 * In-app notifications centre: incoming friend requests (accept/reject
 * right here) + who viewed / liked my statuses.
 */
class NotificationsActivity : AppCompatActivity() {

    private lateinit var b: ActivityNotificationsBinding
    private lateinit var store: LocalStore
    private var anyContent: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The night mode comes from Settings and must be applied before
        // the views inflate.
        delegate.localNightMode =
            if (LocalStore(this).isDarkMode()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setTheme(WesalTheme.themeRes(this))
        b = ActivityNotificationsBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)
        b.btnNotifBack.setOnClickListener { finish() }
        UiKit.bindEmptyState(
            b.emptyNotif,
            R.drawable.ic_bell,
            "لسه مفيش إشعارات",
            "لما حد يطلب صداقة أو يبعتلك دعوة، هتشوفها هنا على طول.",
            "افتح الأصدقاء"
        ) {
            startActivity(Intent(this, PeopleActivity::class.java))
        }
        loadAll()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun sectionTitle(text: String) {
        anyContent = true
        b.notifContainer.addView(TextView(this).apply {
            this.text = text
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@NotificationsActivity, R.color.brand_primary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14); bottomMargin = dp(6) }
        })
    }

    private fun rowCard(build: LinearLayout.() -> Unit) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        card.build()
        b.notifContainer.addView(card)
    }

    private fun line(text: String, size: Float = 14f, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@NotificationsActivity, R.color.text_primary))
        }

    private fun subLine(text: String): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@NotificationsActivity, R.color.text_secondary))
        }

    private fun loadAll() {
        val myHash = store.getMyPhoneHash()
        val auth = store.getAuthTokenHash()
        b.notifContainer.removeViews(1, (b.notifContainer.childCount - 1).coerceAtLeast(0))
        anyContent = false
        lifecycleScope.launch {
            // 0) latest app update lives in the bell too
            renderUpdateSection()
            if (myHash.isBlank() || auth.isBlank()) {
                b.emptyNotif.root.visibility = if (anyContent) View.GONE else View.VISIBLE
                return@launch
            }
            // 1) the conversations nobody read yet — the same number
            //    the red badge on the bell shows, so the badge is never
            //    a mystery: whatever it counts is listed right here.
            val unreadRooms = store.getRooms()
                .filter { !it.archived && it.unreadCount > 0 }
                .sortedByDescending { it.lastMessageAt }
            if (unreadRooms.isNotEmpty()) {
                sectionTitle("💬 رسائل غير مقروءة (${unreadRooms.size})")
                for (room in unreadRooms) {
                    rowCard {
                        addView(line(room.effectiveTitle(), bold = true))
                        val preview = if (store.isChatLocked(room.roomHash)) {
                            store.lockedChatPreview()
                        } else room.lastPreview.ifBlank { "محادثة جديدة" }
                        addView(subLine("$preview • ${room.unreadCount} رسالة"))
                        val btn = MaterialButton(this@NotificationsActivity).apply {
                            text = "فتح المحادثة"
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(8) }
                            Motion.pressable(this)
                            setOnClickListener {
                                startActivity(
                                    Intent(this@NotificationsActivity, ChatActivity::class.java)
                                        .putExtra(ChatActivity.EXTRA_ROOM_HASH, room.roomHash)
                                )
                            }
                        }
                        addView(btn)
                    }
                }
            }

            // 2) incoming friend requests
            val requests = when (val r = SupabaseApi.listFriendRequests(myHash, auth)) {
                is ApiResult.Success -> r.data
                is ApiResult.Error -> emptyList()
            }
            if (requests.isNotEmpty()) {
                sectionTitle("📩 طلبات صداقة (${requests.size})")
                for (req in requests) {
                    rowCard {
                        addView(line(req.displayName.ifBlank { "مستخدم وصال" }, bold = true))
                        if (req.about.isNotBlank()) addView(subLine(req.about))
                        val btnRow = LinearLayout(this@NotificationsActivity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { topMargin = dp(8) }
                        }
                        val accept = MaterialButton(this@NotificationsActivity).apply {
                            text = "قبول ✓"
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                                .apply { marginEnd = dp(6) }
                            Motion.pressable(this)
                            setOnClickListener { respond(req.phoneHash, true) }
                        }
                        val reject = MaterialButton(this@NotificationsActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                            text = "رفض"
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            Motion.pressable(this)
                            setOnClickListener { respond(req.phoneHash, false) }
                        }
                        btnRow.addView(accept)
                        btnRow.addView(reject)
                        addView(btnRow)
                    }
                }
            }

            // 3) my status interactions (views & likes)
            val myItems = StatusRepository.owners.firstOrNull { it.mine }?.items.orEmpty()
            if (myItems.isNotEmpty()) {
                val socials = when (val s = SupabaseApi.statusSocial(myHash, auth, myItems.map { it.post.id }.filter { it > 0L })) {
                    is ApiResult.Success -> s.data
                    is ApiResult.Error -> emptyList()
                }
                val active = socials.filter { it.views > 0 || it.likes > 0 }
                if (active.isNotEmpty()) {
                    sectionTitle("👀 تفاعلات حالتك")
                    for (s in active) {
                        rowCard {
                            addView(line("حالة • 👁️ ${s.views} مشاهدة • ❤️ ${s.likes} إعجاب", bold = true))
                            for (v in s.viewers.take(8)) addView(subLine("👁️ ${v.displayName.ifBlank { "مستخدم" }}"))
                            for (l in s.likers.take(8)) addView(subLine("❤️ ${l.displayName.ifBlank { "مستخدم" }} أعجب بحالتك"))
                        }
                    }
                }
            }

            b.emptyNotif.root.visibility = if (anyContent) View.GONE else View.VISIBLE
        }
    }

    /**
     * Bell entry for the newest Wesal release.
     *
     * There is no download button here — the app does not download
     * updates any more. It says a new version exists and opens the
     * release page, where the user decides what to do.
     */
    private suspend fun renderUpdateSection() {
        val current = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (current.isBlank()) return
        val info = UpdateChecker.check(current)
        sectionTitle("🆕 تحديثات وصال")
        if (info != null) {
            rowCard {
                addView(line("🎉 تحديث وصال v${info.version} متاح", bold = true))
                addView(subLine("وصال مش بينزّل أي ملف لوحده — دوس «فتح صفحة الإصدارات» وهتلاقي النسخة هناك"))
                val btn = MaterialButton(this@NotificationsActivity).apply {
                    text = "🔗 فتح صفحة الإصدارات"
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                    setOnClickListener {
                        val url = info.downloadUrl.ifBlank { AppConfig.APK_DOWNLOAD_URL }
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                        } catch (_: Throwable) {
                        }
                    }
                }
                addView(btn)
            }
        } else {
            rowCard {
                addView(line("✅ تطبيقك محدّث (v$current)", bold = true))
                addView(subLine("ده أحدث إصدار متاح دلوقتي"))
            }
        }
    }

    private fun respond(fromHash: String, accept: Boolean) {
        lifecycleScope.launch {
            when (SupabaseApi.respondFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), fromHash, accept)) {
                is ApiResult.Success -> {
                    Toast.makeText(
                        this@NotificationsActivity,
                        if (accept) "بقيتوا أصدقاء 🎉" else "تم رفض الطلب",
                        Toast.LENGTH_SHORT
                    ).show()
                    loadAll()
                }
                is ApiResult.Error -> Toast.makeText(
                    this@NotificationsActivity, "تعذر تنفيذ العملية — جرّب تاني", Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
