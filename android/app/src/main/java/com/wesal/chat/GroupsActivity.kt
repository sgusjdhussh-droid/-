package com.wesal.chat

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.lifecycleScope
import com.wesal.chat.databinding.ActivityGroupsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** My groups: open any group, or create a new one (you become its admin). */
class GroupsActivity : AppCompatActivity() {

    private lateinit var b: ActivityGroupsBinding
    private lateinit var store: LocalStore
    private val roomsByHash = HashMap<String, SavedRoom>()
    private var groupAvatarRefreshAtMs = 0L
    private var groupAvatarRefreshInFlight = false

    private val adapter = PeopleAdapter(
        onAction = {},
        onChat = { row -> openGroup(row.id) },
        onRowClick = { row -> openGroup(row.id) }
    )

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        return BottomNav.handleSwipe(this, event, "groups") || super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The night mode comes from Settings and must be applied before
        // the views inflate.
        delegate.localNightMode =
            if (LocalStore(this).isDarkMode()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setTheme(WesalTheme.themeRes(this))
        b = ActivityGroupsBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)
        WesalApp.guardWithLock(this)

        b.btnGroupsBack.setOnClickListener { finish() }
        b.rvGroups.layoutManager = LinearLayoutManager(this)
        b.rvGroups.adapter = adapter

        // The bottom bar of the home screen is here from the first
        // moment: nothing is buried any more.
        BottomNav.wire(
            activity = this,
            nav = b.bottomNav,
            current = "groups"
        )
        b.btnCreateGroupTop.backgroundTintList = null
        b.btnCreateGroupTop.setBackgroundResource(R.drawable.bg_btn_3d)
        b.btnCreateGroupTop.setTextColor(android.graphics.Color.WHITE)
        b.btnCreateGroupTop.setOnClickListener {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_OPEN_CREATE_GROUP, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
        }
        renderGroups()
    }

    /** The new-chat sheet belongs to the home screen. */
    private fun openNewChat() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_NEW_CHAT, true)
        )
        overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
    }

    override fun onResume() {
        super.onResume()
        renderGroups()
    }

    private fun renderGroups() {
        val myHash = store.getMyPhoneHash()
        val groups = store.getRooms()
            .filter { it.isGroup }
            .sortedByDescending { maxOf(it.lastMessageAt, it.createdAt) }
        roomsByHash.clear()
        adapter.rows = groups.map { room ->
            roomsByHash[room.roomHash] = room
            val isAdmin = myHash.isNotBlank() && room.groupCreatorHash == myHash
            PersonRow(
                id = room.roomHash,
                title = room.effectiveTitle(),
                subtitle = buildString {
                    if (isAdmin) append("أنت المشرف · ")
                    append(room.groupMemberCount.coerceAtLeast(2)).append(" أعضاء")
                    // A locked chat shows its lock, never its content:
                    // the groups list is outside the chat.
                    if (store.isChatLocked(room.roomHash)) {
                        append(" • ").append(store.lockedChatPreview())
                    } else if (room.lastPreview.isNotBlank()) {
                        append(" • ").append(room.lastPreview)
                    }
                },
                seed = room.roomHash,
                avatarLetter = "م",
                avatarB64 = store.getAvatarEntry("g:${room.roomHash}")?.second.orEmpty(),
                // The role is already shown in the subtitle; avoid a second, disabled action button.
                actionLabel = null,
                actionEnabled = false,
                chatLabel = null
            )
        }
        UiKit.bindEmptyState(
            b.emptyGroups,
            R.drawable.ic_group,
            "لسه مفيش مجموعات",
            "اعمل أول مجموعة وادعي أصحابك — الكلام كله في مكان واحد ومحدش بيشوف غيركم."
        )
        b.emptyGroups.root.visibility = if (groups.isEmpty()) View.VISIBLE else View.GONE
        refreshGroupAvatarCache(groups)
    }

    /** Load missing/stale group portraits before the user opens a group. */
    private fun refreshGroupAvatarCache(groups: List<SavedRoom>) {
        if (groups.isEmpty() || !store.isPhoneRegistered() || groupAvatarRefreshInFlight) return
        val now = System.currentTimeMillis()
        if (now - groupAvatarRefreshAtMs < 45_000L) return
        groupAvatarRefreshAtMs = now
        groupAvatarRefreshInFlight = true
        lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    SupabaseApi.getGroupAvatars(
                        store.getMyPhoneHash(),
                        store.getAuthTokenHash(),
                        store.getOrCreateDeviceId(),
                        groups.map { it.roomHash }
                    )
                }
                if (result is ApiResult.Success) {
                    var changed = false
                    for (portrait in result.data) {
                        val key = "g:${portrait.roomHash}"
                        val cachedVersion = store.getAvatarEntry(key)?.first ?: -1L
                        if (portrait.avatarB64.isNotBlank() && portrait.avatarVer > cachedVersion) {
                            store.putAvatarEntry(key, portrait.avatarVer, portrait.avatarB64)
                            changed = true
                        }
                    }
                    if (changed) renderGroups()
                } else {
                    groupAvatarRefreshAtMs = 0L
                }
            } finally {
                groupAvatarRefreshInFlight = false
            }
        }
    }

    private fun openGroup(roomHash: String) {
        DmLauncher.openChat(this, roomHash)
    }
}
