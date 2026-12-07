package com.wesal.chat

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.wesal.chat.databinding.ActivityFriendsBinding
import kotlinx.coroutines.launch

/** All my friends: phone-DM rooms + incoming friend requests on top. */
class FriendsActivity : AppCompatActivity() {

    private lateinit var b: ActivityFriendsBinding
    private lateinit var store: LocalStore
    private val peopleByHash = HashMap<String, PhoneUser>()

    private val adapter = PeopleAdapter(
        onAction = {},
        onChat = { row ->
            val user = peopleByHash[row.id] ?: return@PeopleAdapter
            openDm(user)
        },
        onRowClick = { row ->
            val user = peopleByHash[row.id] ?: return@PeopleAdapter
            openDm(user)
        }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityFriendsBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = LocalStore(this)
        WesalApp.guardWithLock(this)

        b.btnPeopleBack.setOnClickListener { finish() }
        b.btnDiscoverPeople.setOnClickListener {
            startActivity(android.content.Intent(this, DiscoverActivity::class.java))
        }
        b.btnHiddenPeople.setOnClickListener { promptHiddenPeople() }
        b.rvPeople.layoutManager = LinearLayoutManager(this)
        b.rvPeople.adapter = adapter
        renderFriends()
        loadRequests()
    }

    private fun promptHiddenPeople() {
        if (!store.isAppLockEnabled()) {
            Toast.makeText(this, "فعّل قفل التطبيق الأول من الإعدادات عشان المخفيين يبقوا برمز سري 🔒", Toast.LENGTH_LONG).show()
            return
        }
        val input = android.widget.EditText(this).apply {
            hint = "الرمز السري"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (20 * resources.displayMetrics.density).toInt(), (4 * resources.displayMetrics.density).toInt())
            addView(input)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("🔒 المخفيين")
            .setView(container)
            .setPositiveButton("فتح") { _, _ ->
                val pin = input.text?.toString()?.trim().orEmpty()
                if (store.verifyAppLockPin(pin)) showHiddenPeople()
                else Toast.makeText(this, "الرمز غلط ❌", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showHiddenPeople() {
        val hidden = store.getHiddenContacts()
        val rooms = store.getRooms()
            .filter { !it.isGroup && hidden.contains(it.partnerPhoneHash) }
        if (rooms.isEmpty()) {
            Toast.makeText(this, "مفيش حد مخفي دلوقتي", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = rooms.map { room ->
            val custom = store.getCustomName(room.partnerPhoneHash)
            custom.ifBlank { room.effectiveTitle() }
        }.toTypedArray()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("🙈 المخفيين — اضغط على أي حد لإظهاره")
            .setItems(labels) { _, which ->
                store.setHiddenContact(rooms[which].partnerPhoneHash, false)
                renderFriends()
                Toast.makeText(this, "رجع يظهر ✅", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun renderFriends() {
        val rooms = store.getRooms()
            .filter { !it.isGroup && it.partnerPhoneHash.isNotBlank() && !store.isHiddenContact(it.partnerPhoneHash) }
            .sortedByDescending { maxOf(it.lastMessageAt, it.createdAt) }
        peopleByHash.clear()
        val rows = rooms.map { room ->
            peopleByHash[room.partnerPhoneHash] = PhoneUser(
                phoneHash = room.partnerPhoneHash,
                phoneDisplay = room.partnerPhoneDisplay,
                displayName = room.effectiveTitle(),
                about = room.partnerAbout,
                identityPubSpki = room.partnerPubSpki,
                isOnline = room.partnerOnline
            )
            PersonRow(
                id = room.partnerPhoneHash,
                title = store.getCustomName(room.partnerPhoneHash).ifBlank { room.effectiveTitle() },
                subtitle = when {
                    room.partnerOnline -> "متصل الآن 🟢"
                    room.lastPreview.isNotBlank() -> room.lastPreview
                    else -> room.partnerAbout
                },
                seed = room.partnerPhoneHash,
                avatarLetter = room.avatarLetter(),
                avatarB64 = store.getAvatarEntry(room.partnerPhoneHash)?.second.orEmpty(),
                actionLabel = null
            )
        }
        adapter.rows = rows
        b.tvPeopleEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun loadRequests() {
        if (!store.isPhoneRegistered()) return
        lifecycleScope.launch {
            val res = SupabaseApi.listFriendRequests(store.getMyPhoneHash(), store.getAuthTokenHash())
            if (res !is ApiResult.Success || res.data.isEmpty()) {
                b.requestsBox.visibility = View.GONE
                return@launch
            }
            b.requestsBox.visibility = View.VISIBLE
            b.requestsList.removeAllViews()
            for (req in res.data) {
                b.requestsList.addView(buildRequestRow(req))
            }
        }
    }

    private fun buildRequestRow(req: FriendRequestUser): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }
        val avatar = TextView(this).apply {
            text = req.displayName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundResource(R.drawable.bg_avatar_circle)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        }
        UiKit.avatarGradient(avatar, req.phoneHash)
        store.avatarBitmap(req.phoneHash)?.let { bmp ->
            avatar.text = ""
            avatar.background = android.graphics.drawable.BitmapDrawable(resources, bmp)
        }
        row.addView(avatar)
        row.addView(TextView(this).apply {
            text = req.displayName.ifBlank { "صديق جديد" }
            textSize = 14.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(this@FriendsActivity, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        })
        row.addView(MaterialButton(this).apply {
            text = "قبول"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginStart = dp(6) }
            setOnClickListener { respond(req, accept = true) }
        })
        row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "تجاهل"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginStart = dp(6) }
            setOnClickListener { respond(req, accept = false) }
        })
        return row
    }

    private fun respond(req: FriendRequestUser, accept: Boolean) {
        lifecycleScope.launch {
            SupabaseApi.respondFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), req.phoneHash, accept)
            Toast.makeText(
                this@FriendsActivity,
                if (accept) "بقيتوا أصدقاء 🎉 تقدر تراسله دلوقتي" else "تم تجاهل الطلب",
                Toast.LENGTH_SHORT
            ).show()
            loadRequests()
        }
    }

    private fun openDm(user: PhoneUser) {
        lifecycleScope.launch {
            val roomHash = DmLauncher.ensureDmRoom(store, user, user.displayName)
            if (roomHash != null) {
                DmLauncher.openChat(this@FriendsActivity, roomHash)
            } else if (DmLauncher.lastErrorCode == "private_account") {
                DmLauncher.lastErrorCode = null
                DmLauncher.showPrivateBlock(this@FriendsActivity, store, user)
            } else {
                Toast.makeText(this@FriendsActivity, "تعذر فتح المحادثة — اتأكد من الإنترنت", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
