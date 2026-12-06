package com.wesal.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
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
            b.tvTitle.text = room.effectiveTitle()
            b.tvAvatar.text = if (room.isGroup) "👥" else room.avatarLetter()
            UiKit.avatarGradient(b.tvAvatar, room.roomHash)
            val avatarBmp = if (!room.isGroup) avatarProvider?.invoke(room) else null
            if (avatarBmp != null) {
                b.imgRoomAvatar.setImageBitmap(avatarBmp)
                b.imgRoomAvatar.visibility = View.VISIBLE
            } else {
                b.imgRoomAvatar.visibility = View.GONE
            }
            if (seenRooms.add(room.roomHash)) {
                UiKit.animateEntrance(b.root)
            }

            b.viewOnline.visibility = if (room.partnerOnline) View.VISIBLE else View.GONE
            if (room.partnerOnline) UiKit.startPulse(b.viewOnline) else UiKit.stopPulse(b.viewOnline)

            val preview = when {
                room.lastPreview.isNotBlank() -> room.lastPreview
                room.partnerName.isNotBlank() -> "تم الربط — ابدأ المحادثة 👋"
                else -> "في انتظار انضمام الطرف الآخر • ${room.displayCode}"
            }
            b.tvPreview.text = preview

            val timeMs = if (room.lastMessageAt > 0L) room.lastMessageAt else room.createdAt
            b.tvTime.text = TimeFormatter.formatRoomListTime(timeMs)

            if (room.unreadCount > 0) {
                b.tvUnread.visibility = View.VISIBLE
                b.tvUnread.text = if (room.unreadCount > 99) "99+" else room.unreadCount.toString()
            } else {
                b.tvUnread.visibility = View.GONE
            }

            b.root.setOnClickListener { onClick(room) }
            b.root.setOnLongClickListener {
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
