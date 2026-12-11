package com.wesal.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.wesal.chat.databinding.ItemRoomBinding

class RoomsAdapter(
    private val onClick: (SavedRoom) -> Unit,
    private val onLongClick: (SavedRoom) -> Unit
) : ListAdapter<SavedRoom, RoomsAdapter.RoomVH>(Diff) {

    /** Optional public-avatar provider (room -> bitmap), set by the host. */
    var avatarProvider: ((SavedRoom) -> android.graphics.Bitmap?)? = null

    /**
     * The store of the host — needed to know whether a chat is locked
     * (a locked chat shows nothing of its content in the recents).
     */
    var storeProvider: (() -> LocalStore?)? = null

    /**
     * «الطي» (fold-lite): scale down, tilt 15°, a paper crease slides
     * across, then it glides out — no 3D physics. Used for archiving so
     * the row feels like paper folded away, not a row being deleted.
     */
    fun playFoldOut(view: View, onDone: () -> Unit) {
        if (!UiKit.animationsEnabled(view.context)) {
            onDone()
            return
        }
        view.post {
            if (view.width <= 0 || view.height <= 0) {
                onDone()
                return@post
            }
            view.pivotX = view.width * 0.5f
            view.pivotY = view.height * 0.5f
            val crease = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.parseColor("#3A2B1E"),
                    android.graphics.Color.TRANSPARENT
                )
            )
            view.foreground = crease
            val d = view.resources.displayMetrics.density
            val anim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 340L
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                addUpdateListener {
                    val f = it.animatedValue as Float
                    view.scaleX = 1f - 0.08f * f
                    view.scaleY = 1f - 0.06f * f
                    view.rotation = 15f * f
                    view.alpha = 1f - f
                    view.translationX = -view.width * 0.10f * f
                    view.translationY = 26f * d * f
                    val half = view.width * 0.05f
                    val x = view.width * f
                    crease.setBounds(
                        (x - half).toInt().coerceAtLeast(0), 0,
                        (x + half).toInt().coerceAtMost(view.width), view.height
                    )
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        view.foreground = null
                        view.setTag(R.id.wesal_folder_animator, null)
                        onDone()
                    }

                    override fun onAnimationCancel(animation: android.animation.Animator) {
                        view.foreground = null
                        view.setTag(R.id.wesal_folder_animator, null)
                    }
                })
            }
            view.setTag(R.id.wesal_folder_animator, anim)
            anim.start()
        }
    }

    private val seenRooms = HashSet<String>()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RoomVH {
        val binding = ItemRoomBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RoomVH(binding)
    }

    override fun onBindViewHolder(holder: RoomVH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class RoomVH(private val b: ItemRoomBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(room: SavedRoom) {
            // Recycled rows must never inherit a fold-out transform.
            (b.root.getTag(R.id.wesal_folder_animator) as? android.animation.ValueAnimator)?.cancel()
            b.root.setTag(R.id.wesal_folder_animator, null)
            b.root.alpha = 1f
            b.root.rotation = 0f
            b.root.scaleX = 1f
            b.root.scaleY = 1f
            b.root.translationX = 0f
            b.root.translationY = 0f
            b.root.foreground = null
            b.tvTitle.text = room.effectiveTitle()
            b.tvAvatar.text = if (room.isGroup) "👥" else room.avatarLetter()
            UiKit.avatarGradient(b.tvAvatar, room.roomHash)
            val avatarBmp = avatarProvider?.invoke(room)
            if (avatarBmp != null) {
                b.imgRoomAvatar.setImageBitmap(avatarBmp)
                b.imgRoomAvatar.visibility = View.VISIBLE
            } else {
                b.imgRoomAvatar.visibility = View.GONE
            }
            if (seenRooms.add(room.roomHash)) {
                UiKit.animateEntrance(b.root)
            }

            // Room list shows ONLY "available" (filled green disc); the
            // grey away state lives in the chat header, never here.
            b.viewOnline.setBackgroundResource(R.drawable.bg_pulse_available)
            b.viewOnline.visibility = if (room.partnerOnline) View.VISIBLE else View.GONE
            if (room.partnerOnline) UiKit.startPulse(b.viewOnline) else UiKit.stopPulse(b.viewOnline)

            val store = storeProvider?.invoke()
            // The pin: the conversation stays at the top of the list.
            b.tvPinned.visibility = if (store?.isChatPinned(room.roomHash) == true) {
                View.VISIBLE
            } else {
                View.GONE
            }
            val preview = when {
                // A locked chat shows nothing of its content in the
                // recents — only that there is something there.
                store?.isChatLocked(room.roomHash) == true -> store.lockedChatPreview()
                room.lastPreview.isNotBlank() -> room.lastPreview
                room.partnerName.isNotBlank() -> "تم الربط — ابدأ المحادثة 👋"
                else -> "في انتظار انضمام الطرف الآخر • ${room.displayCode}"
            }
            if (room.lastMsgMine && !room.isGroup && preview.isNotBlank()) {
                // EXACTLY the chat's three tick states, derived from the
                // same signals as inside (partner read marker + online):
                // ✓✓ blue = read, ✓✓ grey = delivered, ✓ = only sent.
                // (This used to always draw ✓✓, so a merely-sent message
                // looked delivered on the home list.)
                val (ticks, tickColor) = when {
                    room.lastMsgRead -> "✓✓ " to ContextCompat.getColor(b.root.context, R.color.status_read)
                    room.partnerOnline -> "✓✓ " to ContextCompat.getColor(b.root.context, R.color.text_secondary)
                    else -> "✓ " to ContextCompat.getColor(b.root.context, R.color.text_secondary)
                }
                val span = android.text.SpannableString(ticks + preview)
                span.setSpan(
                    android.text.style.ForegroundColorSpan(tickColor),
                    0, ticks.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                b.tvPreview.text = span
            } else {
                b.tvPreview.text = preview
            }

            val timeMs = if (room.lastMessageAt > 0L) room.lastMessageAt else room.createdAt
            b.tvTime.text = TimeFormatter.formatRoomListTime(timeMs)

            if (room.unreadCount > 0) {
                b.tvUnread.visibility = View.VISIBLE
                b.tvUnread.text = if (room.unreadCount > 99) "99+" else room.unreadCount.toString()
            } else {
                b.tvUnread.visibility = View.GONE
            }

            // The coloured frame: a conversation with something unread
            // in it keeps a coloured border until it is opened and read.
            b.root.setBackgroundResource(
                if (room.unreadCount > 0) R.drawable.bg_room_unread else R.drawable.bg_card
            )

            b.root.setOnClickListener { onClick(room) }
            b.root.setOnLongClickListener {
                Motion.breathe(b.root)
                onLongClick(room)
                true
            }
        }
    }

    private object Diff : DiffUtil.ItemCallback<SavedRoom>() {
        override fun areItemsTheSame(oldItem: SavedRoom, newItem: SavedRoom): Boolean =
            oldItem.roomHash == newItem.roomHash

        override fun areContentsTheSame(oldItem: SavedRoom, newItem: SavedRoom): Boolean =
            oldItem == newItem
    }
}
