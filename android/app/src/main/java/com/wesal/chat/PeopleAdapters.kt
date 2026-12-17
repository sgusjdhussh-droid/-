package com.wesal.chat

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.wesal.chat.databinding.ItemPersonBinding

/** One row in Friends/Discover/Groups lists. */
data class PersonRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val seed: String,
    val avatarLetter: String,
    val avatarB64: String = "",
    val actionLabel: String? = null,
    val actionEnabled: Boolean = true,
    val chatLabel: String? = "إرسال رسالة",
    /** A short extra line under the subtitle (the relationship score). */
    val extra: String? = null
)

class PeopleAdapter(
    private val onAction: (PersonRow) -> Unit,
    private val onChat: (PersonRow) -> Unit,
    private val onRowClick: (PersonRow) -> Unit = {},
    /** A long press on the row — the place of the deeper actions. */
    private val onRowLongClick: (PersonRow) -> Boolean = { false }
) : RecyclerView.Adapter<PeopleAdapter.VH>() {

    companion object {
        // Shared decoded-avatar cache (keyed by row id + image fingerprint):
        // rows rebind on every data change, and decoding Base64 + JPEG per
        // bind on the main thread was a real scroll-jank source.
        private val avatarCache = android.util.LruCache<String, android.graphics.Bitmap>(96)
    }

    var rows: List<PersonRow> = emptyList()
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    inner class VH(val b: ItemPersonBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemPersonBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = rows[position]
        val b = holder.b
        b.tvPersonName.text = row.title
        b.tvPersonSub.text = row.subtitle
        if (row.extra.isNullOrBlank()) {
            b.tvPersonExtra.visibility = View.GONE
        } else {
            b.tvPersonExtra.visibility = View.VISIBLE
            b.tvPersonExtra.text = row.extra
        }
        b.tvPersonAvatar.text = row.avatarLetter
        UiKit.avatarGradient(b.tvPersonAvatar, row.seed)
        val bmp = if (row.avatarB64.isNotBlank()) {
            val cacheKey = row.id + ":" + row.avatarB64.hashCode()
            avatarCache.get(cacheKey) ?: try {
                val bytes = android.util.Base64.decode(row.avatarB64, android.util.Base64.DEFAULT)
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?.also { avatarCache.put(cacheKey, it) }
            } catch (_: Throwable) {
                null
            }
        } else null
        if (bmp != null) {
            b.imgPersonAvatar.setImageBitmap(bmp)
            b.imgPersonAvatar.visibility = View.VISIBLE
        } else {
            b.imgPersonAvatar.visibility = View.GONE
        }
        if (row.actionLabel.isNullOrBlank()) {
            b.btnPersonAction.visibility = View.GONE
        } else {
            b.btnPersonAction.visibility = View.VISIBLE
            b.btnPersonAction.text = row.actionLabel
            b.btnPersonAction.isEnabled = row.actionEnabled
            b.btnPersonAction.alpha = if (row.actionEnabled) 1f else 0.55f
            b.btnPersonAction.setOnClickListener { if (row.actionEnabled) onAction(row) }
        }
        if (row.chatLabel.isNullOrBlank()) {
            b.btnPersonChat.visibility = View.GONE
        } else {
            b.btnPersonChat.visibility = View.VISIBLE
            b.btnPersonChat.text = row.chatLabel
            b.btnPersonChat.setOnClickListener { onChat(row) }
        }
        val hasActions = !row.actionLabel.isNullOrBlank() || !row.chatLabel.isNullOrBlank()
        b.personActions.visibility = if (hasActions) View.VISIBLE else View.GONE
        Motion.pressable(b.btnPersonAction)
        Motion.pressable(b.btnPersonChat)
        b.root.isFocusable = true
        b.root.contentDescription = "${row.title}. ${row.subtitle}"
        b.root.setOnClickListener { onRowClick(row) }
        b.root.setOnLongClickListener {
            val handled = onRowLongClick(row)
            if (handled) Motion.pop(b.root)
            handled
        }
    }
}
