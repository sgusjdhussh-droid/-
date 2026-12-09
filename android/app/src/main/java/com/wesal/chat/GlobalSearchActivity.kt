package com.wesal.chat

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.wesal.chat.databinding.ActivityGlobalSearchBinding
import com.wesal.chat.databinding.ItemSearchHitBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Global search: room names + the actual text of messages across every
 * chat (from the on-device encrypted cache). Tapping a message opens the
 * chat scrolled to it, highlighted.
 */
class GlobalSearchActivity : AppCompatActivity() {

    private lateinit var b: ActivityGlobalSearchBinding
    private lateinit var store: LocalStore
    private var searchJob: Job? = null
    private var allHits: List<Hit> = emptyList()
    private var lastQuery: String = ""

    // 0 = all, 1 = rooms, 2 = messages, 3 = files
    private var filterMode: Int = 0

    private sealed interface Hit {
        data class RoomHit(val room: SavedRoom) : Hit
        data class MsgHit(val room: SavedRoom, val message: ChatMessage) : Hit
    }

    private inner class HitAdapter(private val hits: List<Hit>) :
        RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val vb = ItemSearchHitBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return object : RecyclerView.ViewHolder(vb.root) {}
        }

        override fun getItemCount(): Int = hits.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            val vb = ItemSearchHitBinding.bind(holder.itemView)
            when (val hit = hits[position]) {
                is Hit.RoomHit -> {
                    vb.tvHitTitle.text = "💬 محادثة"
                    vb.tvHitText.text = hit.room.effectiveTitle()
                    vb.tvHitMeta.text = if (store.isChatLocked(hit.room.roomHash)) {
                        store.lockedChatPreview()
                    } else hit.room.lastPreview.take(80)
                    holder.itemView.setOnClickListener { openRoom(hit.room, 0L) }
                }
                is Hit.MsgHit -> {
                    val m = hit.message
                    vb.tvHitTitle.text = "في «${hit.room.effectiveTitle()}»"
                    vb.tvHitText.text = when {
                        m.text.isNotBlank() -> m.text.take(140)
                        m.msgType == "file" -> "📎 ${m.fileName.ifBlank { "ملف" }}"
                        m.msgType == "image" -> "📷 صورة ${m.text}".trim()
                        m.msgType == "voice" -> "🎤 رسالة صوتية"
                        else -> m.summaryPreview()
                    }
                    vb.tvHitMeta.text = TimeFormatter.formatRoomListTime(m.createdAtMs)
                    holder.itemView.setOnClickListener { openRoom(hit.room, m.id) }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The night mode comes from Settings and must be applied before
        // the views inflate.
        delegate.localNightMode =
            if (LocalStore(this).isDarkMode()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setTheme(WesalTheme.themeRes(this))
        b = ActivityGlobalSearchBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)
        b.btnSearchBack.setOnClickListener { finish() }
        b.rvSearchResults.layoutManager = LinearLayoutManager(this)
        b.etGlobalSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                scheduleSearch(s?.toString().orEmpty().trim())
            }
        })
        b.etGlobalSearch.requestFocus()
        val chipIds = listOf(b.chipAll, b.chipRooms, b.chipMsgs, b.chipFiles)
        val chipLabels = listOf("الكل", "💬 محادثات", "✉️ رسائل", "📎 ملفات")
        chipIds.forEachIndexed { idx, chip ->
            chip.setOnClickListener {
                filterMode = idx
                chipIds.forEachIndexed { i, c ->
                    c.text = if (i == idx) "✅ ${chipLabels[i]}" else chipLabels[i]
                }
                applyFilter()
            }
        }
    }

    private fun filteredHits(): List<Hit> = when (filterMode) {
        1 -> allHits.filterIsInstance<Hit.RoomHit>()
        2 -> allHits.filter { it is Hit.MsgHit && it.message.msgType != "file" }
        3 -> allHits.filter { it is Hit.MsgHit && it.message.msgType == "file" }
        else -> allHits
    }

    private fun applyFilter() {
        val shown = filteredHits()
        b.rvSearchResults.adapter = HitAdapter(shown)
        when {
            lastQuery.length < 2 -> {
                UiKit.bindEmptyState(
                    b.emptySearch,
                    R.drawable.ic_search,
                    "دوّر في كل محادثاتك",
                    "اكتب حرفين على الأقل — هتلاقي رسائل وملفات من كل الغرف."
                )
                b.emptySearch.root.visibility = View.VISIBLE
            }
            allHits.isEmpty() -> {
                UiKit.bindEmptyState(
                    b.emptySearch,
                    R.drawable.ic_search,
                    "مفيش نتائج",
                    "مفيش حاجة تطابق «$lastQuery». جرّب كلمة تانية أو رقم تاني.",
                    "مسح البحث"
                ) { clearSearch() }
                b.emptySearch.root.visibility = View.VISIBLE
            }
            shown.isEmpty() -> {
                UiKit.bindEmptyState(
                    b.emptySearch,
                    R.drawable.ic_search,
                    "مفيش نتائج من النوع ده",
                    "ما فيش «$lastQuery» في النوع المختار. جرّب نوع تاني.",
                    "مسح البحث"
                ) { clearSearch() }
                b.emptySearch.root.visibility = View.VISIBLE
            }
            else -> b.emptySearch.root.visibility = View.GONE
        }
    }

    /** Wipe the query box and reset the results (empty-state action). */
    private fun clearSearch() {
        b.etGlobalSearch.setText("")
        b.etGlobalSearch.requestFocus()
        allHits = emptyList()
        lastQuery = ""
        applyFilter()
    }

    private fun openRoom(room: SavedRoom, highlightId: Long) {
        startActivity(
            Intent(this, ChatActivity::class.java)
                .putExtra(ChatActivity.EXTRA_ROOM_HASH, room.roomHash)
                .putExtra(ChatActivity.EXTRA_HIGHLIGHT_MSG_ID, highlightId)
        )
    }

    private fun scheduleSearch(query: String) {
        searchJob?.cancel()
        lastQuery = query
        if (query.length < 2) {
            allHits = emptyList()
            applyFilter()
            return
        }
        searchJob = lifecycleScope.launch {
            delay(220L)
            allHits = withContext(Dispatchers.IO) { runSearch(query) }
            applyFilter()
        }
    }

    private fun runSearch(query: String): List<Hit> {
        val rooms = store.getRooms()
        val out = ArrayList<Hit>()
        for (room in rooms) {
            if (room.effectiveTitle().contains(query, ignoreCase = true)) {
                out.add(Hit.RoomHit(room))
            }
        }
        val msgHits = ArrayList<Hit.MsgHit>()
        for (room in rooms) {
            // The content of a locked chat is not searchable — not in
            // the recents, not here.
            if (store.isChatLocked(room.roomHash)) continue
            val cached = try {
                store.loadCachedMessages(room.roomHash)
            } catch (_: Throwable) {
                emptyList()
            }
            for (m in cached) {
                if (m.isDeleted || m.decryptFailed) continue
                if (m.text.contains(query, ignoreCase = true) ||
                    (m.msgType == "file" && m.fileName.contains(query, ignoreCase = true))
                ) {
                    msgHits.add(Hit.MsgHit(room, m))
                }
            }
        }
        msgHits.sortByDescending { it.message.createdAtMs }
        out.addAll(msgHits.take(60))
        return out
    }
}
