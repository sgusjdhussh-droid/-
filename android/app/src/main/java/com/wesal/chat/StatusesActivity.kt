package com.wesal.chat

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityStatusesBinding
import com.wesal.chat.databinding.ItemStatusOwnerBinding
import kotlinx.coroutines.launch

/**
 * The statuses of my people — a screen of its own.
 *
 * It used to be a thin strip at the very bottom of the home screen,
 * UNDER the chat list, which is exactly why nobody found it: you had
 * to scroll past every conversation to reach it, and your own status
 * was the first thing in that strip, so it was the easiest thing to
 * miss. The bottom bar has a tab for it now.
 *
 * The first row is ALWAYS «حالتك»:
 *   * with a status  → tap opens it (and you can delete it),
 *   * without one   → tap posts a new one.
 * After it come the friends who posted something, the ones you have
 * not watched first.
 *
 * Only ACCEPTED friends are in the list: the server hands over the
 * statuses of the people who really are friends and nobody else.
 */
class StatusesActivity : AppCompatActivity() {

    private lateinit var b: ActivityStatusesBinding
    private lateinit var store: LocalStore

    /** My own status first, then the friends. */
    private var rows: List<StatusFeed.Row> = emptyList()
    private val adapter = StatusOwnerAdapter()

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        return BottomNav.handleSwipe(this, event, "status") || super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The night mode comes from Settings and must be applied before
        // the views inflate.
        setTheme(WesalTheme.themeRes(this))
        b = ActivityStatusesBinding.inflate(layoutInflater)
        setContentView(b.root)
        SafeInsets.apply(b.root)
        store = LocalStore(this)

        b.rvStatuses.layoutManager = LinearLayoutManager(this)
        b.rvStatuses.adapter = adapter

        b.btnStatusesBack.setOnClickListener { finish() }
        b.btnAddStatusTop.setOnClickListener { openComposer() }
        // The archive of the statuses you already posted (it used to
        // hide behind a long press on your own row).
        b.btnStatusArchive.setOnClickListener { showStatusArchive() }
        // Let the user adjust the status-ring palette.
        b.btnStatusRingColors.setOnClickListener { showRingPalettePicker() }

        Motion.pressable(b.btnStatusesBack)
        Motion.pressable(b.btnStatusArchive)
        Motion.pressable(b.btnStatusRingColors)
        Motion.pressable(b.btnAddStatusTop)

