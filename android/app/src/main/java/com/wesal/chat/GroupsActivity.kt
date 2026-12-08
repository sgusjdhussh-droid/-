package com.wesal.chat

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.recyclerview.widget.LinearLayoutManager
import com.wesal.chat.databinding.ActivityGroupsBinding

/** My groups: open any group, or create a new one (you become its admin). */
class GroupsActivity : AppCompatActivity() {

    private lateinit var b: ActivityGroupsBinding
    private lateinit var store: LocalStore
    private val roomsByHash = HashMap<String, SavedRoom>()

    private val adapter = PeopleAdapter(
        onAction = {},
        onChat = { row -> openGroup(row.id) },
        onRowClick = { row -> openGroup(row.id) }
    )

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
                    if (isAdmin) append("⭐ أنت المشرف • ")
                    append(room.groupMemberCount.coerceAtLeast(2)).append(" أعضاء")
                    if (room.lastPreview.isNotBlank()) append(" • ").append(room.lastPreview)
                },
                seed = room.roomHash,
                avatarLetter = "👥",
                actionLabel = if (isAdmin) "مشرف ⭐" else null,
                actionEnabled = false,
                chatLabel = "💬 فتح"
            )
        }
        UiKit.bindEmptyState(
            b.emptyGroups,
            R.drawable.ic_group,
            "لسه مفيش مجموعات",
            "اعمل أول مجموعة وادعي أصحابك — الكلام كله في مكان واحد ومحدش بيشوف غيركم.",
            "إنشاء مجموعة"
        ) { b.btnCreateGroupTop.performClick() }
        b.emptyGroups.root.visibility = if (groups.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openGroup(roomHash: String) {
        DmLauncher.openChat(this, roomHash)
    }
}
