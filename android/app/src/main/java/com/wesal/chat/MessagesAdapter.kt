package com.wesal.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.wesal.chat.databinding.ItemDateHeaderBinding
import com.wesal.chat.databinding.ItemMessageInBinding
import com.wesal.chat.databinding.ItemMessageOutBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class ChatRow {
    /** Local-only AI answer shown inside the chat. Never sent, never persisted. */
    data class AiNote(val noteId: Long, val text: String, val isTyping: Boolean, val createdAtMs: Long) : ChatRow()

    data object E2eHeader : ChatRow()
    data class DateHeader(val dayKey: String, val label: String) : ChatRow()
    data class Msg(
        val message: ChatMessage,
        val isMine: Boolean,
        val isReadByPartner: Boolean,
        val isHighlighted: Boolean,
        val searchQuery: String,
        val isVoicePlaying: Boolean,
        val voiceProgress: Int,
        val voicePositionSec: Int,
        /** Partner device is online / has the message: renders ✓✓ (grey). */
        val isDeliveredToPartner: Boolean = false
    ) : ChatRow()
}

class MessagesAdapter(
    private val scope: CoroutineScope,
    private val onLongPress: (ChatMessage) -> Unit,
    private val onImageClick: (ChatMessage) -> Unit,
    /** Tapping a video opens the player. */
    private val onVideoClick: (ChatMessage) -> Unit = {},
    private val onVoiceToggle: (ChatMessage) -> Unit,
    private val onVoiceSpeed: (ChatMessage) -> Unit = {},
    private val onReplyClick: (Long) -> Unit,
    private val onRetryClick: (ChatMessage) -> Unit,
    private val onSwipeReply: (ChatMessage) -> Unit = {},
    private val onPollVote: (ChatMessage, String) -> Unit = { _, _ -> },
    private val onDoubleTapReact: (ChatMessage) -> Unit = {},
    private val onAiNoteClick: (ChatRow.AiNote) -> Unit = {},
    private val onFileClick: (ChatMessage) -> Unit = {},
    private val onMusicToggle: (ChatMessage) -> Unit = {},
    private val onMusicSeek: (Float) -> Unit = {},
    /**
     * The bytes of a picture that is not in memory (the cache keeps
     * them in their own file). Returns null when there is nothing.
     */
    private val mediaProvider: (ChatMessage) -> ByteArray? = { null },
) : ListAdapter<ChatRow, RecyclerView.ViewHolder>(RowDiff) {

    /** AiNote ids whose entrance/typewriter animation already played. */
    private val animatedAiNotes = HashSet<Long>()

    /** Draws a fading horizontal ink stroke along the bubble's lower edge. */
    private fun traceInkStroke(bubble: View, ctx: android.content.Context) {
        bubble.post {
            val h = bubble.height
            val w = bubble.width
            if (h <= 0 || w <= 0) return@post
            val d = ctx.resources.displayMetrics.density
            val ink = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    ContextCompat.getColor(ctx, R.color.ink_blue),
                    android.graphics.Color.TRANSPARENT
                )
            )
            val layer = android.graphics.drawable.LayerDrawable(arrayOf(ink))
            val insetX = (10 * d).toInt()
            layer.setLayerInset(0, insetX, h - (6 * d).toInt(), insetX, (2 * d).toInt())
            bubble.foreground = layer
            val traceAnim = android.animation.ValueAnimator.ofInt(225, 0).apply {
                duration = 2_000L
                addUpdateListener { ink.alpha = it.animatedValue as Int }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (bubble.foreground === layer) bubble.foreground = null
                        if (bubble.getTag(R.id.wesal_trace_animator) === animation) {
                            bubble.setTag(R.id.wesal_trace_animator, null)
                        }
                    }
                })
            }
            bubble.setTag(R.id.wesal_trace_animator, traceAnim)
            traceAnim.start()
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        // A recycled row must take no running animator with it.
        holder.itemView.animate().cancel()
        super.onViewRecycled(holder)
    }

    /**
     * The bytes of the picture of a message: from memory when they are
     * there, from the cached media file when they are not.
     */
    private suspend fun mediaBytesOf(m: ChatMessage): ByteArray? {
        if (m.mediaBase64.isNotEmpty()) {
            return withContext(Dispatchers.Default) {
                try {
                    android.util.Base64.decode(m.mediaBase64, android.util.Base64.DEFAULT)
                } catch (_: Throwable) {
                    null
                }
            }
        }
        // The picture waits on the disk: reading it is I/O.
        return withContext(Dispatchers.IO) { mediaProvider(m) }
    }

    /** Message at an adapter position (for swipe gestures), or null for headers. */
    fun messageAt(position: Int): ChatMessage? =
        (getItem(position) as? ChatRow.Msg)?.message

    fun requestSwipeReply(position: Int) {
        messageAt(position)?.let { onSwipeReply(it) }
    }

    /** accountId -> display name, used to label senders inside group chats. */
    var groupSenderNames: Map<String, String> = emptyMap()

    // ---- «الخيط» (threads) ----
    /** Root clientMsgId -> visible reply count. */
    var threadCounts: Map<String, Int> = emptyMap()

    /** Root clientMsgId -> last-reply snippet (1-1 chats only). */
    var threadSnippets: Map<String, String> = emptyMap()

    /** Settings gate for thread badges (default on). */
    var threadBadgesEnabled: Boolean = true

    /** Hidden roots with NEW replies — they resurface with a special badge. */
    var threadHiddenNewRoots: Set<String> = emptySet()

    /** Badge tap: open the thread for this message (root or reply). */
    var onThreadOpen: ((ChatMessage) -> Unit)? = null

    /** Optional per-chat bubble gradient for outgoing messages (start,end colors). */
    var outBubbleColors: Pair<Int, Int>? = null

    /** Starred message ids in this chat (a star is shown next to the time). */
    var starredIds: Set<String> = emptySet()

    /** Voice-note transcripts (message key -> text), filled from ChatActivity. */
    var voiceTranscripts: Map<String, String> = emptyMap()

    /** My own device/account id, used to highlight my poll vote. */
    var myDeviceId: String = ""

    /** Current voice playback-speed label shown on voice bubbles (1× / 1.5× / 2×). */
    var voiceSpeedLabel: String = "1×"

    /** Live voice-playback state, updated by the player tick so only the
     *  playing row rebinds instead of the whole list every 220ms. */
    var livePlayingKey: String? = null
    var liveProgress: Int = 0
    var livePosSec: Int = 0
    /** Live music-card state, fed by the chat screen's engine ticker. */
    var liveMusicKey: String? = null
    var liveMusicPlaying: Boolean = false
    var liveMusicPosMs: Int = 0
    var liveMusicDurMs: Int = 0
    private val shakenKeys = HashSet<String>()

    /** Keys of long text messages the user expanded with «المزيد». */
    private val expandedTextKeys = HashSet<String>()

    /** Last ink-drop time for my messages (rapid-burst animation throttle). */
    private var lastMineAnimMs: Long = 0L

    /**
     * Per-message (total reaction count, my emoji) — the «الأثر» ink
     * trace fires only when the count GROWS, and inside groups only for
     * my own reactions or reactions on my own messages.
     */
    private val reactionSigs = HashMap<String, Pair<Int, String>>()

    /** Set to true by the host after the first render: only messages arriving afterwards animate in. */
    var animateNewMessages: Boolean = false
    private val seenMsgKeys = HashSet<String>()

    private val bitmapCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    override fun getItemViewType(position: Int): Int = when (val item = getItem(position)) {
        is ChatRow.AiNote -> TYPE_AI_NOTE
        is ChatRow.E2eHeader -> TYPE_E2E
        is ChatRow.DateHeader -> TYPE_DATE
        is ChatRow.Msg -> if (item.isMine) TYPE_OUT else TYPE_IN
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_AI_NOTE -> AiNoteVH(inflater.inflate(R.layout.item_ai_note, parent, false))
            TYPE_E2E -> SimpleVH(inflater.inflate(R.layout.item_e2e_header, parent, false))
            TYPE_DATE -> DateVH(ItemDateHeaderBinding.inflate(inflater, parent, false))
            TYPE_OUT -> OutVH(ItemMessageOutBinding.inflate(inflater, parent, false))
            else -> InVH(ItemMessageInBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is ChatRow.AiNote -> (holder as AiNoteVH).bind(row)
            is ChatRow.E2eHeader -> Unit
            is ChatRow.DateHeader -> (holder as DateVH).b.tvDate.text = row.label
            is ChatRow.Msg -> {
                if (holder is OutVH) holder.bind(row)
                else if (holder is InVH) holder.bind(row)
                val detector = android.view.GestureDetector(
                    holder.itemView.context,
                    object : android.view.GestureDetector.SimpleOnGestureListener() {
                        override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                            onDoubleTapReact(row.message)
                            return true
                        }
                    }
                )
                holder.itemView.setOnTouchListener { _, ev ->
                    detector.onTouchEvent(ev)
                    false
                }
                val key = row.message.clientMsgId.ifBlank { "id:${row.message.id}" }
                val isNew = seenMsgKeys.add(key)
                if (isNew && animateNewMessages) {
                    if (seenMsgKeys.size > 3000) seenMsgKeys.clear()
                    // Motion tokens: mine lands like an ink drop, theirs
                    // fades/slides in quietly. Rapid-fire sends (<600 ms
                    // apart) skip the swell so bursts don't look jittery.
                    if (row.isMine) {
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastMineAnimMs >= 600L) {
                            lastMineAnimMs = nowMs
                            Motion.inkDrop(holder.itemView)
                        }
                    } else {
                        Motion.slideIn(holder.itemView)
                    }
                }
            }
        }
    }

    // ====================== قفل الرسائل ======================
    /** لما يكون مقفل: الوارد بعد lockSince مخفي حتى الكشف باللمس. */
    var lockedMode = false
    var lockSinceMs = 0L
    val revealedIds = HashSet<String>()

    private fun lockKey(m: ChatMessage): String = m.clientMsgId.ifEmpty { "id_${m.id}" }

    private fun shouldLock(m: ChatMessage, isMine: Boolean): Boolean =
        lockedMode && !isMine && m.systemEvent.isBlank() && !m.isDeleted &&
            !m.decryptFailed && m.createdAtMs >= lockSinceMs &&
            !revealedIds.contains(lockKey(m))

    fun clearBitmapCache() {
        bitmapCache.evictAll()
    }

    private class SimpleVH(view: View) : RecyclerView.ViewHolder(view)
    private class DateVH(val b: ItemDateHeaderBinding) : RecyclerView.ViewHolder(b.root)

    inner class OutVH(val b: ItemMessageOutBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: ChatRow.Msg) {
            val m = row.message
            val ctx = b.root.context
            bindCommon(
                row = row,
                rowContainer = b.rowContainer,
                bubble = b.bubble,
                replyBox = b.replyBox,
                tvReplyAuthor = b.tvReplyAuthor,
                tvReplyText = b.tvReplyText,
                ivPhoto = b.ivPhoto,
                photoBox = b.photoBox,
                tvVideoMark = b.tvVideoMark,
                voiceBox = b.voiceBox,
                btnPlayVoice = b.btnPlayVoice,
                pbVoice = b.pbVoice,
                tvVoiceDuration = b.tvVoiceDuration,
                tvVoiceSpeed = b.tvVoiceSpeed,
                tvVoiceTranscript = b.tvVoiceTranscript,
                fileBox = b.fileBox,
                tvFileIcon = b.tvFileIcon,
                tvFileName = b.tvFileName,
                tvFileMeta = b.tvFileMeta,
                tvFileAction = b.tvFileAction,
                sbMusic = b.sbMusic,
                tvBody = b.tvBody,
                tvExpand = b.tvExpand,
                tvTime = b.tvTime,
                tvReactions = b.tvReactions,
                tvThread = b.tvThread,
                pollBox = b.pollBox,
                tvSenderName = null,
                bubbleBgRes = R.drawable.bg_bubble_out,
                senderName = "",
                normalTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_out),
                metaTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta)
            )

            // per-chat bubble gradient + favorite star
            val oc = outBubbleColors
            if (oc != null) {
                b.bubble.background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(oc.first, oc.second)
                ).apply {
                    val d = ctx.resources.displayMetrics.density
                    // Paper corner, physical: message rows pin
                    // layoutDirection="rtl", so my bubbles always sit on
                    // the physical right — the sharp crease is always the
                    // bottom-right corner, in RTL and LTR locales alike.
                    cornerRadii = floatArrayOf(18*d, 18*d, 18*d, 18*d, 3*d, 3*d, 18*d, 18*d)
                }
            }
            if (starredIds.contains(m.clientMsgId)) {
                b.tvTime.text = b.tvTime.text.toString() + " ⭐"
            }

            // Delivery & Read receipt indicator
            when {
                m.isDeleted -> b.tvStatus.visibility = View.GONE
                m.sendState == SendState.SENDING -> {
                    // No loading mark while the message is on its way:
                    // the user asked for it to be gone, not restyled.
                    // The bubble is already there, and the tick comes
                    // the moment the message lands.
                    b.tvStatus.visibility = View.GONE
                }
                m.sendState == SendState.FAILED -> {
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "!"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_danger))
                }
                row.isReadByPartner -> {
                    // ✓✓ blue: the partner actually saw it.
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "✓✓"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_read))
                }
                row.isDeliveredToPartner -> {
                    // ✓✓ grey: it reached the partner's device (they're online).
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "✓✓"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta))
                }
                else -> {
                    // ✓ single: on the server, partner offline — not yet delivered.
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "✓"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta))
                }
            }

            if (m.sendState == SendState.FAILED) {
                b.tvRetry.visibility = View.VISIBLE
                b.tvRetry.setOnClickListener { onRetryClick(m) }
                Motion.pressable(b.tvRetry)
                if (shakenKeys.add(m.clientMsgId.ifBlank { "id:${m.id}" })) Motion.shake(b.bubble)
                if (shakenKeys.size > 500) shakenKeys.clear()
            } else {
                b.tvRetry.visibility = View.GONE
                b.tvRetry.setOnClickListener(null)
            }
        }
    }

    inner class InVH(val b: ItemMessageInBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: ChatRow.Msg) {
            val m = row.message
            val ctx = b.root.context
            bindCommon(
                row = row,
                rowContainer = b.rowContainer,
                bubble = b.bubble,
                replyBox = b.replyBox,
                tvReplyAuthor = b.tvReplyAuthor,
                tvReplyText = b.tvReplyText,
                ivPhoto = b.ivPhoto,
                photoBox = b.photoBox,
                tvVideoMark = b.tvVideoMark,
                voiceBox = b.voiceBox,
                btnPlayVoice = b.btnPlayVoice,
                pbVoice = b.pbVoice,
                tvVoiceDuration = b.tvVoiceDuration,
                tvVoiceSpeed = b.tvVoiceSpeed,
                tvVoiceTranscript = b.tvVoiceTranscript,
                fileBox = b.fileBox,
                tvFileIcon = b.tvFileIcon,
                tvFileName = b.tvFileName,
                tvFileMeta = b.tvFileMeta,
                tvFileAction = b.tvFileAction,
                sbMusic = b.sbMusic,
                tvBody = b.tvBody,
                tvExpand = b.tvExpand,
                tvTime = b.tvTime,
                tvReactions = b.tvReactions,
                tvThread = b.tvThread,
                pollBox = b.pollBox,
                tvSenderName = b.tvSenderName,
                bubbleBgRes = R.drawable.bg_bubble_in,
                senderName = if (m.isAi) "🤖 وصال AI — طرف ثالث" else groupSenderNames[m.senderDeviceId].orEmpty(),
                normalTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_in),
                metaTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_in_meta)
            )
            if (starredIds.contains(m.clientMsgId)) {
                b.tvTime.text = b.tvTime.text.toString() + " ⭐"
            }
        }
    }

    private fun bindCommon(
        row: ChatRow.Msg,
        rowContainer: LinearLayout,
        bubble: LinearLayout,
        replyBox: LinearLayout,
        tvReplyAuthor: TextView,
        tvReplyText: TextView,
        ivPhoto: ImageView,
        photoBox: FrameLayout?,
        tvVideoMark: TextView?,
        voiceBox: LinearLayout,
        btnPlayVoice: ImageButton,
        pbVoice: WaveformView,
        tvVoiceDuration: TextView,
        tvVoiceSpeed: TextView,
        tvVoiceTranscript: TextView,
        fileBox: LinearLayout,
        tvFileIcon: TextView,
        tvFileName: TextView,
        tvFileMeta: TextView,
        tvFileAction: TextView,
        sbMusic: android.widget.SeekBar,
        tvBody: TextView,
        tvExpand: TextView,
        tvTime: TextView,
        tvReactions: TextView,
        tvThread: TextView,
        pollBox: LinearLayout,
        tvSenderName: TextView?,
        bubbleBgRes: Int,
        senderName: String,
        normalTextColor: Int,
        metaTextColor: Int
    ) {
        val m = row.message
        val ctx = rowContainer.context
        val density = ctx.resources.displayMetrics.density
        // Recycled-holder hygiene: location bubbles own the click, and the
        // read-more toggle must never leak into the next message.
        bubble.setOnClickListener(null)
        (bubble.getTag(R.id.wesal_trace_animator) as? android.animation.ValueAnimator)?.cancel()
        bubble.setTag(R.id.wesal_trace_animator, null)
        bubble.foreground = null
        tvExpand.visibility = View.GONE
        tvExpand.setOnClickListener(null)
        bubble.setBackgroundResource(bubbleBgRes)
        bubble.minimumWidth = (84 * density).toInt()
        bubble.setPadding((11 * density).toInt(), (7 * density).toInt(), (11 * density).toInt(), (6 * density).toInt())
        if (tvSenderName != null) {
            if (senderName.isNotBlank() && m.senderDeviceId.isNotBlank()) {
                tvSenderName.visibility = View.VISIBLE
                tvSenderName.text = senderName
            } else {
                tvSenderName.visibility = View.GONE
            }
        }

        rowContainer.setBackgroundColor(
            if (row.isHighlighted) ContextCompat.getColor(ctx, R.color.bubble_highlight)
            else Color.TRANSPARENT
        )

        tvTime.text = TimeFormatter.formatTime(m.createdAtMs) +
            (if (m.forwarded) " • ↪️ مُعادة توجيهها" else "") +
            (if (m.edited) " • معدّلة" else "") + if (m.disappearSec > 0) " ⏳" else ""

        if (m.systemEvent.isNotBlank()) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            pollBox.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 13.5f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            bubble.setBackgroundResource(R.drawable.bg_date_pill)
            tvBody.text = when (m.systemEvent) {
                "call_log" -> m.text.ifBlank { "📞 مكالمة صوتية" }
                "lock_request" -> if (m.senderDeviceId == myDeviceId) {
                    "🔒 أرسلت طلب قفل الرسائل — في الانتظار"
                } else {
                    "🔒 طلب قفل الرسائل — في انتظار موافقتك"
                }
                "lock_accepted" -> "🔒 تم تفعيل قفل الرسائل ✓"
                "lock_rejected" -> "تم رفض طلب قفل الرسائل"
                "lock_off" -> "تم إلغاء قفل الرسائل"
                "screenshot" -> if (m.senderDeviceId == myDeviceId) {
                    "📸 أخذت لقطة شاشة — ووصل تنبيه للطرف الآخر"
                } else {
                    "📸 الطرف الآخر أخذ لقطة شاشة من المحادثة"
                }
                else -> "🔔 تنبيه"
            }
            return
        }

        if (m.isDeleted) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 14f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            tvBody.text = "🚫 تم حذف هذه الرسالة"
            bubble.setOnLongClickListener(null)
            return
        }

        if (m.decryptFailed) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 13.5f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            tvBody.text = "🔒 تعذر فك تشفير هذه الرسالة"
            bubble.setOnLongClickListener(null)
            return
        }

        // رسالة مقفلة: المحتوى مخفي حتى لمسة كشف — لا نص ولا صورة.
        if (shouldLock(m, row.isMine)) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            photoBox?.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            pollBox.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 14f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            tvBody.text = if (MediaRules.hasPicture(m)) {
                "🔒 محتوى مقفل — اضغط لعرض"
            } else {
                "🔒 رسالة مقفلة — اضغط لعرض"
            }
            bubble.setOnClickListener {
                revealedIds.add(lockKey(m))
                // هذه الدالة خارج ViewHolder — إعادة رسم القائمة كاملة
                // نادرة (لمسة كشف واحدة) وآمنة.
                notifyDataSetChanged()
            }
            bubble.setOnLongClickListener(null)
            return
        }

        // Reply quote
        val rep = m.reply
        if (rep != null) {
            replyBox.visibility = View.VISIBLE
            tvReplyAuthor.text = rep.senderName.ifBlank { "رسالة" }
            tvReplyText.text = rep.preview
            replyBox.setOnClickListener {
                if (rep.msgId > 0L) onReplyClick(rep.msgId)
            }
        } else {
            replyBox.visibility = View.GONE
            replyBox.setOnClickListener(null)
        }

        // Image attachment
        // A video is a file whose first frame travels with it: the chat
        // shows the frame and a play mark, and the tap opens the video.
        val isVideo = MediaRules.isVideo(m)
        if (MediaRules.hasPicture(m)) {
            ivPhoto.visibility = View.VISIBLE
            // The box around the picture (and the play mark of a video).
            photoBox?.visibility = View.VISIBLE
            // Soft themed placeholder while decoding (and behind the
            // photo): never a dark slab on the bubble's side.
            ivPhoto.setBackgroundColor(
                ContextCompat.getColor(ctx, R.color.bg_surface_elevated)
            )
            if (photoBox != null) {
                photoBox.layoutParams = photoBox.layoutParams.apply {
                    width = (230 * density).toInt()
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                ivPhoto.layoutParams = ivPhoto.layoutParams.apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
            } else {
                ivPhoto.layoutParams = ivPhoto.layoutParams.apply {
                    width = (230 * density).toInt()
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
            }
            tvVideoMark?.visibility = if (isVideo) View.VISIBLE else View.GONE
            val key = m.clientMsgId.ifEmpty { "id_${m.id}" }
            ivPhoto.tag = key
            if (m.mediaMime.equals("image/gif", ignoreCase = true)) {
                ivPhoto.setImageDrawable(null)
                scope.launch {
                    val mediaBytes = mediaBytesOf(m)
                    val drawable = withContext(Dispatchers.Default) {
                        try {
                            val bytes = mediaBytes
                            if (bytes == null) {
                                null
                            } else if (android.os.Build.VERSION.SDK_INT >= 28) {
                                val src = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                                android.graphics.ImageDecoder.decodeDrawable(src)
                            } else {
                                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bmp != null) android.graphics.drawable.BitmapDrawable(ctx.resources, bmp) else null
                            }
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    if (ivPhoto.tag == key && drawable != null) {
                        ivPhoto.setImageDrawable(drawable)
                        (drawable as? android.graphics.drawable.AnimatedImageDrawable)?.start()
                    }
                }
                ivPhoto.setOnClickListener {
                    if (isVideo) onVideoClick(m) else onImageClick(m)
                }
                ivPhoto.setOnLongClickListener {
                    onLongPress(m)
                    true
                }
            } else if (true) {
            val cached = bitmapCache.get(key)
            if (cached != null) {
                ivPhoto.setImageBitmap(cached)
            } else {
                ivPhoto.setImageDrawable(null)
                scope.launch {
                    // The picture is not in memory: it waits in its
                    // cached file and is read only now.
                    val mediaBytes = mediaBytesOf(m)
                    val bmp = withContext(Dispatchers.Default) {
                        if (mediaBytes == null) null
                        else MediaHelper.decodeBytesBitmap(mediaBytes, 720)
                    }
                    if (bmp != null) {
                        bitmapCache.put(key, bmp)
                        if (ivPhoto.tag == key) {
                            ivPhoto.setImageBitmap(bmp)
                        }
                    }
                }
            }
            ivPhoto.setOnClickListener {
                if (isVideo) onVideoClick(m) else onImageClick(m)
            }
            ivPhoto.setOnLongClickListener {
                onLongPress(m)
                true
            }
            }
        } else {
            ivPhoto.visibility = View.GONE
            tvVideoMark?.visibility = View.GONE
            photoBox?.visibility = View.GONE
            ivPhoto.setImageDrawable(null)
            ivPhoto.setOnClickListener(null)
        }

        // NO sending bar over the picture: the user asked for it to go
        // away completely. The bubble still shows that the message is
        // on its way (the clock in its time row), and stopping it lives
        // in the message menu ("إلغاء الإرسال").

        // Voice note
        if (m.msgType == "voice" && (m.mediaBase64.isNotEmpty() || m.mediaFile.isNotBlank())) {
            voiceBox.visibility = View.VISIBLE
            val isLive = livePlayingKey != null && m.clientMsgId == livePlayingKey
            val effPlaying = row.isVoicePlaying || isLive
            btnPlayVoice.setImageResource(if (effPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            pbVoice.seed = m.clientMsgId.ifBlank { "id:${m.id}" }
            pbVoice.progressPercent = when {
                isLive -> liveProgress
                row.isVoicePlaying -> row.voiceProgress
                else -> 0
            }
            val durText = if (effPlaying) {
                val posSec = if (isLive) livePosSec else row.voicePositionSec
                "🎤 ${TimeFormatter.formatDuration(posSec)} / ${TimeFormatter.formatDuration(m.durationSec)}"
            } else {
                "🎤 ${TimeFormatter.formatDuration(m.durationSec)}"
            }
            tvVoiceDuration.text = durText
            btnPlayVoice.setOnClickListener { onVoiceToggle(m) }
            Motion.pressable(btnPlayVoice)
            Motion.pressable(tvVoiceSpeed)
            tvVoiceSpeed.text = voiceSpeedLabel
            tvVoiceSpeed.setOnClickListener { onVoiceSpeed(m) }
            val transcriptKey = m.clientMsgId.ifEmpty { "id_${m.id}" }
            val transcript = voiceTranscripts[transcriptKey].orEmpty()
            if (transcript.isNotBlank()) {
                tvVoiceTranscript.visibility = View.VISIBLE
                tvVoiceTranscript.text = "📝 $transcript"
            } else {
                tvVoiceTranscript.visibility = View.GONE
            }
        } else {
            voiceBox.visibility = View.GONE
            tvVoiceTranscript.visibility = View.GONE
            btnPlayVoice.setOnClickListener(null)
            tvVoiceSpeed.setOnClickListener(null)
        }

        // Music card: album art + play/pause + interactive progress.
        val musicTrack = if (m.msgType == "music") MusicTrack.parse(m.musicJson) else null
        if (musicTrack != null) {
            fileBox.visibility = View.VISIBLE
            sbMusic.visibility = View.VISIBLE
            tvFileIcon.text = "🎵"
            tvFileName.text = musicTrack.title.ifBlank { "أغنية" }
            val musicKey = "mus_" + m.clientMsgId.ifBlank { "id:${m.id}" }
            val isThis = liveMusicKey == musicKey
            val durMs = if (isThis && liveMusicDurMs > 0) liveMusicDurMs else musicTrack.durationMs.toInt()
            val posMs = if (isThis) liveMusicPosMs else 0
            tvFileMeta.text = buildString {
                append(musicTrack.artist)
                if (musicTrack.album.isNotBlank()) append(" • ").append(musicTrack.album)
                append("\n")
                if (isThis && (liveMusicPlaying || posMs > 0)) {
                    append("▶️ ")
                    append("%d:%02d".format(posMs / 60000, (posMs / 1000) % 60))
                    append(" من ")
                    append(musicTrack.durationText())
                } else {
                    append("⏱ المدة ")
                    append(musicTrack.durationText())
                }
            }
            tvFileAction.text = if (isThis && liveMusicPlaying) "⏸️" else "▶️"
            fileBox.setOnClickListener { onMusicToggle(m) }
            Motion.pressable(fileBox)
            Motion.pressable(tvFileAction)
            fileBox.setOnLongClickListener {
                onLongPress(m)
                true
            }
            tvFileAction.setOnClickListener { onMusicToggle(m) }
            sbMusic.max = 1000
            sbMusic.progress = if (durMs > 0) (posMs * 1000 / durMs) else 0
            sbMusic.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && isThis) onMusicSeek(progress / 1000f)
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
            if (musicTrack.artworkUrl.isNotBlank()) {
                ivPhoto.visibility = View.VISIBLE
                val artKey = "art_" + musicTrack.artworkUrl
                ivPhoto.tag = artKey
                val cachedArt = bitmapCache.get(artKey)
                if (cachedArt != null) {
                    ivPhoto.setImageBitmap(cachedArt)
                } else {
                    ivPhoto.setImageDrawable(null)
                    scope.launch {
                        val bmp = withContext(Dispatchers.IO) {
                            try {
                                java.net.URL(musicTrack.artworkUrl).openStream().use {
                                    BitmapFactory.decodeStream(it)
                                }
                            } catch (_: Throwable) {
                                null
                            }
                        }
                        if (bmp != null) {
                            bitmapCache.put(artKey, bmp)
                            if (ivPhoto.tag == artKey) ivPhoto.setImageBitmap(bmp)
                        }
                    }
                }
                ivPhoto.setOnClickListener { onMusicToggle(m) }
            }
        } else if (m.msgType == "file" && !isVideo) {
            fileBox.visibility = View.VISIBLE
            val mime = m.mediaMime.lowercase()
            tvFileIcon.text = when {
                mime.startsWith("video/") -> "🎬"
                mime.startsWith("audio/") -> "🎵"
                mime.startsWith("image/") -> "🖼️"
                mime.contains("pdf") -> "📕"
                mime.contains("zip") || mime.contains("compressed") || mime.contains("rar") || mime.contains("7z") -> "🗜️"
                mime.startsWith("text/") -> "📄"
                else -> "📎"
            }
            tvFileName.text = m.fileName.ifBlank { "ملف مرفق" }
            val stateText = when (m.sendState) {
                SendState.SENDING -> "جاري الرفع والتشفير…"
                SendState.FAILED -> "فشل الإرسال — اضغط لإعادة المحاولة"
                SendState.SENT -> "اضغط للتنزيل والفتح"
            }
            tvFileMeta.text = "${FileStorage.formatSize(m.fileSize)} • ${m.mediaMime.ifBlank { "نوع غير معروف" }}\n$stateText"
            tvFileAction.text = if (m.sendState == SendState.FAILED) "إعادة" else "فتح"
            tvFileAction.setOnClickListener(null)
            fileBox.setOnClickListener { onFileClick(m) }
            fileBox.setOnLongClickListener {
                Motion.breathe(bubble)
                onLongPress(m)
                true
            }
        } else {
            fileBox.visibility = View.GONE
            sbMusic.visibility = View.GONE
            fileBox.setOnClickListener(null)
            fileBox.setOnLongClickListener(null)
        }

        // Text body
        if (m.text.isNotEmpty() && m.pollQuestion.isBlank()) {
            tvBody.visibility = View.VISIBLE
            tvBody.setTypeface(null, Typeface.NORMAL)
            tvBody.setTextColor(normalTextColor)
            // No giant emoji: every message uses the normal text size.
            tvBody.textSize = 15.5f
            tvTime.setTextColor(metaTextColor)
            if (row.searchQuery.isNotBlank()) {
                tvBody.text = highlightQuery(m.text, row.searchQuery)
            } else {
                tvBody.text = m.text
            }

            // One-time location share: the whole bubble opens Maps.
            if (m.msgType == "location" && (m.locLat != 0.0 || m.locLng != 0.0)) {
                tvBody.text = "📍 موقعي الحالي\n🗺️ اضغط للفتح في الخرائط"
                bubble.setOnClickListener {
                    val uri = android.net.Uri.parse("geo:${m.locLat},${m.locLng}?q=${m.locLat},${m.locLng}")
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                    try {
                        ctx.startActivity(intent)
                    } catch (_: Throwable) {
                        try {
                            ctx.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://maps.google.com/?q=${m.locLat},${m.locLng}")
                                )
                            )
                        } catch (_: Throwable) {
                        }
                    }
                }
            }

            // «المزيد»: long texts start folded (10 lines) with a toggle.
            val expandKey = m.clientMsgId.ifBlank { "id:${m.id}" }
            val isLongText = m.msgType == "text" && m.text.length > 600 && row.searchQuery.isBlank()
            if (isLongText) {
                val expanded = expandedTextKeys.contains(expandKey)
                tvBody.maxLines = if (expanded) Int.MAX_VALUE else 10
                tvExpand.visibility = View.VISIBLE
                tvExpand.text = if (expanded) "طي ▲" else "المزيد ▼"
                tvExpand.setOnClickListener {
                    if (expandedTextKeys.contains(expandKey)) {
                        expandedTextKeys.remove(expandKey)
                        tvBody.maxLines = 10
                        tvExpand.text = "المزيد ▼"
                    } else {
                        expandedTextKeys.add(expandKey)
                        tvBody.maxLines = Int.MAX_VALUE
                        tvExpand.text = "طي ▲"
                    }
                }
            } else {
                tvBody.maxLines = Int.MAX_VALUE
                tvExpand.visibility = View.GONE
                tvExpand.setOnClickListener(null)
            }
        } else {
            tvBody.visibility = View.GONE
            tvExpand.visibility = View.GONE
            tvExpand.setOnClickListener(null)
        }

        // Poll card (votes ride on the reactions map: one option-emoji per voter)
        if (m.pollQuestion.isNotBlank() && m.pollOptions.isNotEmpty()) {
            pollBox.visibility = View.VISIBLE
            pollBox.removeAllViews()
            // Explicit width (minWidth alone got squeezed in wrap_content
            // bubbles): a poll is a card, ~264dp wide, capped for small screens.
            val pollTargetW = minOf(
                (264 * density).toInt(),
                (ctx.resources.displayMetrics.widthPixels - (104 * density).toInt())
                    .coerceAtLeast((190 * density).toInt())
            )
            (pollBox.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.width = pollTargetW
                pollBox.layoutParams = lp
            }
            val voterCount = m.reactions.values.count { v -> POLL_EMOJIS.any { v.contains(it) } }
            val totalVotes = m.reactions.values.sumOf { v -> POLL_EMOJIS.count { v.contains(it) } }
            val questionView = TextView(ctx).apply {
                text = "📊 ${m.pollQuestion}"
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(normalTextColor)
                setPadding(0, (4 * density).toInt(), 0, (6 * density).toInt())
            }
            pollBox.addView(questionView)
            for ((idx, option) in m.pollOptions.withIndex()) {
                val emoji = POLL_EMOJIS.getOrElse(idx) { "" }
                val votes = m.reactions.values.count { it.contains(emoji) }
                val pct = if (totalVotes > 0) (votes * 100 / totalVotes) else 0
                val mine = m.reactions[myDeviceId]?.contains(emoji) == true
                val rowView = TextView(ctx).apply {
                    text = "${if (mine) "✅" else "▫️"} $option   •   $votes صوت ($pct٪)"
                    textSize = 14.5f
                    if (mine) setTypeface(null, Typeface.BOLD)
                    setTextColor(normalTextColor)
                    setBackgroundResource(R.drawable.bg_reply_quote)
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minHeight = (46 * density).toInt()
                    setPadding(
                        (12 * density).toInt(), (8 * density).toInt(),
                        (12 * density).toInt(), (8 * density).toInt()
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (8 * density).toInt() }
                    setOnClickListener { onPollVote(m, emoji) }
                    Motion.pressable(this)
                }
                pollBox.addView(rowView)
            }
            val footer = TextView(ctx).apply {
                text = when {
                    voterCount == 0 && m.pollMulti -> "اختيار متعدد — دوس على أي اختيارات تعجبك 👆"
                    voterCount == 0 -> "كن أول واحد يصوّت 👆 دوس على اختيارك"
                    m.pollMulti -> "عدد المصوّتين: $voterCount • اختيار متعدد ✌️"
                    else -> "عدد المصوّتين: $voterCount"
                }
                textSize = 12f
                setTextColor(metaTextColor)
                setPadding(0, (8 * density).toInt(), 0, (2 * density).toInt())
            }
            pollBox.addView(footer)
        } else {
            pollBox.visibility = View.GONE
            pollBox.removeAllViews()
            (pollBox.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.width = LinearLayout.LayoutParams.MATCH_PARENT
                pollBox.layoutParams = lp
            }
        }

        // Reactions pill
        if (m.reactions.isNotEmpty() && m.pollQuestion.isBlank()) {
            val counts = linkedMapOf<String, Int>()
            m.reactions.values.filter { it.isNotBlank() }.forEach { emoji ->
                counts[emoji] = (counts[emoji] ?: 0) + 1
            }
            if (counts.isNotEmpty()) {
                tvReactions.visibility = View.VISIBLE
                val label = counts.entries.joinToString(" ") { (e, c) ->
                    if (c > 1) "$e $c" else e
                }
                if (tvReactions.tag != label) {
                    tvReactions.tag = label
                    UiKit.pop(tvReactions)
                }
                // «الأثر»: a thin ink stroke blooms under the bubble and
                // dries over ~2 s — but ONLY when reactions actually grow
                // (an un-react or a swap never re-traces), and in groups
                // only around my own activity. First sight never traces.
                val traceKey = m.clientMsgId.ifBlank { "id:${m.id}" }
                val total = m.reactions.values.count { it.isNotBlank() }
                val myEmoji = m.reactions[myDeviceId].orEmpty()
                val prevSig = reactionSigs.put(traceKey, total to myEmoji)
                if (reactionSigs.size > 600) reactionSigs.clear()
                if (prevSig != null && total > prevSig.first &&
                    UiKit.animationsEnabled(ctx)
                ) {
                    val inGroup = groupSenderNames.isNotEmpty()
                    val mineInvolved = row.isMine || myEmoji != prevSig.second
                    if (!inGroup || mineInvolved) {
                        traceInkStroke(bubble, ctx)
                    }
                }
                tvReactions.text = label
                tvReactions.setOnClickListener { onLongPress(m) }
            } else {
                tvReactions.visibility = View.GONE
            }
        } else {
            tvReactions.visibility = View.GONE
        }

        // «الخيط» badge: roots show their reply count (tap opens the
        // thread); a thread reply surfacing in search identifies itself.
        when {
            m.threadRootId.isBlank() && m.clientMsgId in threadHiddenNewRoots -> {
                tvThread.visibility = View.VISIBLE
                tvThread.text = "🧵 خيط مخفي — رد جديد، اضغط للعرض"
                tvThread.setOnClickListener { onThreadOpen?.invoke(m) }
            }
            m.threadRootId.isNotBlank() && row.searchQuery.isNotBlank() -> {
                tvThread.visibility = View.VISIBLE
                tvThread.text = "🧵 نتيجة داخل خيط — اضغط للفتح"
                tvThread.setOnClickListener { onThreadOpen?.invoke(m) }
            }
            m.threadRootId.isBlank() && threadBadgesEnabled &&
                (threadCounts[m.clientMsgId] ?: 0) > 0 -> {
                val count = threadCounts.getValue(m.clientMsgId)
                val label = when (count) {
                    1 -> "🧵 رد واحد"
                    2 -> "🧵 ردان"
                    else -> "🧵 $count ردود"
                }
                val snippet = threadSnippets[m.clientMsgId].orEmpty()
                tvThread.visibility = View.VISIBLE
                tvThread.text = if (snippet.isNotBlank()) {
                    "$label\nآخر رد: $snippet"
                } else {
                    label
                }
                tvThread.setOnClickListener { onThreadOpen?.invoke(m) }
            }
            else -> {
                tvThread.visibility = View.GONE
                tvThread.setOnClickListener(null)
            }
        }

        bubble.setOnLongClickListener {
            Motion.breathe(bubble)
            onLongPress(m)
            true
        }
        tvBody.setOnLongClickListener {
            Motion.breathe(bubble)
            onLongPress(m)
            true
        }
    }

    private fun highlightQuery(text: String, query: String): CharSequence {
        val lowerText = text.lowercase()
        val lowerQ = query.lowercase()
        val idx = lowerText.indexOf(lowerQ)
        if (idx < 0) return text
        val sp = SpannableString(text)
        var start = idx
        while (start >= 0) {
            sp.setSpan(
                BackgroundColorSpan(0x99FACC15.toInt()),
                start,
                start + lowerQ.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            start = lowerText.indexOf(lowerQ, start + lowerQ.length)
        }
        return sp
    }

    private fun isShortEmojiOnly(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 10) return false
        var cpCount = 0
        var i = 0
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isWhitespace(cp) || cp == 0xFE0F || cp == 0x200D) continue
            if (Character.isLetterOrDigit(cp) || cp < 0x2000) return false
            cpCount++
            if (cpCount > 3) return false
        }
        return cpCount in 1..3
    }

    private object RowDiff : DiffUtil.ItemCallback<ChatRow>() {
        override fun areItemsTheSame(oldItem: ChatRow, newItem: ChatRow): Boolean = when {
            oldItem is ChatRow.E2eHeader && newItem is ChatRow.E2eHeader -> true
            oldItem is ChatRow.DateHeader && newItem is ChatRow.DateHeader -> oldItem.dayKey == newItem.dayKey
            oldItem is ChatRow.AiNote && newItem is ChatRow.AiNote -> oldItem.noteId == newItem.noteId
            oldItem is ChatRow.Msg && newItem is ChatRow.Msg -> {
                if (oldItem.message.id > 0L && newItem.message.id > 0L) {
                    oldItem.message.id == newItem.message.id
                } else {
                    oldItem.message.clientMsgId == newItem.message.clientMsgId
                }
            }
            else -> false
        }

        override fun areContentsTheSame(oldItem: ChatRow, newItem: ChatRow): Boolean =
            oldItem == newItem
    }

    inner class AiNoteVH(view: View) : RecyclerView.ViewHolder(view) {
        private val card: LinearLayout = view.findViewById(R.id.aiNoteCard)
        private val tv: TextView = view.findViewById(R.id.tvAiNoteText)

        fun bind(row: ChatRow.AiNote) {
            itemView.setOnClickListener { onAiNoteClick(row) }
            if (row.isTyping) {
                tv.text = "بيفكّر في رد... ✨"
                UiKit.pop(card)
                return
            }
            if (animatedAiNotes.add(row.noteId)) {
                // entrance: pop + gentle typewriter reveal (short, cheap, once)
                UiKit.pop(card)
                val full = row.text
                val steps = 14
                val chunk = maxOf(1, full.length / steps)
                tv.text = ""
                var shown = 0
                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                val tick = object : Runnable {
                    override fun run() {
                        shown = minOf(full.length, shown + chunk)
                        tv.text = full.substring(0, shown)
                        if (shown < full.length) handler.postDelayed(this, 28L)
                    }
                }
                handler.post(tick)
            } else {
                tv.text = row.text
            }
        }
    }

    companion object {
        val POLL_EMOJIS: List<String> = listOf("1️⃣", "2️⃣", "3️⃣", "4️⃣")

        private const val TYPE_E2E = 0
        private const val TYPE_DATE = 1
        private const val TYPE_OUT = 2
        private const val TYPE_IN = 3
        private const val TYPE_AI_NOTE = 4
    }
}