        // The bottom bar of the home screen is here from the first
        // moment: nothing is buried any more.
        BottomNav.wire(
            activity = this,
            nav = b.bottomNav,
            current = "status"
        )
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
        renderRows()
        fetchFresh()
    }

    /** Builds the rows from what the home screen already knows. */
    private fun renderRows() {
        rows = StatusFeed.rows(
            myHash = store.getMyPhoneHash(),
            owners = StatusRepository.owners,
            isSeen = { ownerHash, newestId ->
                val seenThrough = store.statusSeenThroughId(ownerHash)
                seenThrough > 0L && newestId > 0L && newestId <= seenThrough
            }
        )
        adapter.notifyDataSetChanged()

        val friendsWithStatus = rows.count { !it.mine && it.hasStatus }
        val mineHasStatus = rows.firstOrNull()?.hasStatus == true
        UiKit.bindEmptyState(
            b.emptyStatuses,
            R.drawable.ic_chat_nav,
            "مفيش حالات دلوقتي",
            "لما حد من أصحابك ينشر حالة هتلاقيها هنا — ولو عايز تنشر حالتك دوس «＋ حالتك».",
            "＋ انشر حالتك"
        ) { openComposer() }
        val isEmpty = friendsWithStatus == 0 && !mineHasStatus
        b.emptyStatuses.root.visibility = if (isEmpty) View.VISIBLE else View.GONE
        // Match the reference's calm, centered empty screen while keeping the
        // real status list full-height as soon as there's something to show.
        b.rvStatuses.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    /**
     * Fetches the fresh list in the background.
     *
     * The rows are built first from what the home screen already knows,
     * so the screen is never blank while the network is slow.
     */
    private fun fetchFresh() {
        if (!store.isPhoneRegistered()) return
        lifecycleScope.launch {
            val refreshed = StatusRepository.refresh(store)
            StatusRepository.owners = refreshed.owners
            renderRows()
        }
    }

    /** My past statuses (kept locally after they expire from the server). */
    private fun promptRenameStatusOwner(row: StatusFeed.Row) {
        val oldName = store.getCustomName(row.ownerHash).trim()
        val input = android.widget.EditText(this).apply {
            hint = "الاسم اللي يظهر عندك بس"
            setText(oldName.ifBlank { row.ownerName })
            setSingleLine(true)
            post { Motion.enterScreen(this) }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("تسمية «${oldName.ifBlank { row.ownerName }}»")
            .setMessage("الاسم الجديد خاص بجهازك، وصاحب الحالة مش هيعرف.")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                store.setCustomName(row.ownerHash, input.text?.toString()?.trim().orEmpty())
                renderRows()
                Toast.makeText(this, "تم حفظ الاسم", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("الاسم الأصلي") { _, _ ->
                store.setCustomName(row.ownerHash, "")
                renderRows()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /**
     * The colour of the bubbles that rise from the photo.
     *
     * The user picks it once and it is remembered: the clouds are
     * theirs, exactly like the status ring is.
     */
    private fun showBubbleColorPicker(ownerHash: String) {
        val dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        val current = store.getStatusBubbleColor(ownerHash)
        val dotViews = mutableListOf<TextView>()
        StatusBubbleView.PALETTE.forEachIndexed { index, color ->
            val dot = TextView(this).apply {
                text = "●"
                textSize = 30f
                minHeight = (48 * resources.displayMetrics.density).toInt()
                minWidth = (48 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER
                setTextColor(color)
                setPadding(14, 4, 14, 4)
                Motion.pressable(this)
                setOnClickListener {
                    store.setStatusBubbleColor(ownerHash, color)
                    dotViews.forEachIndexed { i, v -> v.alpha = if (i == index) 1f else 0.35f }
                    adapter.notifyDataSetChanged()
                    Toast.makeText(this@StatusesActivity, "تم تحديث لون الفقاعات", Toast.LENGTH_SHORT).show()
                }
            }
            dot.alpha = if (color == current) 1f else 0.35f
            dotViews.add(dot)
            dots.addView(dot)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("لون فقاعات التفاعل")
            .setView(dots)
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /**
     * The colours of the ring of a status that was not watched yet.
     *
     * The user taps the colours they like, in the order they want them
     * to turn around the ring. The choice is remembered on the device
     * and used everywhere the ring appears.
     */
    private fun showRingPalettePicker() {
        val picked = ArrayList<Int>(store.getStatusRingPalette().toList())
        val dots = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 8, 12, 4)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER
        }
        val label = TextView(this).apply {
            text = "الألوان المختارة: ${picked.size}"
            textSize = 12.5f
            setPadding(0, 8, 0, 8)
        }

        fun redraw() {
            row.removeAllViews()
            StatusRingDrawable.PALETTE.forEach { color ->
                val dot = TextView(this).apply {
                    text = "●"
                    textSize = 30f
                    minHeight = (48 * resources.displayMetrics.density).toInt()
                    minWidth = (48 * resources.displayMetrics.density).toInt()
                    gravity = android.view.Gravity.CENTER
                    setTextColor(color)
                    setPadding(14, 4, 14, 4)
                    Motion.pressable(this)
                    val idx = picked.indexOf(color)
                    alpha = if (idx >= 0) 1f else 0.3f
                    setOnClickListener {
                        if (idx >= 0) {
                            picked.removeAt(idx)
                        } else {
                            picked.add(color)
                        }
                        redraw()
                    }
                }
                row.addView(dot)
            }
            label.text = "الألوان المختارة: ${picked.size}"
        }
        redraw()
        dots.addView(row)
        dots.addView(label)

        val holder = ArrayList<Int>()
        MaterialAlertDialogBuilder(this)
            .setTitle("ألوان إطار الحالة")
            .setMessage("اضغط على اللون لإضافته أو إزالته. ترتيب الاختيار هو ترتيب الألوان في الإطار.")
            .setView(dots)
            .setPositiveButton("حفظ") { _, _ ->
                holder.addAll(picked)
                if (holder.isEmpty()) {
                    store.setStatusRingPalette(StatusRingDrawable.DEFAULT_PALETTE.copyOf())
                } else {
                    store.setStatusRingPalette(holder.toIntArray())
                }
                renderRows()
                Toast.makeText(this, "تم تحديث ألوان الإطار", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("الافتراضي") { _, _ ->
                store.setStatusRingPalette(StatusRingDrawable.DEFAULT_PALETTE.copyOf())
                renderRows()
                Toast.makeText(this, "رجّعنا الألوان الافتراضية", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showStatusArchive() {
        val entries = store.getStatusArchive()
        if (entries.isEmpty()) {
            Toast.makeText(this, "أرشيف حالاتك فاضي — أي حالة تنشرها هتتحفظ هنا بعد ما تخلص", Toast.LENGTH_LONG).show()
            return
        }
        val labels = entries.map { (kind, text, at) ->
            val kindLabel = when (kind) {
                "photo" -> "صورة"
                "video" -> "فيديو"
                "music" -> "موسيقى"
                "voice" -> "صوتية"
                else -> "نصية"
            }
            val body = text.replace("\n", " ").take(50).ifBlank { "حالة" }
            val whenText = if (at > 0) TimeFormatter.formatRoomListTime(at) else ""
            "$kindLabel · $body · $whenText"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("أرشيف حالاتي (${entries.size})")
            .setItems(labels) { _, which ->
                val (kind, text, _) = entries[which]
                MaterialAlertDialogBuilder(this)
                    .setTitle("حالة سابقة")
                    .setMessage(
                        when (kind) {
                            "photo" -> "صورة" + if (text.isNotBlank()) "\n\n$text" else ""
                            "video" -> "فيديو" + if (text.isNotBlank()) "\n\n$text" else ""
                            "music" -> "موسيقى\n$text"
                            "voice" -> "حالة صوتية" + if (text.isNotBlank()) "\n\n$text" else ""
                            else -> text.ifBlank { "حالة نصية" }
                        }
                    )
                    .setPositiveButton("تمام", null)
                    .show()
            }
            .setNeutralButton("مسح الأرشيف") { _, _ ->
                store.clearStatusArchive()
                Toast.makeText(this, "اتمسح الأرشيف", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun openComposer() {
        startActivity(Intent(this, AddStatusActivity::class.java))
    }

    private fun openViewer(ownerHash: String) {
        startActivity(
            Intent(this, StatusViewerActivity::class.java)
                .putExtra(StatusViewerActivity.EXTRA_OWNER_HASH, ownerHash)
        )
    }

    private inner class StatusOwnerAdapter : RecyclerView.Adapter<StatusOwnerAdapter.VH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val binding = ItemStatusOwnerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(binding)
        }

        override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(rows[position])

        override fun getItemCount(): Int = rows.size

        inner class VH(private val b: ItemStatusOwnerBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(row: StatusFeed.Row) {
                val letter = row.ownerName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
                val customName = if (row.mine) "" else store.getCustomName(row.ownerHash).trim()
                b.tvStatusName.text = customName.ifBlank { row.ownerName }
                b.tvStatusAvatar.text = letter
                UiKit.avatarGradient(b.tvStatusAvatar, row.ownerHash)

                val photo = if (row.mine && store.hasProfilePhoto()) {
                    runCatching {
                        android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath)
                    }.getOrNull()
                } else {
                    store.avatarBitmap(row.ownerHash)
                }
                if (photo != null) {
                    b.imgStatusAvatar.setImageBitmap(photo)
                    b.imgStatusAvatar.visibility = View.VISIBLE
                } else {
                    b.imgStatusAvatar.visibility = View.GONE
                }

                // The ring only means something when there IS a status.
                // A new one glows; a watched one is quiet. The colours
                // are the ones the user picked, from the device.
                b.viewStatusRing.visibility = if (row.hasStatus) View.VISIBLE else View.GONE
                b.viewStatusRing.background = StatusRingDrawable(
                    bright = !row.seen,
                    palette = store.getStatusRingPalette()
                )

                b.tvStatusHint.text = when {
                    row.mine && !row.hasStatus -> "اضغط لنشر حالة جديدة"
                    row.mine -> "${row.itemCount} حالة منشورة"
                    row.seen -> "شوهدت حالته"
                    else -> "حالة جديدة — اضغط تشوفها"
                }
                b.root.contentDescription = "${b.tvStatusName.text}. ${b.tvStatusHint.text}"

                // The statuses of the person rise out of their picture
                // as little clouds — one for every status they posted.
                // Your own clouds sit under your name the same way.
                if (row.itemCount > 0) {
                    b.statusBubbles.visibility = View.VISIBLE
                    b.statusBubbles.setCount(row.itemCount)
                    b.statusBubbles.setBubbleColor(store.getStatusBubbleColor(row.ownerHash))
                    b.statusBubbles.contentDescription =
                        "${row.itemCount} حالة — دوس مطوّل عشان تغيّر لون الفقاعات"
                } else {
                    b.statusBubbles.visibility = View.GONE
                    b.statusBubbles.setCount(0)
                }

                // The «+» only shows on your own row, and only when you
                // have nothing posted right now.
                b.tvStatusAdd.visibility = if (row.mine && !row.hasStatus) View.VISIBLE else View.GONE

                b.root.setOnClickListener {
                    if (row.mine && !row.hasStatus) openComposer() else openViewer(row.ownerHash)
                }
                // A long press on your own row picks the colour of the
                // bubbles; the archive of the statuses you already
                // posted moved to the button in the top bar.
                b.root.setOnLongClickListener {
                    Motion.breathe(b.root)
                    when {
                        !row.mine -> {
                            promptRenameStatusOwner(row)
                            true
                        }
                        row.itemCount > 0 -> {
                            showBubbleColorPicker(row.ownerHash)
                            true
                        }
                        else -> false
                    }
                }
            }
        }
    }

    companion object {
        fun intent(ctx: Context): Intent = Intent(ctx, StatusesActivity::class.java)
    }
}
