package com.wesal.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityChatBinding
import com.wesal.chat.databinding.DialogProfileBinding
import com.wesal.chat.databinding.DialogShareCodeBinding
import com.wesal.chat.databinding.SheetMessageActionsBinding
import com.wesal.chat.databinding.SheetThreadBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import javax.crypto.spec.SecretKeySpec

class ChatActivity : AppCompatActivity() {

    private lateinit var b: ActivityChatBinding
    private lateinit var store: LocalStore
    private lateinit var adapter: MessagesAdapter
    private lateinit var layoutManager: LinearLayoutManager

    private lateinit var room: SavedRoom

    /** The transport and the call hook that were in place before this chat. */
    private var previousTransport: ((String, String, Boolean) -> Unit)? = null
    private var previousCallEnd: ((String, String, Boolean, String, Long) -> Unit)? = null

    /** True when this chat installed its own transport and hook. */
    private var callTransportInstalled = false
    private lateinit var deviceId: String
    private var aesKey: SecretKeySpec? = null

    private val messages = mutableListOf<ChatMessage>()
    private val aiNotes = ArrayList<ChatRow.AiNote>()
    private var nextAiNoteId = 1L
    private var lastRev: Long = 0L
    private var partnerStatus: PartnerStatus? = null
    private var memberCount: Int = 1
    private var lastServerNowMs: Long = System.currentTimeMillis()
    private var lastActivityMs: Long = System.currentTimeMillis()
    private var lastRenderedPartnerReadId = -1L
    private var lastRenderedPartnerTyping = false
    private var nameSyncPending: Boolean = true

    private var activeReply: ReplyRef? = null
    private var highlightedMsgId: Long = -1L
    private var searchQuery: String = ""
    private var newMessagesBelowCount: Int = 0
    private var isNearBottom: Boolean = true

    // Typing debounce state
    private var isCurrentlyTyping: Boolean = false
    private var typingStopJob: Job? = null
    private var recPresenceJob: Job? = null

    // The instant typing signal (v1.111): the server tells us the moment
    // the partner starts or stops typing, instead of us finding it out
    // on the next poll. The tracker drops anything that is older than
    // the last event it applied, and holds the state for five seconds.
    private val typingTracker = TypingTracker()
    /**
     * True when the last word on the typing state came from an instant
     * event rather than from the poll. The two are merged by their SERVER
     * timestamps: the poll's view of the partner is at least as new as
     * the event when the poll's own clock is not older.
     */
    private var typingEventIsNewest: Boolean = false
    /** The server clock of the last applied typing event (0 when unknown). */
    private var instantTypingServerMs: Long = 0L

    // Sync loop
    private var syncJob: Job? = null
    private var consecutiveFailures: Int = 0
    /** True when the chat window blocks screenshots (see the setting). */
    private var screenCaptureBlocked: Boolean = true

    /** Last sync error code — the offline strip must say WHY it failed. */
    private var lastSyncErrorCode: String = ""

    // Persistent AI companion (opt-in per chat; this device is the operator)
    private var aiCompanionJob: Job? = null
    private var aiCompanionBusy: Boolean = false
    private val aiCompanionPending = ArrayList<ChatMessage>()
    private val aiCompanionQueuedClientIds = HashSet<String>()

    // 👁 The views of MY messages (message id -> how many people opened
    // it). The number comes from the server, so it counts PEOPLE, not
    // devices of this phone.
    private val myMessageViews = LinkedHashMap<Long, Int>()
    /** The messages of others that I already reported as "opened". */
    private val reportedViewIds = HashSet<Long>()
    private var viewSyncJob: Job? = null

    // Voice recording
    private var voiceRecorder: MediaHelper.VoiceRecorder? = null
    private var isRecording: Boolean = false
    private var recTimerJob: Job? = null
    private var didFirstRender: Boolean = false
    private var lastSendModeHasText: Boolean? = null

    // Voice playback
    private var playingClientMsgId: String? = null
    private var playingProgress: Int = 0
    private var playingSec: Int = 0
    private var playbackTickJob: Job? = null

    private var groupMembers: List<GroupMember> = emptyList()

    /** Prefer the Android Photo Picker (including Google Photos providers); it needs no broad media permission. */
    private val systemPhotoPicker = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.isNotEmpty()) sendManyImages(uris)
    }


    /** Edited bitmap returned by the full-screen photo editor. */
    private var editorOverrideBmp: android.graphics.Bitmap? = null
    private var sheetPreviewRefresh: (() -> Unit)? = null

    private val fullPhotoEditorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val path = res.data?.getStringExtra(PhotoEditorActivity.EXTRA_RESULT_PATH)
            if (!path.isNullOrBlank()) {
                editorOverrideBmp = android.graphics.BitmapFactory.decodeFile(path)
                sheetPreviewRefresh?.invoke()
            }
        }
    }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceRecording()
        else Toast.makeText(this, "يجب السماح بصلاحية الميكروفون لتسجيل رسالة صوتية", Toast.LENGTH_SHORT).show()
    }

    /** The cropped picture of an outgoing message. */
    private val cropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val path = res.data?.getStringExtra(CropActivity.EXTRA_RESULT_PATH)
            if (!path.isNullOrBlank()) {
                editorOverrideBmp = android.graphics.BitmapFactory.decodeFile(path)
                sheetPreviewRefresh?.invoke()
            }
        }
    }

    /** The trimmed video of an outgoing message. */
    private val trimLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == RESULT_OK) {
            val path = res.data?.getStringExtra(VideoTrimActivity.EXTRA_RESULT_PATH)
            if (!path.isNullOrBlank()) {
                sendVideo(android.net.Uri.fromFile(java.io.File(path)), showToast = false)
            }
        }
    }

    /** Paperclip picker: truly any file type (audio, video, docs, archives…). */
    private val documentPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) handleSelectedFile(uri)
    }

    /** Engine playback observer; re-registered on every onResume so
     *  other screens (status viewer) borrowing the global listener
     *  can't leave the chat with a foreign one. */
    private val engineListener = object : AudioPlayerEngine.Listener {
        override fun onPlaybackChanged() {
            if (!::adapter.isInitialized) return
            adapter.liveMusicKey = AudioPlayerEngine.currentKey
            adapter.liveMusicPlaying = AudioPlayerEngine.playing
            adapter.liveMusicPosMs = AudioPlayerEngine.positionMs()
            adapter.liveMusicDurMs = AudioPlayerEngine.durationMs()
            val key = AudioPlayerEngine.currentKey ?: return
            val msgId = key.removePrefix("mus_").removePrefix("stk_")
            val rowPos = adapter.currentList.indexOfFirst {
                (it as? ChatRow.Msg)?.message?.let { m ->
                    m.clientMsgId == msgId || "id:${m.id}" == msgId
                } == true
            }
            if (rowPos >= 0) adapter.notifyItemChanged(rowPos)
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
        store = LocalStore(this)
        deviceId = store.getOrCreateDeviceId()

        val roomHash = intent.getStringExtra(EXTRA_ROOM_HASH)
        val loaded = roomHash?.let { store.getRoom(it) }
        if (loaded == null) {
            finish()
            return
        }
        room = loaded
        if (room.isGroup && store.isPhoneRegistered()) {
            lifecycleScope.launch {
                when (val result = SupabaseApi.getGroupAvatars(
                    store.getMyPhoneHash(), store.getAuthTokenHash(), deviceId, listOf(room.roomHash)
                )) {
                    is ApiResult.Success -> result.data.firstOrNull()?.let { info ->
                        val key = "g:" + info.roomHash
                        val old = store.getAvatarEntry(key)
                        if (old == null || old.first != info.avatarVer) {
                            store.putAvatarEntry(key, info.avatarVer, info.avatarB64)
                            if (::b.isInitialized) updateHeaderText()
                        }
                    }
                    is ApiResult.Error -> Unit // retain the last member-authorized cached image
                }
            }
        }

        b = ActivityChatBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        Motion.enterScreen(b.root)

        // Screen capture protection (on by default): no screenshots, no
        // screen recording, and no recent-apps thumbnail of the
        // conversation — which is also what keeps an on-device AI
        // assistant from reading the chat off the display.
        screenCaptureBlocked = store.isScreenCaptureBlocked()
        if (screenCaptureBlocked) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !store.isDarkMode()
            isAppearanceLightNavigationBars = !store.isDarkMode()
        }

        // THE single window-insets listener for this screen (keyboard,
        // system bars, FocusReply strip). Nothing else may register one
        // on the root view — a second registration silently replaces
        // this and the composer ends up buried under the keyboard.
        ViewCompat.setOnApplyWindowInsetsListener(b.rootLayout) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            b.chatToolbar.setPadding(dp(6), sys.top + dp(8), dp(6), dp(8))
            val bottomPad = maxOf(sys.bottom, ime.bottom)
            b.composerWrapper.setPadding(dp(8), dp(6), dp(8), bottomPad + dp(8))
            // FocusReply: the context strip never disappears while
            // typing — it compacts to one line above the keyboard.
            if (focusReplyEnabled) {
                b.tvFocusContext.visibility = View.VISIBLE
                b.tvFocusContext.maxLines = if (ime.bottom > 0) 1 else 2
            }
            if (ime.bottom > 0 && isNearBottom) {
                b.rvMessages.post { scrollToBottom(smooth = false) }
            }
            insets
        }

        setupHeader()
        setupCallTransport()
        setupFocusReply()
        setupRecyclerView()
        setupComposer()
        setupSearch()
        setupWaitingBanner()
        updateComposerState()
        if (room.isGroup) loadGroupMembers()

        // Load draft & cached messages instantly for zero-flicker open
        // A status reply (from the status viewer) wins over the saved draft.
        val incomingDraft = intent.getStringExtra(EXTRA_DRAFT_TEXT)?.takeIf { it.isNotBlank() }
        val draft = incomingDraft ?: store.getDraft(room.roomHash)
        if (draft.isNotEmpty()) {
            b.etMessage.setText(draft)
            b.etMessage.setSelection(draft.length)
            updateSendOrMicIcon()
        }

        // A status that was handed over to this person: it leaves as a
        // normal message (the picture, the song, the caption).
        val sharedPath = intent.getStringExtra(EXTRA_SHARE_STATUS_PATH)
        if (!sharedPath.isNullOrBlank()) {
            intent.removeExtra(EXTRA_SHARE_STATUS_PATH)
            sendSharedStatus(sharedPath)
        }

        lastRev = store.getLastRev(room.roomHash)
        val cached = store.loadCachedMessages(room.roomHash)
        if (cached.isEmpty() && lastRev > 0L) {
            // Cache lost/corrupt while the revision survived: without this,
            // sync would only fetch brand-new messages and the older
            // history would never come back. Refetch from the start.
            lastRev = 0L
            store.setLastRev(room.roomHash, 0L)
        }
        if (cached.isNotEmpty()) {
            messages.clear()
            messages.addAll(cached)
            renderMessages(scrollToEnd = true)
            val highlightId = intent.getLongExtra(EXTRA_HIGHLIGHT_MSG_ID, 0L)
            if (highlightId > 0L) {
                b.rvMessages.postDelayed({ jumpToMessage(highlightId) }, 450L)
            }
            // Messages that were mid-send when the app died would otherwise
            // sit at "sending" forever: retry them once (the server dedupes
            // by client id, so this can never send a message twice).
            messages
                .filter { it.senderDeviceId == deviceId && it.sendState == SendState.SENDING && it.id == 0L }
                .forEach { uploadMessage(it) }
        } else {
            b.emptyChatHint.visibility = View.VISIBLE
        }

        // Pre-derive AES key off UI thread
        lifecycleScope.launch(Dispatchers.Default) {
            aesKey = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
        }
    }

    /** Messages we already auto-retried this session (no retry storms). */
    private val autoRetriedIds = HashSet<String>()

    /**
     * The Realtime signal: the server tells us "there is something new in
     * this room" as soon as it happens, so the message shows up without
     * waiting for the next poll.
     */
    private val instantPingListener: (String) -> Unit = { roomHash ->
        if (roomHash == room.roomHash) {
            lifecycleScope.launch {
                // The poll loop may be mid-flight; the mutex makes this
                // wait instead of racing it.
                performSyncOnce()
            }
        }
    }

    /**
     * The read-receipt signal: "the partner read something in this
     * room". The tick under my message appears right away instead of on
     * the next safety net — and the signal carries no content, only the
     * room.
     */
    private val instantReadListener: (String) -> Unit = { roomHash ->
        if (roomHash == room.roomHash) {
            lifecycleScope.launch {
                performSyncOnce()
            }
        }
    }

    /**
     * The instant typing signal: "the partner started (or stopped)
     * typing", delivered in well under a second instead of on the next
     * poll. The event carries no content — only the room, a boolean and
     * the ordering number — and it is dropped when it is not newer than
     * the last one we applied.
     */
    private val instantTypingListener: (TypingEvent) -> Unit = { event ->
        if (event.roomHash == room.roomHash) {
            lifecycleScope.launch {
                val applied = typingTracker.apply(event)
                if (applied) {
                    typingEventIsNewest = true
                    instantTypingServerMs = event.serverNowMs
                    updateHeaderText()
                    scheduleTypingExpiry()
                }
            }
        }
    }

    /**
     * The typing state the user should see right now.
     *
     * Two sources can say "the partner is typing": the poll (the server's
     * own state) and the instant event. The newer one wins — the poll
     * carries what the server knows, the event carries the newer word —
     * and the event is held for five seconds, exactly like the server.
     */
    private fun partnerIsTyping(nowMs: Long = System.currentTimeMillis()): Boolean =
        if (typingEventIsNewest) {
            typingTracker.isTyping(room.roomHash, nowMs)
        } else {
            partnerStatus?.isTyping == true
        }

    /**
     * Re-draws the header when the instant typing state runs out, so a
     * lost "stopped typing" event cannot leave a ghost indicator on the
     * screen.
     */
    private val typingExpiryRunnable = Runnable {
        updateHeaderText()
    }

    private fun scheduleTypingExpiry() {
        try {
            b.root.removeCallbacks(typingExpiryRunnable)
            val until = typingTracker.expiresAtMs(room.roomHash)
            if (until <= 0L) return
            val delay = (until - System.currentTimeMillis()).coerceAtLeast(0L)
            b.root.postDelayed(typingExpiryRunnable, delay)
        } catch (_: Throwable) {
        }
    }

    override fun onResume() {
        super.onResume()
        PaperInk.apply(this, store, b.root)
        RealtimeSignal.addListener(instantPingListener)
        RealtimeSignal.addTypingListener(instantTypingListener)
        RealtimeSignal.addReadListener(instantReadListener)
        InstantDelivery.ensureRoom(this, room.roomHash)
        // Handle failures silently: anything that failed to send (e.g.
        // sent while offline, or rejected before a server fix) retries
        // itself once when the chat is opened — no error taps needed.
        if (::adapter.isInitialized) {
            val failed = messages.filter {
                it.sendState == SendState.FAILED && it.msgType != "file" &&
                    autoRetriedIds.add(it.clientMsgId)
            }
            for (m in failed) retryFailedMessage(m)
        }
        AudioPlayerEngine.listener = engineListener
        registerScreenshotWatch()
        WesalApp.guardWithLock(this)
        WesalApp.activeRoomHash = room.roomHash
        NotificationHelper.cancelRoomNotification(this, room.roomHash)
        nameSyncPending = true
        markUnreadZeroLocally()
        // The clouds of the partner's states need the list of the
        // states; it is loaded once and then kept in memory.
        if (!room.isGroup && room.partnerPhoneHash.isNotBlank() &&
            StatusRepository.ownerByHash(room.partnerPhoneHash) == null
        ) {
            lifecycleScope.launch {
                runCatching { StatusRepository.refresh(store) }.getOrNull()?.let {
                    StatusRepository.owners = it.owners
                    updatePartnerStatusBubbles()
                }
            }
        }
        store.clearAwayReplied(room.roomHash)
        persistCache()
        if (VoicePlayback.currentKey != null) {
            playingClientMsgId = VoicePlayback.currentKey
            startPlaybackTick()
        }
        startSyncLoop()
        if (isAiCompanionActive()) {
            queueAiCompanionReply(messages.toList())
        }
    }

    override fun onPause() {
        RealtimeSignal.removeListener(instantPingListener)
        RealtimeSignal.removeTypingListener(instantTypingListener)
        RealtimeSignal.removeReadListener(instantReadListener)
        unregisterScreenshotWatch()
        store.setDraft(room.roomHash, b.etMessage.text?.toString().orEmpty())
        if (isCurrentlyTyping) {
            isCurrentlyTyping = false
            // Best-effort clear typing flag
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    TypingSignal.clear(applicationContext, room.roomHash)
                } catch (_: Throwable) {
                }
            }
        }
        syncJob?.cancel()
        hideReplySuggestions()
        aiCompanionJob?.cancel()
        aiCompanionJob = null
        WesalApp.activeRoomHash = null
        // No infinite animator may outlive the visible chat: the ink blot
        // and the presence pulse stop here; onResume -> updateHeaderText
        // restarts whichever state is current.
        try {
            cancelTypingStripHide()
            b.typingStrip.removeCallbacks(typingStripHideRunnable)
            b.root.removeCallbacks(typingExpiryRunnable)
            b.viewOnlineDot.removeCallbacks(lastSeenRevealRunnable)
            b.typingDots.stop()
            UiKit.stopPulse(b.viewOnlineDot)
        } catch (_: Throwable) {
        }
        super.onPause()
    }

    override fun onStop() {
        // Voice notes keep playing in the background on purpose; only the
        // progress ticker pauses while the chat is not visible.
        playbackTickJob?.cancel()
        playbackTickJob = null
        if (isRecording) cancelVoiceRecording()
        super.onStop()
    }

    override fun onDestroy() {
        aiCompanionJob?.cancel()
        if (::adapter.isInitialized) adapter.clearBitmapCache()
        // The transport and the call hook belong to the app, not to
        // this screen: whatever was there before goes back.
        if (callTransportInstalled) {
            CallManager.transport = previousTransport
            CallManager.onCallEnded = previousCallEnd
            previousTransport = null
            previousCallEnd = null
            callTransportInstalled = false
        }
        super.onDestroy()
    }

    private fun setupHeader() {
        updateHeaderText()
        b.btnBack.setOnClickListener {
            if (isTaskRoot) {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_STAY_HOME, true)
                )
            }
            finish()
            overridePendingTransition(R.anim.activity_close_enter, R.anim.activity_close_exit)
        }
        val isPhoneDm = room.isPhoneDm()
        // Outgoing call entry points are intentionally hidden from the user interface.
        b.btnCall.visibility = View.GONE
        b.btnCall.setOnClickListener(null)
        b.headerTitleBox.apply {
            isFocusable = true
            contentDescription = "عرض رمز المحادثة"
            setOnClickListener { showShareCodeDialog() }
        }
        // Tap the contact's picture to open THEIR status (and its song).
        val partnerStatusLabel = "عرض حالة ${room.effectiveTitle()}"
        b.tvPartnerAvatar.apply {
            isFocusable = true
            contentDescription = partnerStatusLabel
            setOnClickListener { openPartnerStatus() }
        }
        b.imgPartnerAvatar.apply {
            isFocusable = true
            contentDescription = partnerStatusLabel
            setOnClickListener { openPartnerStatus() }
        }
        // The pulse itself is tappable: tap reveals the exact last-seen
        // for 3 s, tap again hides it. Discoverable without a stopwatch.
        b.viewOnlineDot.apply {
            isFocusable = true
            contentDescription = "إظهار آخر ظهور"
            setOnClickListener {
                if (room.isGroup) return@setOnClickListener
                lastSeenRevealed = !lastSeenRevealed
                contentDescription = if (lastSeenRevealed) "إخفاء آخر ظهور" else "إظهار آخر ظهور"
                removeCallbacks(lastSeenRevealRunnable)
                if (lastSeenRevealed) {
                    b.viewOnlineDot.postDelayed(lastSeenRevealRunnable, 3_000L)
                }
                updateHeaderText()
            }
        }
        // Presence is pulse-first now; the exact last-seen clock is one
        // deliberate long-press away (never ambient, never a stopwatch).
        b.headerTitleBox.setOnLongClickListener {
            val ps = partnerStatus
            val text = when {
                room.isGroup -> "مجموعة — يظهر الحضور ضمن معلومات الأعضاء"
                ps == null -> "لسه بيتصل بالخادم…"
                ps.isOnline -> "متاح الآن"
                ps.lastSeenMs > 0L -> "آخر ظهور: " + TimeFormatter.formatLastSeen(ps.lastSeenMs, lastServerNowMs)
                ps.lastSeenHidden -> "آخر ظهور مخفي من الطرف الآخر"
                ps.hasLastSeen -> "آخر ظهور مخفي من الطرف الآخر"
                else -> "لسه مفيش نشاط مسجّل — الطرف التاني لسه ما فتحش المحادثة"
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("حضور ${room.effectiveTitle()}")
                .setMessage(text)
                .setPositiveButton("تمام", null)
                .show()
            true
        }
        b.btnMore.setOnClickListener { anchor ->
            val menu = PopupMenu(this, anchor)
            val isAutoPaired = room.isAutoPaired()
            // Menu order follows frequency and risk: info/tools first,
            // privacy and management next, destructive actions last.
            // Search is intentionally not repeated here; it has a header button.
            menu.menu.add(0, 1, 0, if (isPhoneDm) "معلومات الاتصال" else if (isAutoPaired) "معلومات التشفير" else "كود المحادثة والمشاركة")
            menu.menu.add(0, 10, 1, "الرسائل المفضلة")
            menu.menu.add(0, 8, 2, "لخّص ما فاتني (AI)")
            // The AI companion is a group thing: in a private chat there
            // is no "third party" to be — only the two of you.
            if (aiCompanionAllowed()) {
                menu.menu.add(0, 13, 3, if (isAiCompanionActive()) "إيقاف رفيق AI في المحادثة" else "تشغيل رفيق AI في المحادثة")
            }
            menu.menu.add(0, 9, 4, "خلفية وثيم المحادثة")
            val disappearText = when (room.disappearingHours) {
                24 -> "رسائل ذاتية الاختفاء: ٢٤ ساعة"
                24 * 7 -> "رسائل ذاتية الاختفاء: ٧ أيام"
                else -> "رسائل ذاتية الاختفاء: إيقاف"
            }
            menu.menu.add(0, 6, 5, disappearText)
            menu.menu.add(0, 11, 6, if (store.isChatLocked(room.roomHash)) "فك قفل المحادثة" else "قفل المحادثة برمز سري")
            // ANY conversation can be pinned — it stays at the top of
            // the list.
            menu.menu.add(0, 16, 6, if (store.isChatPinned(room.roomHash)) "إلغاء تثبيت المحادثة" else "تثبيت المحادثة")
            menu.menu.add(0, 17, 6, "قوة العلاقة")
            if (isPhoneDm) {
                val blockText = if (room.iBlocked) "إلغاء الحظر" else "حظر الاتصال"
                menu.menu.add(0, 5, 7, blockText)
            }
            if (room.isGroup) {
                menu.menu.add(0, 12, 8, "إدارة أعضاء المجموعة والمشرفين")
            }
            menu.menu.add(0, 14, 9, "تصدير المحادثة كنص")
            menu.menu.add(0, 15, 10, if (focusReplyEnabled) "إنهاء الرد المطوّل" else "رد مطوّل (وضع التركيز)")
            menu.menu.add(0, 3, 10, "حذف الدردشة نهائيًا (من الخادم)")
            menu.menu.add(0, 4, 11, "مغادرة وحذف المحادثة")
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> showShareCodeDialog()
                    2 -> openSearchBar()
                    3 -> confirmClearChat()
                    4 -> confirmLeaveRoom()
                    5 -> toggleBlockPhoneUser()
                    6 -> showDisappearingDialog()
                    8 -> confirmCatchMeUp()
                    9 -> showChatThemeSheet()
                    10 -> showStarredMessages()
                    11 -> toggleChatLock()
                    12 -> showGroupMembersManager()
                    13 -> if (isAiCompanionActive()) confirmStopAiCompanion() else confirmStartAiCompanion()
                    14 -> confirmExportChat()
                    15 -> toggleFocusReply()
                    16 -> {
                        val nowPinned = !store.isChatPinned(room.roomHash)
                        store.setChatPinned(room.roomHash, nowPinned)
                        Toast.makeText(
                            this,
                            if (nowPinned) "تم تثبيت المحادثة" else "تم إلغاء تثبيت المحادثة",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    17 -> showRelationshipScore()
                }
                true
            }
            menu.show()
        }
    }

    /**
     * The strength of the relationship with this person: it rises with
     * the volume of the conversation.
     */
    private fun showRelationshipScore() {
        val cached = runCatching { store.loadCachedMessages(room.roomHash) }.getOrDefault(emptyList())
        val now = System.currentTimeMillis()
        val result = RelationshipScore.compute(
            cached.map { RelationshipScore.Message(mine = it.senderDeviceId == deviceId, at = it.createdAtMs) },
            now
        )
        if (cached.isEmpty()) {
            Toast.makeText(this, "لا توجد رسائل بعد — ابدأ المحادثة", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("قوة العلاقة")
            .setMessage(
                "${result.score}% — ${result.label()}\n\n" +
                    "عدد الرسائل: ${result.messages}\n" +
                    "مدة التواصل: ${result.days} يوم\n" +
                    "توازن الرسائل: ${result.balance}%\n\n" +
                    "كل ما الكلام يزيد، العلاقات تقوى."
            )
            .setPositiveButton("تمام", null)
            .show()
    }

    private var lastTypingVisible: Boolean = false
    private var lastStatusText: String = ""

    private val typingStripHideRunnable = Runnable { b.typingStrip.visibility = View.GONE }

    /**
     * Hides the typing strip after the ink has dried (~300 ms) instead of
     * instantly — if typing resumes inside that window the hide is
     * cancelled and the blot simply re-wets, never vanishing/reappearing.
     */
    private fun scheduleTypingStripHide() {
        if (b.typingStrip.visibility != View.VISIBLE) return
        b.typingStrip.removeCallbacks(typingStripHideRunnable)
        b.typingStrip.postDelayed(typingStripHideRunnable, 320L)
    }

    private fun cancelTypingStripHide() {
        b.typingStrip.removeCallbacks(typingStripHideRunnable)
    }

    /** Ink-blot typing indicator + a soft slide-in when the strip appears. */
    private fun updateTypingDots(active: Boolean) {
        if (!active) {
            b.recWavePartner.stop()
            b.recWavePartner.visibility = View.GONE
            b.typingDots.visibility = View.VISIBLE
        }
        if (active) {
            b.typingDots.start()
            if (!lastTypingVisible && UiKit.animationsEnabled(this)) {
                b.typingStrip.alpha = 0f
                b.typingStrip.translationY = 8f * resources.displayMetrics.density
                b.typingStrip.animate().alpha(1f).translationY(0f).setDuration(220L).start()
            }
        } else {
            b.typingDots.stop()
        }
        lastTypingVisible = active
    }

    /** Fades the header status (online / last seen / typing) whenever it actually changes. */
    private fun animateStatusIfChanged() {
        val now = b.tvPartnerStatus.text?.toString().orEmpty()
        if (now != lastStatusText) {
            lastStatusText = now
            if (UiKit.animationsEnabled(this)) {
                b.tvPartnerStatus.alpha = 0.25f
                b.tvPartnerStatus.translationY = 3f * resources.displayMetrics.density
                b.tvPartnerStatus.animate().alpha(1f).translationY(0f).setDuration(260L).start()
            }
        }
        // «النبض»: a living presence dot — green breathing when available,
        // burnt-orange while typing/recording, hollow and still when away.
        if (b.viewOnlineDot.visibility == View.VISIBLE && !presenceStaticDot) UiKit.startPulse(b.viewOnlineDot)
        else UiKit.stopPulse(b.viewOnlineDot)
    }

    /** True while the presence dot shows the still grey "away" state. */
    private var presenceStaticDot = false

    /** Exact last-seen temporarily revealed by tapping the pulse dot. */
    private var lastSeenRevealed = false
    private val lastSeenRevealRunnable = Runnable {
        lastSeenRevealed = false
        b.viewOnlineDot.contentDescription = "إظهار آخر ظهور"
        updateHeaderText()
    }

    // ---- «النبض الجماعي»: anonymous counts for small groups (5–10) ----

    private var groupPulseText: String = ""
    private var groupPulseFetchedAtMs: Long = 0L
    private var groupPulseFetching = false

    /**
     * One tiny request per 30 s, only while this group chat is open,
     * only for 5–10 member groups (smaller would de-anonymize), never
     * on a dying battery, and zero notifications — the header updates
     * silently. Mode 2 (nobody) disables it entirely, mutually.
     */
    private fun maybeFetchGroupPulse(memberCount: Int) {
        if (!room.isGroup) return
        if (store.getGroupPulseMode() == 2) return
        if (memberCount !in 5..10) return
        val now = System.currentTimeMillis()
        if (groupPulseFetching || now - groupPulseFetchedAtMs < 30_000L) return
        try {
            val bm = getSystemService(android.content.Context.BATTERY_SERVICE)
                as? android.os.BatteryManager
            val capacity = bm?.getIntProperty(
                android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY
            ) ?: 100
            val charging = bm?.isCharging == true
            if (capacity in 0..19 && !charging) return
        } catch (_: Throwable) {
        }
        groupPulseFetching = true
        lifecycleScope.launch {
            try {
                val res = SupabaseApi.groupPulse(
                    room.roomHash, store.getMyPhoneHash(), store.getAuthTokenHash()
                )
                if (res is ApiResult.Success && res.data.memberCount in 5..10) {
                    val members = res.data.memberCount
                    val online = res.data.onlineCount
                    groupPulseText = buildString {
                        when {
                            online == 0 -> append("لا يوجد أعضاء متاحون الآن")
                            // Anti-inference: if online members are more
                            // than half the group, naming the count names
                            // the offline ones by elimination. Show the
                            // fact, never the number.
                            members < online * 2 -> append("يوجد أعضاء متاحون")
                            else -> append("$online متاح")
                        }
                        if (res.data.typingCount > 0) {
                            // No number: in a 5–10 group "1 typing" would
                            // identify the person by elimination.
                            append(" • أحد الأعضاء يكتب")
                        }
                    }
                    groupPulseFetchedAtMs = System.currentTimeMillis()
                    updateHeaderText()
                }
            } catch (_: Throwable) {
            } finally {
                groupPulseFetching = false
            }
        }
    }

    // ---- «المزاج»: on-device conversation weather (info screen only) ----

    private var moodFingerprint: Int = Int.MIN_VALUE

    private fun evaluateMood(): MoodEngine.Result =
        MoodEngine.evaluate(messages, room.isGroup) { m ->
            store.getVoiceTranscript(m.clientMsgId.ifEmpty { "id_${m.id}" })
        }

    private fun moodInfoLine(): String = evaluateMood().label

    /**
     * Records today's mood bucket (band only, never per-message data),
     * re-evaluated only when the tail of the conversation changes.
     */
    private fun maybeRecordMoodBucket() {
        if (!store.isMoodEnabled() || messages.isEmpty()) return
        var fp = messages.size
        for (m in messages.takeLast(50)) {
            fp = fp * 31 + m.clientMsgId.hashCode()
            fp = fp * 31 + m.threadRootId.hashCode()
            fp = fp * 31 + m.reactions.hashCode()
            fp = fp * 31 + m.text.hashCode()
        }
        if (fp == moodFingerprint) return
        moodFingerprint = fp
        val band = evaluateMood().band
        if (band.isNotBlank()) {
            store.recordMoodBucket(
                room.roomHash,
                TimeFormatter.formatDayKey(System.currentTimeMillis()),
                band
            )
        }
    }

    /** One-line presence summary for info screens (always visible there). */
    private fun presenceInfoLine(): String {
        val ps = partnerStatus
        return when {
            room.isGroup -> "يظهر حضور كل عضو في قائمة الأعضاء"
            ps == null -> "آخر ظهور: جارٍ الاتصال بالخادم…"
            ps.isOnline -> "متاح الآن"
            ps.lastSeenMs > 0L -> "آخر ظهور: " +
                TimeFormatter.formatLastSeen(ps.lastSeenMs, lastServerNowMs)
            ps.lastSeenHidden -> "آخر ظهور مخفي من الطرف الآخر"
            ps.hasLastSeen -> "آخر ظهور مخفي من الطرف الآخر"
            else -> "لا يوجد نشاط مسجّل بعد"
        }
    }

    /**
     * Presence by SHAPE as well as colour (colour-blind safe):
     * filled disc = available, hollow ring = away, orange disc with a
     * pale core = typing/recording.
     */
    private fun tintPresenceDot(mode: Int) {
        b.viewOnlineDot.setBackgroundResource(
            when (mode) {
                1 -> R.drawable.bg_pulse_available
                2 -> R.drawable.bg_pulse_typing
                else -> R.drawable.bg_pulse_away
            }
        )
    }

    /**
     * The states of this person, as little clouds under their name.
     * They only show when the person actually has states right now.
     */
    private fun updatePartnerStatusBubbles() {
        val hash = room.partnerPhoneHash
        val bubbles = b.partnerStatusBubbles
        if (room.isGroup || hash.isBlank()) {
            bubbles.visibility = View.GONE
            bubbles.setCount(0)
            return
        }
        val owner = StatusRepository.ownerByHash(hash)
        val count = owner?.items?.size ?: 0
        if (count <= 0) {
            bubbles.visibility = View.GONE
            bubbles.setCount(0)
            return
        }
        bubbles.visibility = View.VISIBLE
        bubbles.setCount(count)
        bubbles.setBubbleColor(store.getStatusBubbleColor(hash))
        bubbles.contentDescription = "$count حالة"
    }

    private fun updateHeaderText() {
        val customTitle = if (!room.isGroup) store.getCustomName(room.partnerPhoneHash) else ""
        b.tvPartnerName.text = customTitle.ifBlank { room.effectiveTitle() }
        updatePartnerStatusBubbles()
        b.tvPartnerAvatar.text = if (room.isGroup) "م" else room.avatarLetter()
        UiKit.avatarGradient(b.tvPartnerAvatar, room.roomHash)
        val partnerBmp = when {
            room.isGroup -> store.avatarBitmap("g:" + room.roomHash)
            room.partnerPhoneHash.isNotBlank() -> store.avatarBitmap(room.partnerPhoneHash)
            else -> null
        }
        if (partnerBmp != null) {
            b.imgPartnerAvatar.setImageBitmap(partnerBmp)
            b.imgPartnerAvatar.visibility = View.VISIBLE
        } else {
            b.imgPartnerAvatar.visibility = View.GONE
        }

        if (room.iBlocked || room.blockedMe) {
            b.viewOnlineDot.visibility = View.GONE
            UiKit.stopPulse(b.viewOnlineDot)
            b.tvPartnerStatus.text = if (room.iBlocked) "أنت حظرت هذا الاتصال" else "هذا الاتصال حظرك"
            b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.status_danger))
            b.typingStrip.visibility = View.GONE
            return
        }

        if (room.isGroup && !partnerIsTyping()) {
            b.viewOnlineDot.visibility = View.GONE
            val count = if (room.groupMemberCount > 0) room.groupMemberCount else memberCount
            maybeFetchGroupPulse(count)
            val pulsePart = if (
                groupPulseText.isNotBlank() &&
                System.currentTimeMillis() - groupPulseFetchedAtMs < 45_000L
            ) {
                " • $groupPulseText"
            } else {
                ""
            }
            b.tvPartnerStatus.text = "مجموعة · $count عضو · مشفّرة$pulsePart"
            b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            b.typingStrip.visibility = View.GONE
            b.waitingBanner.visibility = View.GONE
            applyDeliveryBar()
            updateTypingDots(false)
            animateStatusIfChanged()
            return
        }

        val ps = partnerStatus
        // The partner's typing state, merged from the poll and from the
        // instant event (whichever is newer).
        val partnerTyping = partnerIsTyping()
        when {
            consecutiveFailures >= 2 -> {
                b.viewOnlineDot.visibility = View.GONE
                b.tvPartnerStatus.text = "جاري إعادة الاتصال..."
                b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.status_warn_text))
                b.typingStrip.visibility = View.GONE
            }
            ps == null -> {
                b.viewOnlineDot.visibility = View.GONE
                b.tvPartnerStatus.text = if (memberCount < 2) "في انتظار انضمام الطرف الآخر..." else "متصل بالخادم"
                b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                b.typingStrip.visibility = View.GONE
            }
            ps.isRecording -> {
                b.viewOnlineDot.visibility = View.VISIBLE
                presenceStaticDot = false
                tintPresenceDot(2)
                b.tvPartnerStatus.text = "يسجل رسالة صوتية…"
                b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.status_typing))
                cancelTypingStripHide()
                b.typingStrip.visibility = View.VISIBLE
                b.typingDots.visibility = View.GONE
                b.recWavePartner.visibility = View.VISIBLE
                b.recWavePartner.start()
                b.tvTypingLabel.text = "${room.effectiveTitle()} يسجل الآن"
            }
            partnerTyping -> {
                b.viewOnlineDot.visibility = View.VISIBLE
                presenceStaticDot = false
                tintPresenceDot(2)
                b.tvPartnerStatus.text = "يكتب الآن..."
                b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.status_typing))
                cancelTypingStripHide()
                b.typingStrip.visibility = View.VISIBLE
                b.typingDots.visibility = View.VISIBLE
                b.recWavePartner.visibility = View.GONE
                b.recWavePartner.stop()
                b.tvTypingLabel.text = "${room.effectiveTitle()} يكتب الآن"
            }
            ps.isOnline -> {
                b.viewOnlineDot.visibility = View.VISIBLE
                presenceStaticDot = false
                tintPresenceDot(1)
                b.tvPartnerStatus.text = "متاح الآن"
                b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.status_online))
                scheduleTypingStripHide()
            }
            else -> {
                // Away: hollow still ring. The last-seen time is RIGHT
                // THERE under the name — the user asked for it, and
                // "مش متاح" told them nothing at all.
                b.viewOnlineDot.visibility = View.VISIBLE
                presenceStaticDot = true
                tintPresenceDot(3)
                b.tvPartnerStatus.text = when {
                    ps.lastSeenMs > 0L ->
                        "آخر ظهور: " + TimeFormatter.formatLastSeen(ps.lastSeenMs, lastServerNowMs)
                    ps.lastSeenHidden -> "آخر ظهور مخفي من الطرف الآخر"
                    ps.hasLastSeen -> "آخر ظهور مخفي من الطرف الآخر"
                    else -> "لا يوجد نشاط مسجّل بعد"
                }
                b.tvPartnerStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                scheduleTypingStripHide()
            }
        }

        updateTypingDots(
            b.typingStrip.visibility == View.VISIBLE &&
                (partnerTyping || ps?.isRecording == true)
        )
        animateStatusIfChanged()
        b.waitingBanner.visibility = if (!room.isAutoPaired() && memberCount < 2 && ps == null) View.VISIBLE else View.GONE
        applyDeliveryBar()
    }

    /**
     * The strip used to always claim «لا يوجد اتصال بالإنترنت» even when the
     * server itself answered with an error — a wrong diagnosis shown to the
     * user. Now it names the real cause.
     */
    private fun offlineBarText(): String = when {
        lastSyncErrorCode == "network" ->
            "مفيش اتصال بالإنترنت — جاري إعادة المحاولة..."
        lastSyncErrorCode.isBlank() ->
            "جاري إعادة الاتصال..."
        else ->
            "السيرفر عنده مشكلة شوية — جاري إعادة المحاولة..."
    }

    /**
     * The bar that tells the truth about the delivery path. When the
     * Realtime socket is down but the sync itself works, the app is
     * silently back on the slow path — the user deserves to know that
     * instead of discovering it as "the app feels slow".
     */
    private fun deliveryBarText(): String? {
        if (consecutiveFailures >= 2) return offlineBarText()
        if (!DeliveryHealth.isDegraded()) return null
        // The truth, plus what is already working: the ordinary sync
        // runs at the speed the user picked.
        val speed = DeliveryPolicy.speedLabel(store.getSyncSpeed())
        return "التوصيل الفوري مش متاح دلوقتي — المزامنة الاعتيادية شغالة ($speed)"
    }

    /** Applies the delivery strip (visible only when something is off). */
    private fun applyDeliveryBar() {
        val text = deliveryBarText()
        if (text == null) {
            b.tvOfflineBar.visibility = View.GONE
        } else {
            b.tvOfflineBar.visibility = View.VISIBLE
            b.tvOfflineBar.text = text
        }
        // The truth about the other side: a person who blocked this
        // account cannot receive anything and cannot answer. The user
        // deserves to know instead of watching a one-sided chat.
        b.tvBlockedMeBar.visibility =
            if (room.blockedMe && !room.iBlocked) View.VISIBLE else View.GONE
    }

    private fun setupWaitingBanner() {
        b.tvWaitingCode.text = if (room.pin.isNotEmpty()) {
            "${room.displayCode}  •  PIN: ${room.pin}"
        } else {
            room.displayCode
        }
        b.btnBannerCopy.setOnClickListener {
            val txt = if (room.pin.isNotEmpty()) "${room.displayCode}\nPIN: ${room.pin}" else room.displayCode
            copyText(txt, "تم نسخ الكود ✓")
        }
        b.btnBannerShare.setOnClickListener { shareInvite() }
    }

    private fun setupRecyclerView() {
        layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        adapter = MessagesAdapter(
            scope = lifecycleScope,
            onLongPress = { msg -> showMessageActionsSheet(msg) },
            onImageClick = { msg -> openImageViewer(msg) },
            onVideoClick = { msg -> handleVideoClick(msg) },
            onVoiceToggle = { msg -> toggleVoicePlayback(msg) },
            onVoiceSpeed = { msg -> cycleVoiceSpeed(msg) },
            onReplyClick = { targetId -> jumpToMessage(targetId) },
            onRetryClick = { msg -> retryFailedMessage(msg) },
            onSwipeReply = { msg -> startReply(msg) },
            onPollVote = { msg, emoji -> votePoll(msg, emoji) },
            onDoubleTapReact = { msg -> if (!msg.isDeleted && msg.id > 0L) sendReaction(msg, "❤️") },
            onAiNoteClick = { note -> if (!note.isTyping) copyText(note.text, "تم نسخ رد الذكاء ✓") },
            onFileClick = { msg -> handleFileClick(msg) },
            onMusicToggle = { msg -> toggleMusicMessage(msg) },
            onMusicSeek = { frac -> AudioPlayerEngine.seekToFraction(frac) },
            // The pictures that are not in memory wait in their cached
            // media file; they are read only when the row is shown.
            mediaProvider = { msg -> store.cachedMediaBytes(room.roomHash, msg.mediaFile) },
        )
        adapter.myDeviceId = deviceId
        adapter.onThreadOpen = { msg -> openThreadFor(msg) }
        adapter.voiceSpeedLabel = voiceSpeedLabel()
        adapter.voiceTranscripts = store.getAllVoiceTranscripts()
        VoicePlayback.listener = VoicePlayback.Listener {
            if (VoicePlayback.currentKey != null) startPlaybackTick()
        }
        // Shared media engine (music): one stream at a
        // time app-wide; starting it stops voice notes and vice versa.
        AudioPlayerEngine.init(this)
        AudioPlayerEngine.stopExternalAudio = { VoicePlayback.stop() }
        AudioPlayerEngine.onPlaybackError = { reason ->
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
        }
        AudioPlayerEngine.listener = engineListener
        attachSwipeToReply()
        // The RecyclerView viewport keeps the same measured bounds while
        // rows change. Avoid re-measuring its parent on every message diff.
        b.rvMessages.setHasFixedSize(true)
        b.rvMessages.layoutManager = layoutManager
        b.rvMessages.adapter = adapter
        applyChatTheme()
        adapter.starredIds = store.getStarredIds(room.roomHash)
        enforceChatLock()
        b.rvMessages.itemAnimator = null

        b.rvMessages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val total = adapter.itemCount
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                val near = total == 0 || lastVisible >= total - 3
                isNearBottom = near
                if (near) {
                    newMessagesBelowCount = 0
                    b.btnScrollBottom.visibility = View.GONE
                    b.tvNewBelowBadge.visibility = View.GONE
                } else {
                    b.btnScrollBottom.visibility = View.VISIBLE
                }
            }
        })

        b.btnScrollBottom.setOnClickListener {
            newMessagesBelowCount = 0
            b.btnScrollBottom.visibility = View.GONE
            b.tvNewBelowBadge.visibility = View.GONE
            scrollToBottom(smooth = true)
        }
    }

    private fun setupComposer() {
        b.btnCancelReply.setOnClickListener { clearReply() }

        b.etMessage.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateSendOrMicIcon()
                val hasText = !s.isNullOrBlank()
                if (hasText) hideReplySuggestions()
                if (hasText) {
                    lastActivityMs = System.currentTimeMillis()
                    if (!isCurrentlyTyping) {
                        isCurrentlyTyping = true
                        // The signal goes out NOW, not on the next poll:
                        // that is the whole point of the instant typing
                        // indicator.
                        TypingSignal.setTyping(applicationContext, room.roomHash, true)
                    }
                    typingStopJob?.cancel()
                    typingStopJob = lifecycleScope.launch {
                        delay(3_200L)
                        if (isCurrentlyTyping) {
                            isCurrentlyTyping = false
                            TypingSignal.setTyping(applicationContext, room.roomHash, false)
                        }
                    }
                } else if (isCurrentlyTyping) {
                    isCurrentlyTyping = false
                    TypingSignal.setTyping(applicationContext, room.roomHash, false)
                    typingStopJob?.cancel()
                }
            }
        })

        b.btnSendOrMic.setOnClickListener {
            val text = b.etMessage.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                b.etMessage.setText("")
                hideReplySuggestions()
                store.setDraft(room.roomHash, "")
                isCurrentlyTyping = false
                TypingSignal.setTyping(applicationContext, room.roomHash, false)
                typingStopJob?.cancel()
                sendTextMessage(text)
            } else {
                checkAudioPermAndRecord()
            }
        }

        b.btnAttachImage.setOnClickListener { showAttachSheet() }
        b.btnComposerAi.setOnClickListener { onComposerAiTapped() }
        b.btnStopAiCompanion.setOnClickListener { confirmStopAiCompanion() }
        updateAiCompanionUi()

        b.btnCancelRec.setOnClickListener { trashCancelRecording() }
        b.btnSendRec.setOnClickListener { finishAndSendVoiceRecording() }
        setupRecordingGestures()
        Motion.pressable(b.btnSendOrMic)
        Motion.pressable(b.btnAttachImage)
        Motion.pressable(b.btnComposerAi)
        Motion.pressable(b.btnSearch)
        Motion.pressable(b.btnMore)
        Motion.pressable(b.btnScrollBottom)
        Motion.pressable(b.btnBack)
        b.btnSendOrMic.setOnLongClickListener {
            showScheduleDialog()
            true
        }
        b.pinnedBar.setOnClickListener {
            if (room.pinnedMsgId > 0L) jumpToMessage(room.pinnedMsgId)
        }
        b.btnUnpin.setOnClickListener { pinMessage(null) }
        b.scheduledBar.setOnClickListener { confirmCancelScheduled() }
        updatePinnedBar()
        updateScheduledBar()
    }

    private fun updateSendOrMicIcon() {
        val hasText = !b.etMessage.text.isNullOrBlank()
        b.btnSendOrMic.setImageResource(if (hasText) R.drawable.ic_send else R.drawable.ic_mic)
        b.btnSendOrMic.contentDescription = if (hasText) "إرسال" else "تسجيل صوتي"
        if (lastSendModeHasText != null && lastSendModeHasText != hasText) {
            UiKit.pop(b.btnSendOrMic)
        }
        lastSendModeHasText = hasText
    }

    private fun setupSearch() {
        b.btnSearch.setOnClickListener {
            if (b.searchBar.visibility == View.VISIBLE) closeSearchBar() else openSearchBar()
        }
        b.btnCloseSearch.setOnClickListener { closeSearchBar() }
        b.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString()?.trim().orEmpty()
                renderMessages(scrollToEnd = false)
                if (searchQuery.isNotEmpty()) {
                    val matches = messages.count {
                        !it.isDeleted && (it.text.contains(searchQuery, ignoreCase = true) ||
                            (it.msgType == "file" && it.fileName.contains(searchQuery, ignoreCase = true)))
                    }
                    b.tvSearchCount.text = "$matches نتيجة"
                } else {
                    b.tvSearchCount.text = ""
                }
            }
        })
    }

    private fun openSearchBar() {
        b.searchBar.visibility = View.VISIBLE
        b.etSearch.requestFocus()
    }

    private fun closeSearchBar() {
        b.searchBar.visibility = View.GONE
        b.etSearch.setText("")
        searchQuery = ""
        b.tvSearchCount.text = ""
        renderMessages(scrollToEnd = false)
    }

    /** Opens the attachment action grid; media is opened only after choosing Gallery or Camera. */
    private fun showAttachSheet() {
        // The attach sheet must never take the screen down.
        try {
            showAttachSheetSafe()
        } catch (_: Throwable) {
            Toast.makeText(this, "مقدرناش نفتح قائمة الإرفاق", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAttachSheetSafe() {
        val actions = listOf(
            MediaAttachSheet.Action("المعرض", R.drawable.ic_image_white) { launchSystemPhotoPicker() },
            MediaAttachSheet.Action("موسيقى", R.drawable.ic_music_note) { showMusicSheet() },
            MediaAttachSheet.Action("GIF", R.drawable.ic_gif_white) {
                GifPicker.show(this) { bytes -> sendGifBytes(bytes) }
            },
            MediaAttachSheet.Action("استطلاع", R.drawable.ic_poll) { showPollDialog() },
            MediaAttachSheet.Action("موقع", R.drawable.ic_location) { shareLocationOnce() },
            MediaAttachSheet.Action("ملف", R.drawable.ic_attach) { launchDocumentPicker(fromDevice = true) },
            MediaAttachSheet.Action("Drive", R.drawable.ic_cloud) { launchDocumentPicker(fromDevice = false) }
        )
        MediaAttachSheet.show(
            activity = this,
            actions = actions,
            onCamera = { launchAppCamera() }
        )
    }

    /**
     * More than one picture at once: every picture becomes its own
     * message, sent one after the other.
     */
    private fun sendManyImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        Toast.makeText(this, "جاري تجهيز ${uris.size} صورة...", Toast.LENGTH_SHORT).show()
        val replySnap = activeReply
        lifecycleScope.launch {
            uris.forEachIndexed { index, uri ->
                val mime = withContext(Dispatchers.IO) { contentResolver.getType(uri) ?: "" }
                // A video inside the multi-selection: it goes up as a
                // file with its first frame, exactly like a single one.
                if (mime.startsWith("video/", ignoreCase = true)) {
                    sendVideo(uri, showToast = false)
                    return@forEachIndexed
                }
                val compressed = withContext(Dispatchers.IO) {
                    MediaHelper.compressImageUri(this@ChatActivity, uri, applyExifRotation = true)
                }
                if (compressed == null) return@forEachIndexed
                val msg = ChatMessage(
                    id = 0L,
                    rev = 0L,
                    clientMsgId = UUID.randomUUID().toString(),
                    senderDeviceId = deviceId,
                    msgType = "image",
                    text = if (index == 0) b.etMessage.text?.toString()?.trim().orEmpty() else "",
                    mediaBase64 = compressed.base64,
                    mediaMime = "image/jpeg",
                    reply = if (index == 0) replySnap else null,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
                dispatchOptimisticMessage(msg)
            }
            if (b.etMessage.text?.toString()?.isNotBlank() == true) {
                b.etMessage.setText("")
                store.setDraft(room.roomHash, "")
            }
            clearReply()
        }
    }

    /**
     * A video from the phone: it goes as a file with its first frame.
     *
     * The user is asked first: a long video can be cut with the strip
     * and the two handles before it goes.
     */
    private fun handleSelectedVideo(uri: Uri) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("الفيديو")
            .setMessage("عايز تقص الفيديو الأول؟")
            .setPositiveButton("قص الفيديو") { _, _ -> openTrimForVideo(uri) }
            .setNegativeButton("إرسال زي ما هو") { _, _ -> sendVideo(uri, showToast = true) }
            .show()
    }

    /** Copies the picked video into the cache and opens the trimmer. */
    private fun openTrimForVideo(uri: Uri) {
        Toast.makeText(this, "جارٍ تجهيز الفيديو...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                try {
                    val picked = MediaHelper.readUriBytes(
                        this@ChatActivity, uri, MediaHelper.MAX_VIDEO_BYTES
                    ) ?: return@withContext null
                    val f = java.io.File(
                        cacheDir,
                        "wesal_chat_video_${System.currentTimeMillis()}.mp4"
                    )
                    f.writeBytes(picked.first)
                    f
                } catch (_: Throwable) {
                    null
                }
            }
            if (file == null) {
                Toast.makeText(this@ChatActivity, "تعذر تجهيز الفيديو للقص", Toast.LENGTH_SHORT).show()
                return@launch
            }
            trimLauncher.launch(
                android.content.Intent(this@ChatActivity, VideoTrimActivity::class.java)
                    .putExtra(VideoTrimActivity.EXTRA_FILE_PATH, file.absolutePath)
            )
        }
    }

    /**
     * The video itself goes up in the file chunks, and its first frame
     * travels inside the message: the chat shows the frame, the same
     * progress bar as the pictures and the same X that stops the upload.
     */
    private fun sendVideo(uri: Uri, showToast: Boolean, caption: String = "") {
        if (showToast) Toast.makeText(this, "جاري تجهيز الفيديو...", Toast.LENGTH_SHORT).show()
        // The permission has to outlive this screen: the upload may be
        // retried later (a weak network, a restart).
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Throwable) {
            // MediaStore and the photo picker give a temporary grant only.
        }
        lifecycleScope.launch {
            val mime = withContext(Dispatchers.IO) {
                contentResolver.getType(uri) ?: "video/mp4"
            }
            val thumb = withContext(Dispatchers.IO) {
                MediaHelper.videoThumbnail(this@ChatActivity, uri)
            }
            if (thumb == null) {
                Toast.makeText(this@ChatActivity, "تعذر تجهيز الفيديو", Toast.LENGTH_SHORT).show()
                return@launch
            }
            var fileName = "video.mp4"
            var fileSize = 0L
            withContext(Dispatchers.IO) {
                try {
                    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            if (nameIdx >= 0) {
                                fileName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: fileName
                            }
                            if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            // A video that is too big never gets through: the user is
            // told the limit instead of waiting for a failed upload.
            // The limit follows the file setting when the user raised it.
            val videoLimit = minOf(
                MediaHelper.MAX_VIDEO_BYTES.toLong(),
                store.getFileMaxMb().toLong() * 1024L * 1024L
            )
            if (fileSize > videoLimit) {
                Toast.makeText(
                    this@ChatActivity,
                    "الفيديو أكبر من ${FileStorage.formatSize(videoLimit)} — اختار فيديو أقصر",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            val replySnap = activeReply
            clearReply()
            val msg = ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                // The server knows "file": the video itself goes up in
                // the file chunks, and the first frame travels inside the
                // message so the chat can show it right away.
                msgType = "file",
                text = caption,
                // The first frame travels with the message: the chat can
                // show the video before it is downloaded.
                mediaBase64 = thumb.base64,
                mediaMime = mime,
                fileName = fileName.take(180),
                fileSize = fileSize,
                localFileUri = uri.toString(),
                reply = replySnap,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
            dispatchOptimisticMessage(msg)
        }
    }

    /** The songs sheet (Wesal's own search — never the phone's library). */
    private fun showMusicSheet() {
        StatusMusicPicker.show(this) { track -> sendMusicTrack(track) }
    }

    private val appCameraLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(CameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            handleSelectedImage(android.net.Uri.fromFile(java.io.File(path)), fromCamera = true)
        }
    }

    private fun launchAppCamera() {
        appCameraLauncher.launch(Intent(this, CameraActivity::class.java))
    }

    // ------------------------------------------------ one-time location share

    private val locationPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) fetchAndSendLocation()
        else Toast.makeText(this, "نحتاج إذن الموقع لمشاركته في المحادثة", Toast.LENGTH_LONG).show()
    }

    /** 📍 in the attach sheet: ask once, send the current position once. */
    private fun shareLocationOnce() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.ACCESS_COARSE_LOCATION
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            fetchAndSendLocation()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    android.Manifest.permission.ACCESS_FINE_LOCATION,
                    android.Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    private fun fetchAndSendLocation() {
        Toast.makeText(this, "جارٍ تحديد موقعك…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val loc = withContext(Dispatchers.IO) { currentLocationOrNull() }
            if (loc == null) {
                Toast.makeText(
                    this@ChatActivity,
                    "تعذر تحديد الموقع — فعّل GPS وجرّب تاني",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }
            dispatchOptimisticMessage(
                ChatMessage(
                    id = 0L,
                    rev = 0L,
                    clientMsgId = UUID.randomUUID().toString(),
                    senderDeviceId = deviceId,
                    msgType = "location",
                    text = "موقعي الحالي",
                    locLat = loc.first,
                    locLng = loc.second,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
            )
        }
    }

    /** Last-known fix instantly, otherwise one fresh fix (12 s ceiling). */
    private fun currentLocationOrNull(): Pair<Double, Double>? {
        val lm = getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        try {
            for (p in listOf(
                android.location.LocationManager.GPS_PROVIDER,
                android.location.LocationManager.NETWORK_PROVIDER
            )) {
                try {
                    lm.getLastKnownLocation(p)?.let { return it.latitude to it.longitude }
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
        return try {
            val latch = java.util.concurrent.CountDownLatch(1)
            // Written on the main looper before countDown(); the latch's
            // await() gives us the happens-before edge to read it safely.
            var found: Pair<Double, Double>? = null
            val listener = object : android.location.LocationListener {
                override fun onLocationChanged(l: android.location.Location) {
                    found = l.latitude to l.longitude
                    latch.countDown()
                }
            }
            val provider = when {
                lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ->
                    android.location.LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER) ->
                    android.location.LocationManager.NETWORK_PROVIDER
                else -> return null
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, android.os.Looper.getMainLooper())
                } catch (_: Throwable) {
                    latch.countDown()
                }
            }
            latch.await(12, java.util.concurrent.TimeUnit.SECONDS)
            try {
                lm.removeUpdates(listener)
            } catch (_: Throwable) {
            }
            found
        } catch (_: Throwable) {
            null
        }
    }

    private fun launchSystemPhotoPicker() {
        try {
            // PickMultipleVisualMedia uses Android Photo Picker (including eligible cloud providers)
            // and automatically falls back to ACTION_OPEN_DOCUMENT on older devices; no broad media permission.
            systemPhotoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
            )
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر فتح منتقي الصور — لم نطلب صلاحية تخزين شاملة", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Opens the system file picker. By default it starts on THIS device's
     * Downloads/storage (not Google Drive); Drive is a separate explicit
     * choice in the attach sheet for whoever wants it.
     */
    private fun launchDocumentPicker(fromDevice: Boolean = true) {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                )
                val authority = if (fromDevice) {
                    "com.android.externalstorage.documents"
                } else {
                    "com.google.android.apps.docs.storage"
                }
                val docId = if (fromDevice) "primary:Download" else "root"
                try {
                    putExtra(
                        android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                        android.provider.DocumentsContract.buildDocumentUri(authority, docId)
                    )
                } catch (_: Throwable) {
                }
            }
            documentPicker.launch(intent)
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر فتح منتقي الملفات على الجهاز ده", Toast.LENGTH_LONG).show()
        }
    }

    private fun isOnWifiNow(): Boolean = try {
        val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
    } catch (_: Throwable) {
        false
    }

    private fun handleSelectedFile(uri: Uri) {
        try {
            handleSelectedFileInternal(uri)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                "تعذر قراءة الملف المختار: ${e.localizedMessage ?: "تحقق من صلاحية الملف وحاول مجددًا"}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun handleSelectedFileInternal(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Throwable) {
            // Some providers only grant temporary access; sending immediately still works.
        }
        var fileName = "ملف مرفق"
        var fileSize = 0L
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                    if (nameIdx >= 0) fileName = cursor.getString(nameIdx)?.ifBlank { fileName } ?: fileName
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) fileSize = cursor.getLong(sizeIdx)
                }
            }
        } catch (_: Throwable) {
        }
        val maxBytes = minOf(
            FileStorage.MAX_FILE_BYTES,
            store.getFileMaxMb().toLong() * 1024L * 1024L
        )
        if (fileSize > maxBytes) {
            Toast.makeText(
                this,
                "الملف أكبر من الحد الحالي ${FileStorage.formatSize(maxBytes)} — اختار نسخة أصغر أو كبّر الحد من إعدادات الملفات",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (store.isFileWifiOnly() && !isOnWifiNow()) {
            Toast.makeText(
                this,
                "إعدادات الملفات تقتصر الرفع على Wi-Fi. اتصل بشبكة Wi-Fi أو غيّر الخيار من الإعدادات.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val mime = contentResolver.getType(uri)
            ?: android.webkit.MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
            ?: "application/octet-stream"
        val caption = b.etMessage.text?.toString()?.trim().orEmpty()
        if (caption.isNotEmpty()) {
            b.etMessage.setText("")
            store.setDraft(room.roomHash, "")
        }
        val replySnap = activeReply
        clearReply()
        dispatchOptimisticMessage(
            ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "file",
                text = caption,
                mediaMime = mime,
                fileName = fileName.take(180),
                fileSize = fileSize,
                localFileUri = uri.toString(),
                reply = replySnap,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
        )
        Toast.makeText(this, "جارٍ تشفير الملف ورفعه…", Toast.LENGTH_SHORT).show()
    }

    private fun handleVideoClick(message: ChatMessage) {
        val safeName = message.fileName.ifBlank { "video" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val localFile = File(File(cacheDir, "opened_files"), "${room.roomHash.take(12)}_${message.clientMsgId}_$safeName")
        if (localFile.isFile && localFile.length() > 0L) {
            openPlainFile(localFile, message.mediaMime)
        } else {
            handleFileClick(message)
        }
    }

    private fun handleFileClick(message: ChatMessage) {
        if (message.sendState == SendState.FAILED) {
            if (message.senderDeviceId == deviceId) retryFailedMessage(message)
            else Toast.makeText(this, "الملف ده فشل إرساله عند صاحبه", Toast.LENGTH_SHORT).show()
            return
        }
        if (message.sendState == SendState.SENDING) {
            Toast.makeText(this, "ما زال الملف قيد الرفع… انتظر حتى يكتمل.", Toast.LENGTH_SHORT).show()
            return
        }
        val safeName = message.fileName
            .ifBlank { "wesal-file" }
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .take(120)
        val localFile = File(
            File(cacheDir, "opened_files"),
            "${room.roomHash.take(12)}_${message.clientMsgId}_$safeName"
        )
        if (localFile.isFile && localFile.length() > 0L) {
            openPlainFile(localFile, message.mediaMime)
            return
        }
        if (message.filePath.isBlank()) {
            Toast.makeText(this, "مسار الملف مش موجود في الرسالة دي", Toast.LENGTH_LONG).show()
            return
        }
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(56, 32, 56, 16)
        }
        // v1.68: cancellable download — a 40 MB file over a weak network
        // must never trap the user behind an undismissable dialog.
        val dlJob = kotlinx.coroutines.Job()
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("جارٍ تنزيل الملف…")
            .setMessage("يتم تنزيل «${message.fileName.ifBlank { "الملف" }}» وفك تشفيره على جهازك. اضغط خارج النافذة للإلغاء؛ سيُستأنف التنزيل من الأجزاء المحفوظة.")
            .setView(bar)
            .setNegativeButton("إلغاء") { _, _ -> dlJob.cancel() }
            .create()
        dialog.setOnCancelListener { dlJob.cancel() }
        dialog.show()
        lifecycleScope.launch(dlJob) {
            val ok = withContext(Dispatchers.IO) {
                val encrypted = File(cacheDir, "opened_files/${message.clientMsgId}.enc")
                val downloaded = FileStorage.downloadEncryptedFile(
                    message.filePath, encrypted,
                    phoneHash = store.getMyPhoneHash(),
                    authTokenHash = store.getAuthTokenHash(),
                    onProgress = { pct -> bar.post { bar.progress = pct } },
                    cancelled = { !dlJob.isActive }
                )
                val decrypted = downloaded && dlJob.isActive &&
                    FileStorage.decryptToFile(encrypted, localFile, getOrDeriveKey())
                encrypted.delete()
                decrypted
            }
            dialog.dismiss()
            if (ok && localFile.isFile) openPlainFile(localFile, message.mediaMime)
            else if (dlJob.isCancelled) {
                Toast.makeText(
                    this@ChatActivity,
                    "أُلغي تنزيل الملف؛ الأجزاء المنزّلة محفوظة ويمكن استئناف التنزيل لاحقًا.",
                    Toast.LENGTH_LONG
                ).show()
            } else Toast.makeText(this@ChatActivity, "تعذر تنزيل الملف أو فك تشفيره", Toast.LENGTH_LONG).show()
        }
    }

    private fun openPlainFile(file: File, mime: String) {
        try {
            // Common media and document formats open in Wesal's own viewer;
            // it hands only unsupported specialist formats to Android's app chooser.
            startActivity(
                Intent(this, FileViewerActivity::class.java)
                    .putExtra(FileViewerActivity.EXTRA_PATH, file.absolutePath)
                    .putExtra(FileViewerActivity.EXTRA_MIME, mime)
                    .putExtra(FileViewerActivity.EXTRA_NAME, file.name.substringAfter('_').substringAfter('_').substringAfter('_'))
            )
        } catch (_: Exception) {
            Toast.makeText(this, "تعذر فتح الملف داخل التطبيق", Toast.LENGTH_LONG).show()
        }
    }

    // ---------------- 🎵 Music ----------------

    private fun toggleMusicMessage(msg: ChatMessage) {
        val track = MusicTrack.parse(msg.musicJson) ?: return
        val key = "mus_" + msg.clientMsgId.ifBlank { "id:${msg.id}" }
        if (AudioPlayerEngine.isCurrent(key)) {
            AudioPlayerEngine.toggleUrl(key, track.previewUrl)
            return
        }
        if (track.source == "deezer") {
            // Deezer preview links expire — mint a fresh one, then play.
            lifecycleScope.launch {
                val fresh = MusicApi.refreshPreview(track) ?: track.previewUrl
                AudioPlayerEngine.playUrl(key, fresh)
            }
        } else {
            AudioPlayerEngine.playUrl(key, track.previewUrl)
        }
    }

    private fun sendMusicTrack(track: MusicTrack) {
        clearReply()
        store.addRecentTrack(track)
        dispatchOptimisticMessage(
            ChatMessage(
                id = 0L, rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "music",
                musicJson = track.toJson().toString(),
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
        )
    }

    private fun musicResultRow(track: MusicTrack, dialog: BottomSheetDialog): View {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (8 * d).toInt() }
            setBackgroundResource(R.drawable.bg_card)
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
        }
        val art = android.widget.ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams((52 * d).toInt(), (52 * d).toInt())
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(ContextCompat.getColor(this@ChatActivity, R.color.bg_surface_elevated))
        }
        if (track.artworkUrl.isNotBlank()) {
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    try {
                        java.net.URL(track.artworkUrl).openStream().use {
                            android.graphics.BitmapFactory.decodeStream(it)
                        }
                    } catch (_: Throwable) {
                        null
                    }
                }
                if (bmp != null) art.setImageBitmap(bmp)
            }
        }
        row.addView(art)
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = (10 * d).toInt() }
        }
        texts.addView(TextView(this).apply {
            text = track.title
            textSize = 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.text_primary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        texts.addView(TextView(this).apply {
            text = buildString {
                append(track.artist)
                if (track.album.isNotBlank()) append(" • ").append(track.album)
                append(" • ").append(track.durationText())
            }
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.text_secondary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        row.addView(texts)
        row.addView(TextView(this).apply {
            text = if (store.getFavoriteTracks().any { it.trackId == track.trackId }) "★" else "☆"
            textSize = 19f
            minWidth = dp(48)
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER
            setPadding((8 * d).toInt(), 0, (4 * d).toInt(), 0)
            setOnClickListener {
                val now = !store.getFavoriteTracks().any { it.trackId == track.trackId }
                store.setFavoriteTrack(track, now)
                text = if (now) "★" else "☆"
            }
        })
        row.addView(TextView(this).apply {
            text = "سماع"
            textSize = 14f
            minWidth = dp(48)
            minHeight = dp(48)
            gravity = android.view.Gravity.CENTER
            setPadding((8 * d).toInt(), 0, (4 * d).toInt(), 0)
            setOnClickListener {
                AudioPlayerEngine.toggleUrl("prev_" + track.trackId, track.previewUrl)
            }
        })
        val sendBtn = com.google.android.material.button.MaterialButton(this).apply {
            text = "إرسال"
            minHeight = dp(48)
            textSize = 12.5f
            setOnClickListener {
                dialog.dismiss()
                sendMusicTrack(track)
            }
        }
        row.addView(sendBtn)
        Motion.pressable(row)
        return row
    }

    private fun handleGifImage(uri: Uri) {
        Toast.makeText(this, "جارٍ تجهيز ملف GIF…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val picked = withContext(Dispatchers.IO) { MediaHelper.readUriBytes(this@ChatActivity, uri, MediaHelper.MAX_GIF_BYTES) }
            val mime = picked?.second.orEmpty()
            if (picked == null || !mime.equals("image/gif", ignoreCase = true)) {
                Toast.makeText(this@ChatActivity, "اختر ملف GIF صغيرًا (حتى 350 كيلوبايت)", Toast.LENGTH_LONG).show()
                return@launch
            }
            sendGifPicture(android.util.Base64.encodeToString(picked.first, android.util.Base64.NO_WRAP))
        }
    }

    /** Sends an animated GIF as a normal picture. */
    private fun sendGifPicture(base64: String) {
        clearReply()
        dispatchOptimisticMessage(
            ChatMessage(
                id = 0L, rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "image",
                mediaBase64 = base64,
                mediaMime = "image/gif",
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
        )
    }

    /** Asks for a direct HTTPS GIF link, downloads it and sends it as a picture. */
    /** Asks for a direct HTTPS audio link, downloads the clip and sends it as a voice message. */
    private fun loadGroupMembers() {
        if (!store.isPhoneRegistered()) return
        lifecycleScope.launch {
            val res = SupabaseApi.groupMembers(room.roomHash, store.getMyPhoneHash(), store.getAuthTokenHash())
            if (res is ApiResult.Success) {
                groupMembers = res.data.members
                groupAdminsOnly = res.data.adminsOnly
                myGroupRole = res.data.members.firstOrNull { it.accountId == deviceId }?.role ?: "member"
                applyAdminsOnlyGate()
                if (::adapter.isInitialized) {
                    adapter.groupSenderNames = res.data.members.associate { it.accountId to it.displayName }
                }
                if (room.groupMemberCount != res.data.members.size && res.data.members.isNotEmpty()) {
                    room = room.copy(groupMemberCount = res.data.members.size)
                    store.updateRoom(room.roomHash) { it.copy(groupMemberCount = res.data.members.size) }
                }
                updateHeaderText()
                renderMessages(scrollToEnd = false)
            }
        }
    }

    // --- Sending messages ---

    private fun sendTextMessage(text: String) {
        val replySnap = activeReply
        clearReply()
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = UUID.randomUUID().toString(),
            senderDeviceId = deviceId,
            msgType = "text",
            text = text,
            reply = replySnap,
            createdAtMs = System.currentTimeMillis(),
            sendState = SendState.SENDING
        )
        dispatchOptimisticMessage(msg)
    }

    private fun sendGifBytes(bytes: ByteArray) {
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = UUID.randomUUID().toString(),
            senderDeviceId = deviceId,
            msgType = "image",
            mediaBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
            mediaMime = "image/gif",
            createdAtMs = System.currentTimeMillis(),
            sendState = SendState.SENDING
        )
        dispatchOptimisticMessage(msg)
    }

    private fun handleSelectedImage(uri: Uri, fromCamera: Boolean = false) {
        try {
            showImageEditorSheet(uri, fromCamera)
        } catch (e: Exception) {
            Toast.makeText(this, "تعذر فتح الصورة المختارة: ${e.localizedMessage ?: "جرّب صورة أخرى"}", Toast.LENGTH_LONG).show()
        }
    }

    /** WhatsApp-style image editor: preview, caption, and text burned onto the photo itself. */
    private fun showImageEditorSheet(uri: Uri, fromCamera: Boolean = false) {
        editorOverrideBmp = null
        val replySnap = activeReply
        val sheet = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(18))
        }
        val preview = android.widget.ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(240))
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF14101F.toInt())
        }
        root.addView(preview)
        // v1.60 pre-send editor state (gallery only — camera shots are
        // always sent exactly as captured, per the standing rule).
        var editRotation = 0
        var editFlip = false
        var editCropSquare = false
        var editFilter = 0
        var sourceBmp: android.graphics.Bitmap? = null
        var shownBmp: android.graphics.Bitmap? = null
        fun renderPreview() {
            val ov = editorOverrideBmp
            if (ov != null) {
                preview.setImageBitmap(ov)
                return
            }
            val src = sourceBmp ?: return
            val edited = applyImageEdits(src, editRotation, editFlip, editCropSquare, editFilter)
            if (shownBmp != null && shownBmp !== src && shownBmp !== edited) shownBmp?.recycle()
            shownBmp = edited
            preview.setImageBitmap(edited)
        }
        sheetPreviewRefresh = { renderPreview() }
        lifecycleScope.launch {
            // Never decode a full camera-resolution original just to draw
            // a 240dp preview: 48MP images can otherwise OOM the process
            // before the user even taps Send. The full-resolution source is
            // compressed separately in sendPreparedImage().
            val bmp = withContext(Dispatchers.IO) {
                MediaHelper.decodeUriBitmap(this@ChatActivity, uri, maxPx = 1280)
            }
            if (bmp != null) {
                sourceBmp = bmp
                renderPreview()
            } else if (!isFinishing && !isDestroyed) {
                Toast.makeText(this@ChatActivity, "تعذر عرض معاينة الصورة، جرّب اختيار صورة أخرى", Toast.LENGTH_LONG).show()
            }
        }
        if (fromCamera) {
            root.addView(TextView(this).apply {
                text = "صورة ملتقطة بكاميرا وصال — تُرسل كما التُقطت."
                textSize = 12f
                setPadding(0, dp(8), 0, 0)
            })
        }
        if (!fromCamera) {
            // One tidy entry to the full editor (draw/text) — the result
            // replaces the preview and is what gets sent.
            val btnEditPhoto = com.google.android.material.button.MaterialButton(this).apply {
                text = "تعديل الصورة — رسم ونص"
                minHeight = dp(48)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                setOnClickListener {
                    // Hand the editor a cache FILE, not the picker URI:
                    // content:// read grants get lost between activities
                    // and the editor then fails to open the photo.
                    lifecycleScope.launch {
                        val file = withContext(Dispatchers.IO) {
                            MediaHelper.copyUriToCacheFile(this@ChatActivity, uri, "wesal_edit_src")
                        }
                        if (file == null) {
                            Toast.makeText(this@ChatActivity, "تعذر تجهيز الصورة للتعديل", Toast.LENGTH_SHORT).show()
                        } else {
                            fullPhotoEditorLauncher.launch(
                                android.content.Intent(this@ChatActivity, PhotoEditorActivity::class.java)
                                    .putExtra(PhotoEditorActivity.EXTRA_URI, android.net.Uri.fromFile(file).toString())
                            )
                        }
                    }
                }
            }
            root.addView(btnEditPhoto)

            // The professional crop: the frame is dragged and resized,
            // and the circle is one of the shapes.
            val btnCropPhoto = com.google.android.material.button.MaterialButton(this).apply {
                text = "قص الصورة — تحديد المقاس والشكل"
                minHeight = dp(48)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    lifecycleScope.launch {
                        val file = withContext(Dispatchers.IO) {
                            MediaHelper.copyUriToCacheFile(this@ChatActivity, uri, "wesal_crop_src")
                        }
                        if (file == null) {
                            Toast.makeText(this@ChatActivity, "تعذر تجهيز الصورة للقص", Toast.LENGTH_SHORT).show()
                        } else {
                            cropLauncher.launch(
                                android.content.Intent(this@ChatActivity, CropActivity::class.java)
                                    .putExtra(
                                        CropActivity.EXTRA_URI,
                                        android.net.Uri.fromFile(file).toString()
                                    )
                            )
                        }
                    }
                }
            }
            root.addView(btnCropPhoto)
        }
        val etOverlay = android.widget.EditText(this).apply {
            hint = "أضف نصًا على الصورة (اختياري)"
            setSingleLine(false)
            maxLines = 2
        }
        root.addView(etOverlay)
        val etCaption = android.widget.EditText(this).apply {
            hint = "تعليق على الصورة (اختياري)"
            setText(b.etMessage.text?.toString().orEmpty())
        }
        root.addView(etCaption)
        val btnSend = com.google.android.material.button.MaterialButton(this).apply {
            text = "إرسال"
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setBackgroundResource(R.drawable.bg_btn_3d)
            backgroundTintList = null
            setTextColor(android.graphics.Color.WHITE)
            setOnClickListener {
                // Capture the editor result BEFORE dismissing: the
                // dismiss listener clears editorOverrideBmp, which is
                // exactly why edited photos used to be sent unedited.
                val editedBmp = editorOverrideBmp
                sheet.dismiss()
                val overlayText = etOverlay.text?.toString()?.trim().orEmpty()
                val caption = etCaption.text?.toString()?.trim().orEmpty()
                sendPreparedImage(
                    uri, overlayText, caption, replySnap, fromCamera,
                    editRotation, editFlip, editCropSquare, editFilter,
                    editedBmp
                )
            }
        }
        root.addView(btnSend)
        sheet.setOnDismissListener {
            // Release the sampled preview promptly; the editor override, if
            // any, is owned by the editor result and may be used by the send.
            preview.setImageDrawable(null)
            sourceBmp?.let { if (!it.isRecycled) it.recycle() }
            shownBmp?.let { if (it !== sourceBmp && !it.isRecycled) it.recycle() }
            sourceBmp = null
            shownBmp = null
            editorOverrideBmp = null
            sheetPreviewRefresh = null
        }
        sheet.setContentView(root)
        Motion.pressAll(root)
        sheet.show()
    }

    private fun sendPreparedImage(
        uri: Uri, overlayText: String, caption: String, replySnap: ReplyRef?,
        fromCamera: Boolean = false,
        editRotation: Int = 0, editFlip: Boolean = false,
        editCropSquare: Boolean = false, editFilter: Int = 0,
        editedBmp: android.graphics.Bitmap? = null
    ) {
        Toast.makeText(this, "جاري تجهيز وتشفير الصورة...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val compressed = withContext(Dispatchers.IO) {
                MediaHelper.compressImageUri(this@ChatActivity, uri, applyExifRotation = !fromCamera)
            }
            if (compressed == null) {
                Toast.makeText(this@ChatActivity, "تعذر قراءة الصورة أو حجمها كبير جداً", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val overrideBmp = editedBmp ?: editorOverrideBmp
            editorOverrideBmp = null
            val editedB64 = if (overrideBmp != null) {
                // The edited picture is big (up to 2048 px). It is
                // scaled down and packed into the budget of a message
                // OFF the main thread: compressing it there froze the
                // phone, and the payload never left the device.
                withContext(Dispatchers.IO) {
                    val bytes = ImageCompressor.compressToBudget(overrideBmp)
                    if (bytes == null) {
                        compressed.base64
                    } else {
                        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    }
                }
            } else if (!fromCamera && (editRotation != 0 || editFlip || editCropSquare || editFilter != 0)) {
                withContext(Dispatchers.IO) {
                    try {
                        val raw = android.util.Base64.decode(compressed.base64, android.util.Base64.DEFAULT)
                        val decoded = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size)
                        if (decoded == null) {
                            compressed.base64
                        } else {
                            val edited = applyImageEdits(decoded, editRotation, editFlip, editCropSquare, editFilter)
                            val bytes = ImageCompressor.compressToBudget(edited)
                            if (bytes == null) {
                                compressed.base64
                            } else {
                                android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                            }
                        }
                    } catch (_: Throwable) {
                        compressed.base64
                    }
                }
            } else {
                compressed.base64
            }
            val finalB64 = if (overlayText.isBlank()) {
                editedB64
            } else {
                withContext(Dispatchers.IO) { burnTextOnImage(editedB64, overlayText) } ?: editedB64
            }
            if (caption.isNotEmpty() && caption == b.etMessage.text?.toString()?.trim()) {
                b.etMessage.setText("")
                store.setDraft(room.roomHash, "")
            }
            clearReply()
            val msg = ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "image",
                text = caption,
                mediaBase64 = finalB64,
                mediaMime = "image/jpeg",
                reply = replySnap,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
            dispatchOptimisticMessage(msg)
        }
    }

    /**
     * Pre-send edits chosen in the editor sheet: center square crop,
     * rotation/flip, and a color filter (1 = B&W, 2 = warm, 3 = vivid).
     * Only ever applied to gallery picks, never to in-app camera shots.
     */
    private fun applyImageEdits(
        src: android.graphics.Bitmap, rotation: Int, flip: Boolean,
        cropSquare: Boolean, filter: Int
    ): android.graphics.Bitmap {
        var result = src
        if (cropSquare && result.width != result.height) {
            val side = minOf(result.width, result.height)
            val cropped = android.graphics.Bitmap.createBitmap(
                result, (result.width - side) / 2, (result.height - side) / 2, side, side
            )
            if (cropped !== result && result !== src) result.recycle()
            result = cropped
        }
        if (rotation % 360 != 0 || flip) {
            val matrix = android.graphics.Matrix().apply {
                if (flip) postScale(-1f, 1f)
                if (rotation % 360 != 0) postRotate(rotation.toFloat())
            }
            val turned = android.graphics.Bitmap.createBitmap(
                result, 0, 0, result.width, result.height, matrix, true
            )
            if (turned !== result && result !== src) result.recycle()
            result = turned
        }
        if (filter != 0) {
            val cm = android.graphics.ColorMatrix()
            when (filter) {
                1 -> cm.setSaturation(0f)
                2 -> cm.set(
                    floatArrayOf(
                        1.07f, 0.10f, 0.02f, 0f, 8f,
                        0.05f, 0.95f, 0.03f, 0f, 4f,
                        0.02f, 0.05f, 0.85f, 0f, -6f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                else -> {
                    cm.setSaturation(1.45f)
                    val contrast = android.graphics.ColorMatrix(
                        floatArrayOf(
                            1.08f, 0f, 0f, 0f, -6f,
                            0f, 1.08f, 0f, 0f, -6f,
                            0f, 0f, 1.08f, 0f, -6f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    cm.postConcat(contrast)
                }
            }
            val filtered = android.graphics.Bitmap.createBitmap(
                result.width, result.height, android.graphics.Bitmap.Config.ARGB_8888
            )
            val canvas = android.graphics.Canvas(filtered)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(cm)
            }
            canvas.drawBitmap(result, 0f, 0f, paint)
            if (result !== src) result.recycle()
            result = filtered
        }
        return result
    }

    /** Draws the user's words onto the photo (dark band + bold white text at the bottom). */
    private fun burnTextOnImage(base64: String, text: String): String? = try {
        val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
        val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val bmp = src.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(bmp)
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = (w / 15f).coerceIn(28f, 92f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textAlign = android.graphics.Paint.Align.CENTER
            setShadowLayer(6f, 0f, 2f, android.graphics.Color.BLACK)
        }
        val bandH = paint.textSize * 1.7f
        val band = android.graphics.Paint().apply { color = 0x99000000.toInt() }
        canvas.drawRect(0f, h - bandH, w, h, band)
        canvas.drawText(text.take(60), w / 2f, h - paint.textSize * 0.52f, paint)
        // The text is burned onto the picture, and the result still has
        // to fit the budget of a message.
        val compressedBytes = ImageCompressor.compressToBudget(bmp)
            ?: return null
        android.util.Base64.encodeToString(compressedBytes, android.util.Base64.NO_WRAP)
    } catch (_: Throwable) {
        null
    }

    private fun checkAudioPermAndRecord() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceRecording()
        } else {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoiceRecording() {
        stopVoicePlayback()
        val rec = MediaHelper.VoiceRecorder(this)
        if (!rec.start()) {
            Toast.makeText(this, "تعذر بدء التسجيل الصوتي", Toast.LENGTH_SHORT).show()
            return
        }
        voiceRecorder = rec
        isRecording = true
        recLocked = false
        b.tvRecLock.setImageResource(R.drawable.ic_lock_open)
        b.tvRecLock.contentDescription = "التسجيل الصوتي غير مقفل"
        b.tvRecHint.text = "اسحب لأعلى للقفل"
        b.composerNormal.visibility = View.GONE
        b.composerRecording.apply {
            visibility = View.VISIBLE
            alpha = 1f
            translationX = 0f
            scaleX = 1f
            scaleY = 1f
        }
        b.recWave.start()
        // WhatsApp-style: the lock icon floats up, inviting a swipe-up lock
        b.tvRecLock.apply {
            translationY = 26f * resources.displayMetrics.density
            alpha = 0f
            animate().translationY(0f).alpha(1f).setDuration(320L)
                .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
        }
        b.tvRecTimer.text = "0:00"
        // tell the partner "recording now" so they see the wave animation
        recPresenceJob?.cancel()
        recPresenceJob = lifecycleScope.launch {
            while (isActive && isRecording) {
                runCatching { SupabaseApi.syncRoom(room.roomHash, deviceId, lastRev, isRecording = true) }
                delay(3000L)
            }
        }

        recTimerJob?.cancel()
        recTimerJob = lifecycleScope.launch {
            var pulse = true
            while (isActive && isRecording) {
                val sec = rec.elapsedSeconds()
                b.tvRecTimer.text = TimeFormatter.formatDuration(sec)
                b.viewRecDot.alpha = if (pulse) 1f else 0.25f
                pulse = !pulse
                if (sec >= AppConfig.MAX_VOICE_SECONDS) {
                    finishAndSendVoiceRecording()
                    break
                }
                delay(500L)
            }
        }
    }

    private fun stopRecordingPresence() {
        recPresenceJob?.cancel()
        recPresenceJob = null
        lifecycleScope.launch {
            runCatching { SupabaseApi.syncRoom(room.roomHash, deviceId, lastRev, isRecording = false) }
        }
    }

    // ---- WhatsApp-style record gestures: swipe up = lock, swipe sideways = trash ----

    private var recLocked: Boolean = false
    private var recDownX: Float = 0f
    private var recDownY: Float = 0f

    private fun setupRecordingGestures() {
        val density = resources.displayMetrics.density
        b.composerRecording.setTag(R.id.tag_motion_protected, true)
        b.composerRecording.setOnTouchListener { _, e ->
            if (!isRecording) return@setOnTouchListener false
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    recDownX = e.rawX
                    recDownY = e.rawY
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - recDownX) / density
                    val dy = (e.rawY - recDownY) / density
                    if (!recLocked && dy < -55f) lockRecording()
                    if (dx < -105f || dx > 105f) trashCancelRecording()
                    true
                }
                else -> true
            }
        }
    }

    private fun lockRecording() {
        recLocked = true
        try {
            b.tvRecLock.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Throwable) {
        }
        b.tvRecLock.setImageResource(R.drawable.ic_lock)
        b.tvRecLock.contentDescription = "التسجيل الصوتي مقفل"
        b.tvRecHint.text = "تم القفل — أزل إصبعك، وسيستمر التسجيل"
        Motion.pop(b.tvRecLock)
        Toast.makeText(this, "تم قفل التسجيل — يمكنك المتابعة", Toast.LENGTH_SHORT).show()
    }

    /** Cancel with the trash animation: the bar shrinks away like WhatsApp. */
    private fun trashCancelRecording() {
        if (!isRecording) return
        try {
            b.btnCancelRec.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Throwable) {
        }
        Motion.shake(b.btnCancelRec)
        b.composerRecording.animate()
            .translationX(-140f * resources.displayMetrics.density)
            .alpha(0f).scaleX(0.85f).scaleY(0.85f)
            .setDuration(170L)
            .withEndAction { cancelVoiceRecording() }
            .start()
    }

    private fun cancelVoiceRecording() {
        recLocked = false
        b.recWave.stop()
        recTimerJob?.cancel()
        stopRecordingPresence()
        voiceRecorder?.cancel()
        voiceRecorder = null
        isRecording = false
        b.composerRecording.visibility = View.GONE
        b.composerNormal.visibility = View.VISIBLE
    }

    private fun finishAndSendVoiceRecording() {
        b.recWave.stop()
        recTimerJob?.cancel()
        stopRecordingPresence()
        val rec = voiceRecorder ?: return
        isRecording = false
        voiceRecorder = null
        b.composerRecording.visibility = View.GONE
        b.composerNormal.visibility = View.VISIBLE

        val replySnap = activeReply
        clearReply()
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) { rec.stopAndRead() }
            if (data == null) {
                Toast.makeText(this@ChatActivity, "التسجيل قصير جداً أو تعذر حفظه", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val (bytes, durationSec) = data
            val b64 = withContext(Dispatchers.Default) { CryptoManager.encodeBase64(bytes) }
            val msg = ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "voice",
                mediaBase64 = b64,
                mediaMime = "audio/mp4",
                durationSec = durationSec,
                reply = replySnap,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
            dispatchOptimisticMessage(msg)
        }
    }

    /**
     * Sends a status that was shared with this person.
     *
     * The status becomes the message it really is: the song goes as a
     * song, the picture as a picture, the video as a video and the
     * voice clip as a voice note. The caption travels with it.
     */
    private fun sendSharedStatus(path: String) {
        val file = java.io.File(path)
        if (!file.exists()) return
        val content = StatusShare.readPayload(file) ?: return
        lifecycleScope.launch {
            // The song of the status rides with it — the same way it
            // played in the status itself.
            val track = content.music
            if (track != null) {
                store.addRecentTrack(track)
                dispatchOptimisticMessage(
                    ChatMessage(
                        id = 0L, rev = 0L,
                        clientMsgId = UUID.randomUUID().toString(),
                        senderDeviceId = deviceId,
                        msgType = "music",
                        musicJson = track.toJson().toString(),
                        createdAtMs = System.currentTimeMillis(),
                        sendState = SendState.SENDING
                    )
                )
            }
            for (part in StatusShare.partsOf(content)) {
                // The song was already sent above; the rest is the
                // media of the status and its caption.
                if (part.kind == StatusShare.Kind.MUSIC) {
                    continue
                }
                val mediaMissing = content.mediaBase64.isBlank()
                if (part.kind == StatusShare.Kind.TEXT) {
                    if (part.caption.isNotBlank()) sendTextMessage(part.caption)
                    continue
                }
                if (mediaMissing) {
                    if (part.caption.isNotBlank()) sendTextMessage(part.caption)
                    continue
                }
                if (part.kind == StatusShare.Kind.PHOTO) {
                    dispatchOptimisticMessage(
                        ChatMessage(
                            id = 0L, rev = 0L,
                            clientMsgId = UUID.randomUUID().toString(),
                            senderDeviceId = deviceId,
                            msgType = "image",
                            text = part.caption,
                            mediaBase64 = content.mediaBase64,
                            mediaMime = content.mediaMime.ifBlank { "image/jpeg" },
                            createdAtMs = System.currentTimeMillis(),
                            sendState = SendState.SENDING
                        )
                    )
                } else if (part.kind == StatusShare.Kind.VOICE) {
                    dispatchOptimisticMessage(
                        ChatMessage(
                            id = 0L, rev = 0L,
                            clientMsgId = UUID.randomUUID().toString(),
                            senderDeviceId = deviceId,
                            msgType = "voice",
                            mediaBase64 = content.mediaBase64,
                            mediaMime = content.mediaMime.ifBlank { "audio/mp4" },
                            durationSec = content.durationSec,
                            createdAtMs = System.currentTimeMillis(),
                            sendState = SendState.SENDING
                        )
                    )
                } else if (part.kind == StatusShare.Kind.VIDEO) {
                    val bytes = withContext(Dispatchers.Default) {
                        CryptoManager.decodeBase64(content.mediaBase64)
                    }
                    val tmp = withContext(Dispatchers.IO) {
                        try {
                            val f = File.createTempFile("wesal_shared_video", ".mp4", cacheDir)
                            f.writeBytes(bytes)
                            f
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    if (tmp == null) {
                        if (part.caption.isNotBlank()) sendTextMessage(part.caption)
                    } else {
                        // The video goes up as a file with its first frame —
                        // exactly like a video picked from the phone.
                        sendVideo(
                            android.net.Uri.fromFile(tmp),
                            showToast = false,
                            caption = part.caption
                        )
                    }
                }
            }
        }
    }

    private fun dispatchOptimisticMessage(rawMsg: ChatMessage) {
        val msg = if (rawMsg.disappearSec <= 0 && room.disappearingHours > 0) {
            rawMsg.copy(disappearSec = room.disappearingHours * 3600)
        } else rawMsg
        lastActivityMs = System.currentTimeMillis()
        if (msg.systemEvent.isBlank()) SoundHelper.playSend(this)
        messages.add(msg)
        renderMessages(scrollToEnd = true)
        persistCache()
        uploadMessage(msg)
        // My own human messages also wake the third-party companion; its own
        // marked AI messages never do (loop prevention).
        if (!msg.isAi) queueAiCompanionReply(listOf(msg))
    }

    private fun retryFailedMessage(msg: ChatMessage) {
        val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
        if (idx < 0) return
        val updated = messages[idx].copy(sendState = SendState.SENDING)
        messages[idx] = updated
        renderMessages(scrollToEnd = false)
        uploadMessage(updated)
    }

    /** Encrypts + uploads a generic file first; only its storage reference goes in the message payload. */
    private fun prepareFileForUpload(
        message: ChatMessage,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ): ChatMessage? {
        if (message.localFileUri.isBlank()) return null
        val path = message.filePath.ifBlank {
            FileStorage.storagePath(room.roomHash, message.clientMsgId)
        }
        val uploadDir = File(cacheDir, "file_uploads").apply { mkdirs() }
        val encryptedFile = File(uploadDir, "${message.clientMsgId}.enc")
        return try {
            val plainSize = contentResolver.openInputStream(Uri.parse(message.localFileUri))?.use { input ->
                encryptedFile.outputStream().use { output ->
                    CryptoManager.encryptStream(input, output, getOrDeriveKey(), FileStorage.MAX_FILE_BYTES)
                }
            } ?: return null
            if (plainSize <= 0L) return null
            val uploaded = FileStorage.uploadEncryptedFile(
                path, encryptedFile,
                phoneHash = store.getMyPhoneHash(),
                authTokenHash = store.getAuthTokenHash(),
                onProgress = onProgress,
                isCancelled = isCancelled
            )
            if (!uploaded) null else message.copy(filePath = path, fileSize = plainSize)
        } catch (_: Throwable) {
            null
        } finally {
            encryptedFile.delete()
        }
    }

    /** The running uploads, so the X on a picture can stop it. */
    private val uploadJobs = HashMap<String, Job>()

    /**
     * The bar on a picture follows the real upload: it moves while the
     * request is on the wire and stops at 95% until the server says
     * yes. A slow network shows a slow bar.
     */
    private fun setSendProgress(clientMsgId: String, progress: Int) {
        // The number comes from the network thread: the list of the
        // messages belongs to the main thread.
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread { setSendProgress(clientMsgId, progress) }
            return
        }
        val idx = messages.indexOfFirst { it.clientMsgId == clientMsgId }
        if (idx < 0) return
        messages[idx] = messages[idx].copy(sendProgress = progress)
        // Rebind only this bubble so its existing status line can show real
        // transfer progress; rebuilding the full conversation per batch flickers.
        val adapterPosition = adapter.currentList.indexOfFirst { row ->
            row is ChatRow.Msg && row.message.clientMsgId == clientMsgId
        }
        if (adapterPosition >= 0) adapter.notifyItemChanged(adapterPosition)
    }

    /** Stops a message that is still on its way (from the message menu). */
    private fun cancelSend(clientMsgId: String) {
        uploadJobs.remove(clientMsgId)?.cancel()
        val idx = messages.indexOfFirst { it.clientMsgId == clientMsgId }
        if (idx >= 0) {
            messages.removeAt(idx)
            renderMessages(scrollToEnd = false)
            persistCache()
        }
        Toast.makeText(this, "تم إلغاء الإرسال", Toast.LENGTH_SHORT).show()
    }

    private fun uploadMessage(msg: ChatMessage) {
        val job = lifecycleScope.launch {
            coroutineContext[Job]?.let { uploadJobs[msg.clientMsgId] = it }
            if (msg.msgType == "image" || msg.msgType == "file") {
                // The bar starts at the real bytes that went out, not at
                // a clock: the chunks and the request body report it.
                setSendProgress(msg.clientMsgId, 4)
            }
            var prepared = msg
            if (msg.msgType == "file" && msg.filePath.isBlank()) {
                // The whole file upload is under a watch dog too: a
                // file is up to 50 MB and goes up in chunks, so it has
                // its own clock. Without it a broken network would
                // leave the bubble pending for ever.
                val uploaded = withTimeoutOrNull(FileStorage.UPLOAD_TIMEOUT_MS) {
                    withContext(Dispatchers.IO) {
                        prepareFileForUpload(
                            msg,
                            // The bar follows the real chunks on their way up.
                            onProgress = { part -> setSendProgress(msg.clientMsgId, (part * 88f).toInt().coerceIn(1, 88)) },
                            // The X stops the upload itself, not only the wait.
                            isCancelled = { !(coroutineContext[Job]?.isActive ?: true) }
                        )
                    }
                }
                if (uploaded == null) {
                    val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                    if (idx >= 0) messages[idx] = messages[idx].copy(sendState = SendState.FAILED)
                    renderMessages(scrollToEnd = false)
                    persistCache()
                    Toast.makeText(
                        this@ChatActivity,
                        "فشل رفع الملف — اتأكد من الإنترنت وإن حجمه أقل من ${FileStorage.formatSize(FileStorage.MAX_FILE_BYTES)}",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                prepared = uploaded
                val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                if (idx >= 0) messages[idx] = uploaded.copy(sendState = SendState.SENDING)
                persistCache()
            }
            val encrypted = withContext(Dispatchers.Default) {
                val key = getOrDeriveKey()
                CryptoManager.encryptString(prepared.toPayloadJson(), key)
            }
            // The server refuses a payload that is too big. The user
            // must see WHY — otherwise the bubble just sits there and
            // it looks like the upload hangs.
            if (!PayloadBudget.fits(encrypted)) {
                uploadJobs.remove(msg.clientMsgId)
                val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                if (idx >= 0) messages[idx] = messages[idx].copy(sendState = SendState.FAILED)
                renderMessages(scrollToEnd = false)
                persistCache()
                Toast.makeText(this@ChatActivity, PayloadBudget.TOO_BIG_MESSAGE, Toast.LENGTH_LONG).show()
                return@launch
            }
            // Only the messages that show a bar care about the bytes.
            val showsProgress = prepared.msgType == "image" || MediaRules.isVideo(prepared)
            // A send can NEVER hang: the watch dog ends it and the
            // bubble says what happened.
            val sendResult = withTimeoutOrNull(120_000L) {
                SupabaseApi.sendMessage(
                roomHash = room.roomHash,
                deviceId = deviceId,
                clientMsgId = prepared.clientMsgId,
                msgType = prepared.msgType,
                payloadEnc = encrypted,
                // The bytes that really went out, not the clock.
                onProgress = if (showsProgress) {
                    { part ->
                        setSendProgress(
                            prepared.clientMsgId,
                            (10 + part * 86f).toInt().coerceIn(10, 96)
                        )
                    }
                } else null,
                // An AI reply is a real message, but it is not the human:
                // it must not claim that the human is online and must not
                // mark the chat as read on their behalf.
                presence = AiCompanionEngine.carriesHumanPresence(prepared),
                phoneHash = store.getMyPhoneHash(),
                authTokenHash = store.getAuthTokenHash()
                )
            }
            val res = sendResult
                ?: ApiResult.Error("timeout", PayloadBudget.TIMEOUT_MESSAGE)
            when (res) {
                is ApiResult.Success<*> -> {
                    val saved = res.data as? RemoteRawMessage ?: return@launch
                    uploadJobs.remove(msg.clientMsgId)
                    val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                    if (idx >= 0) {
                        messages[idx] = messages[idx].copy(
                            id = saved.id,
                            rev = saved.rev,
                            createdAtMs = saved.createdAtMs,
                            sendState = SendState.SENT,
                            sendProgress = 100,
                            deliveredAtSend = partnerStatus?.isOnline == true
                        )
                    }
                    if (!prepared.isAi && isAiCompanionActive()) {
                        // The foreground already queued this human message;
                        // don't let the background companion answer it twice.
                        store.setAiCompanionLastHandledId(room.roomHash, saved.id)
                    }
                    // Advance rev only if contiguous; otherwise let next sync pull intermediate partner msgs
                    sortAndDedupeMessages()
                    updateRoomSummaryFromMessages()
                    persistCache()
                    renderMessages(scrollToEnd = isNearBottom)
                }
                is ApiResult.Error -> {
                    uploadJobs.remove(msg.clientMsgId)
                    val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                    if (idx >= 0) {
                        messages[idx] = messages[idx].copy(sendState = SendState.FAILED)
                    }
                    // The server now says WHICH side did the blocking.
                    // The chat has to remember it, so the bar and the
                    // composer tell the truth instead of waiting for the
                    // next list of conversations.
                    if (res.code == "blocked_by_them") {
                        room = room.copy(blockedMe = true)
                    } else if (res.code == "blocked_by_me") {
                        room = room.copy(iBlocked = true)
                    }
                    renderMessages(scrollToEnd = false)
                    persistCache()
                    applyDeliveryBar()
                    updateComposerState()
                    Toast.makeText(
                        this@ChatActivity,
                        when {
                            res.code == "muted" ->
                                "تم كتمك في المجموعة مؤقتًا بواسطة المشرف"
                            PayloadBudget.blockDirectionOf(res.code) == PayloadBudget.BlockDirection.BY_THEM ->
                                PayloadBudget.BLOCKED_BY_THEM_MESSAGE
                            PayloadBudget.blockDirectionOf(res.code) == PayloadBudget.BlockDirection.BY_ME ->
                                PayloadBudget.BLOCKED_BY_ME_MESSAGE
                            else -> res.message
                        },
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    // --- The safety net of the open chat ---

    /**
     * The chat is normally updated by the event: the server says
     * "something moved in this room" and the message shows up in a
     * fraction of a second (the partner's typing indicator has its own
     * event, so it does not need a poll either).
     *
     * This loop is only the net underneath. It used to ask the server
     * every 1.8 seconds while the chat was open — that is 33 requests a
     * minute for one open window — and it now asks every twenty seconds
     * when the event path is proven alive, every four when it is not, and
     * every minute when nobody touched the screen for a while.
     */
    private fun startSyncLoop() {
        syncJob?.cancel()
        syncJob = lifecycleScope.launch {
            while (isActive) {
                performSyncOnce()
                val idleMs = System.currentTimeMillis() - lastActivityMs
                val delayMs = when {
                    // No network for a while: back off exponentially
                    // (4s -> 8s -> 16s -> 30s cap) instead of hammering
                    // the server at a fixed short interval.
                    consecutiveFailures >= 3 -> {
                        val step = (consecutiveFailures - 3).coerceAtMost(3)
                        (AppConfig.FAILURE_BACKOFF_BASE_MS * (1L shl step))
                            .coerceAtMost(AppConfig.FAILURE_BACKOFF_MAX_MS)
                    }
                    else -> DeliveryPolicy.chatIntervalMs(
                        fastPathAlive = DeliveryHealth.isFastPathAlive(),
                        partnerTyping = partnerIsTyping(),
                        idleMs = idleMs,
                        speed = store.getSyncSpeed()
                    )
                }
                delay(delayMs)
            }
        }
    }

    /** Serialises the sync: the poll loop and an instant ping must never overlap. */
    private val syncMutex = Mutex()

    private suspend fun performSyncOnce() = syncMutex.withLock { performSyncOnceLocked() }

    private suspend fun performSyncOnceLocked() {
        // Counted so the settings sheet can show how much polling is
        // actually happening on this device (honest numbers, not claims).
        DeliveryHealth.recordSync()
        flushDueScheduled()
        val highestServerId = messages.maxOfOrNull { it.id }?.takeIf { it > 0L }

        // The typing state is NOT sent through the poll any more: it goes
        // out as its own event the moment it changes (see TypingSignal).
        // The poll still READS the partner's typing state, so the
        // indicator still works when the push is lost.

        val nameEnc = if (nameSyncPending) {
            withContext(Dispatchers.Default) {
                val myName = store.getDisplayName().ifBlank { "مستخدم" }
                CryptoManager.encryptString(myName, getOrDeriveKey())
            }
        } else null

        val res = SupabaseApi.syncRoom(
            roomHash = room.roomHash,
            deviceId = deviceId,
            afterRev = lastRev,
            markReadId = highestServerId,
            isTyping = null,
            displayNameEnc = nameEnc,
            passive = false
        )

        when (res) {
            is ApiResult.Success -> {
                consecutiveFailures = 0
                lastSyncErrorCode = ""
                nameSyncPending = false
                val sr = res.data
                lastServerNowMs = sr.serverNowMs
                memberCount = sr.memberCount
                partnerStatus = sr.partner
                // The poll and the instant event are merged by their
                // server clocks: when the poll is at least as new as the
                // last event, the server's own state takes over again.
                if (instantTypingServerMs <= 0L || sr.serverNowMs >= instantTypingServerMs) {
                    typingEventIsNewest = false
                }

                // Update decrypted partner name if present
                if (sr.partner != null && sr.partner.displayNameEnc.isNotEmpty()) {
                    val decryptedName = withContext(Dispatchers.Default) {
                        CryptoManager.decryptString(sr.partner.displayNameEnc, getOrDeriveKey())
                    }
                    if (!decryptedName.isNullOrBlank() && decryptedName != room.partnerName) {
                        room = room.copy(partnerName = decryptedName)
                        store.updateRoom(room.roomHash) { it.copy(partnerName = decryptedName) }
                    }
                }

                // The block state lives in the room list (the listing is
                // what knows it). The open chat has to pick it up, or a
                // block that happened while the chat was open stays
                // invisible until the chat is closed and opened again.
                val freshRoom = store.getRoom(room.roomHash)
                if (freshRoom != null &&
                    (freshRoom.blockedMe != room.blockedMe || freshRoom.iBlocked != room.iBlocked)
                ) {
                    room = room.copy(
                        blockedMe = freshRoom.blockedMe,
                        iBlocked = freshRoom.iBlocked
                    )
                    updateHeaderText()
                    updateComposerState()
                }

                var changed = false
                var incomingNewCount = 0
                val companionCandidates = ArrayList<ChatMessage>()

                // Handle remote clear chat
                if (sr.clearedBeforeId > 0L) {
                    val removed = messages.removeAll { it.id in 1..sr.clearedBeforeId }
                    if (removed) changed = true
                }

                // Decrypt delta messages off UI thread
                if (sr.messages.isNotEmpty()) {
                    val decryptedList = withContext(Dispatchers.Default) {
                        sr.messages.map {
                            SupabaseApi.decryptRawMessage(it, room.normalizedSecret, room.roomHash)
                        }
                    }
                    for (dm in decryptedList) {
                        // Call signals ride this channel but are not chat
                        // messages: route them, never store/render them.
                        if (dm.callJson.isNotBlank()) {
                            if (dm.senderDeviceId != deviceId) routeCallSignal(dm)
                            continue
                        }
                        val existingIdx = messages.indexOfFirst {
                            (it.id > 0L && it.id == dm.id) ||
                                (dm.clientMsgId.isNotEmpty() && it.clientMsgId == dm.clientMsgId && it.senderDeviceId == dm.senderDeviceId)
                        }
                        if (existingIdx >= 0) {
                            val prev = messages[existingIdx]
                            if (prev != dm) {
                                // Keep the local delivery snapshot when a
                                // server delta refreshes this same message.
                                messages[existingIdx] = dm.copy(deliveredAtSend = prev.deliveredAtSend)
                                changed = true
                            }
                        } else {
                            messages.add(dm)
                            changed = true
                            if (!dm.isDeleted) {
                                companionCandidates.add(dm)
                            }
                            if (dm.senderDeviceId != deviceId && !dm.isDeleted) {
                                incomingNewCount++
                            }
                        }
                    }
                    lastActivityMs = System.currentTimeMillis()
                }

                if (sr.maxRev > lastRev) {
                    lastRev = sr.maxRev
                    store.setLastRev(room.roomHash, lastRev)
                }

                if (changed) {
                    lastRenderedPartnerReadId = partnerStatus?.lastReadMsgId ?: 0L
                    lastRenderedPartnerTyping = partnerIsTyping()
                    sortAndDedupeMessages()
                    updateRoomSummaryFromMessages()
                    persistCache()
                    val shouldAutoScroll = isNearBottom
                    renderMessages(scrollToEnd = shouldAutoScroll)
                    updateReplySuggestions()
                    if (!shouldAutoScroll && incomingNewCount > 0) {
                        newMessagesBelowCount += incomingNewCount
                        b.btnScrollBottom.visibility = View.VISIBLE
                        b.tvNewBelowBadge.visibility = View.VISIBLE
                        b.tvNewBelowBadge.text = newMessagesBelowCount.toString()
                    }
                    // Immediately push updated read receipt when partner sent new messages
                    val latestId = messages.maxOfOrNull { it.id } ?: 0L
                    if (incomingNewCount > 0) {
                        // Paper swish for arrivals in the open chat.
                        SoundHelper.playReceive(this@ChatActivity)
                    }
                    if (incomingNewCount > 0 && latestId > 0L) {
                        markUnreadZeroLocally(latestId)
                        lifecycleScope.launch(Dispatchers.IO) {
                            SupabaseApi.syncRoom(
                                roomHash = room.roomHash,
                                deviceId = deviceId,
                                afterRev = lastRev,
                                markReadId = latestId
                            )
                        }
                    }
                    if (companionCandidates.isNotEmpty()) {
                        queueAiCompanionReply(companionCandidates)
                    }
                } else {
                    // No new messages: only re-render when something the
                    // user can actually see changed (read receipt, partner
                    // typing, an expiring message). Rebuilding hundreds of
                    // rows every poll was the main source of UI heaviness.
                    val readId = partnerStatus?.lastReadMsgId ?: 0L
                    val typingNow = partnerIsTyping()
                    val hasExpiring = messages.any { it.disappearSec > 0 && it.id > 0L }
                    if (readId != lastRenderedPartnerReadId || typingNow != lastRenderedPartnerTyping || hasExpiring) {
                        lastRenderedPartnerReadId = readId
                        lastRenderedPartnerTyping = typingNow
                        renderMessages(scrollToEnd = false)
                    }
                }
                updateHeaderText()
            }
            is ApiResult.Error -> {
                if (res.code == "not_member") {
                    syncJob?.cancel()
                    Toast.makeText(this, "لم تعد عضواً في هذه المحادثة", Toast.LENGTH_LONG).show()
                    store.deleteRoom(room.roomHash)
                    finish()
                    return
                }
                consecutiveFailures++
                lastSyncErrorCode = res.code
                updateHeaderText()
            }
        }
    }

    private fun sortAndDedupeMessages() {
        val sorted = messages.sortedWith(
            compareBy<ChatMessage> { if (it.id > 0L) 0 else 1 }
                .thenBy { if (it.id > 0L) it.id else it.createdAtMs }
                .thenBy { it.createdAtMs }
        )
        messages.clear()
        val seenIds = HashSet<Long>()
        val seenClient = HashSet<String>()
        for (m in sorted) {
            if (m.id > 0L && !seenIds.add(m.id)) continue
            val ck = "${m.senderDeviceId}:${m.clientMsgId}"
            if (m.clientMsgId.isNotEmpty() && !seenClient.add(ck)) continue
            messages.add(m)
        }
    }

    /** Share readable text or decrypted media through Android's system share sheet. */
    private fun shareMessageOutsideApp(message: ChatMessage) {
        if (message.isDeleted || message.decryptFailed || message.systemEvent.isNotBlank()) return
        val text = when {
            message.msgType == "location" && (message.locLat != 0.0 || message.locLng != 0.0) ->
                "https://maps.google.com/?q=${message.locLat},${message.locLng}" +
                    message.text.takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty()
            message.msgType == "text" -> message.text
            message.text.isNotBlank() -> "${message.summaryPreview()}\n${message.text}"
            else -> message.summaryPreview()
        }.trim()
        lifecycleScope.launch {
            val sharedFile = withContext(Dispatchers.IO) { prepareMessageForExternalShare(message) }
            try {
                val intent = if (sharedFile != null) {
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        this@ChatActivity, "$packageName.fileprovider", sharedFile.first
                    )
                    Intent(Intent.ACTION_SEND).apply {
                        type = sharedFile.second
                        putExtra(Intent.EXTRA_STREAM, uri)
                        if (text.isNotBlank()) putExtra(Intent.EXTRA_TEXT, text)
                        clipData = ClipData.newUri(contentResolver, "رسالة وصال", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                } else {
                    if (text.isBlank()) {
                        Toast.makeText(this@ChatActivity, "الملف غير متاح للمشاركة دون اتصال", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                }
                startActivity(Intent.createChooser(intent, "مشاركة الرسالة"))
            } catch (_: Throwable) {
                Toast.makeText(this@ChatActivity, "تعذرت مشاركة الرسالة", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Writes only a temporary, locally decrypted copy for the share provider. */
    private fun prepareMessageForExternalShare(message: ChatMessage): Pair<java.io.File, String>? {
        val shareDir = java.io.File(cacheDir, "message_share").apply {
            mkdirs()
            listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24L * 60 * 60 * 1000 }
                ?.forEach { it.delete() }
        }
        val mime = message.mediaMime.takeIf { it.contains('/') } ?: when (message.msgType) {
            "image" -> "image/jpeg"
            "voice" -> "audio/mp4"
            else -> "application/octet-stream"
        }
        val extension = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            ?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) } ?: "bin"
        if (message.msgType == "image" || message.msgType == "voice") {
            val bytes = store.cachedMediaBytes(room.roomHash, message.mediaFile)
                ?: message.mediaBase64.takeIf { it.isNotBlank() }?.let(CryptoManager::decodeBase64)
                ?: return null
            if (bytes.isEmpty()) return null
            val out = java.io.File.createTempFile("wesal_share_", ".$extension", shareDir)
            out.writeBytes(bytes)
            return out to mime
        }
        if (message.msgType == "file" && message.localFileUri.isNotBlank()) {
            runCatching {
                val out = java.io.File.createTempFile("wesal_share_", ".$extension", shareDir)
                contentResolver.openInputStream(Uri.parse(message.localFileUri))?.use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                }
                if (out.length() > 0L) return out to mime else out.delete()
            }
        }
        if (message.msgType == "file" && message.filePath.isNotBlank()) {
            val encrypted = java.io.File.createTempFile("wesal_share_enc_", ".bin", shareDir)
            val plain = java.io.File.createTempFile("wesal_share_", ".$extension", shareDir)
            val ready = try {
                FileStorage.downloadEncryptedFile(
                    message.filePath, encrypted, store.getMyPhoneHash(), store.getAuthTokenHash()
                ) && FileStorage.decryptToFile(encrypted, plain, getOrDeriveKey())
            } catch (_: Throwable) {
                false
            } finally {
                encrypted.delete()
            }
            if (ready && plain.length() > 0L) return plain to mime
            plain.delete()
        }
        return null
    }

    /** Swipe right to reply, left to share the message text via Android. */
    private fun attachSwipeToReply() {
        val density = resources.displayMetrics.density
        val triggerPx = 62 * density
        var armedReply: ChatMessage? = null
        var armedShare: ChatMessage? = null
        var settlingView: View? = null

        fun settleBack(view: View, message: ChatMessage?) {
            settlingView = view
            view.animate().cancel()
            view.animate()
                .translationX(0f)
                .setDuration(280L)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction {
                    view.translationX = 0f
                    if (settlingView == view) settlingView = null
                }
                .start()
            if (message != null) startReply(message)
        }

        // One side only (towards the leading edge), short travel — reply must feel instant.
        val callback = object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            0,
            androidx.recyclerview.widget.ItemTouchHelper.RIGHT or androidx.recyclerview.widget.ItemTouchHelper.LEFT
        ) {
            override fun onMove(
                recyclerView: androidx.recyclerview.widget.RecyclerView,
                viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder,
                target: androidx.recyclerview.widget.RecyclerView.ViewHolder
            ): Boolean = false

            // Never classify this as a dismiss-swipe. Returning an unreachable
            // threshold lets ItemTouchHelper run its own recover animation:
            // when the finger lifts, the row glides back to exactly where it
            // started instead of being teleported there.
            override fun getSwipeThreshold(viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder): Float = 2f

            override fun getSwipeVelocityThreshold(defaultValue: Float): Float = Float.MAX_VALUE

            override fun getSwipeEscapeVelocity(defaultValue: Float): Float = Float.MAX_VALUE

            override fun clearView(
                recyclerView: androidx.recyclerview.widget.RecyclerView,
                viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder
            ) {
                // A fallback settle animation owns this view right now; the
                // default clear would zero its position and kill the motion.
                if (viewHolder.itemView == settlingView) return

                val reply = armedReply
                val share = armedShare
                armedReply = null
                armedShare = null
                viewHolder.itemView.alpha = 1f
                // ItemTouchHelper calls this after its recover animation has
                // already brought the row home, so this final reset is invisible.
                super.clearView(recyclerView, viewHolder)
                if (reply != null) recyclerView.post { startReply(reply) }
                else if (share != null) recyclerView.post { shareMessageOutsideApp(share) }
            }

            override fun onSwiped(viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder, direction: Int) {
                // Defensive fallback only: the thresholds above should make
                // dismissal unreachable. If a device still reports a swipe,
                // animate home instead of snapping.
                val message = adapter.messageAt(viewHolder.bindingAdapterPosition) ?: armedReply ?: armedShare
                val shouldReply = direction == androidx.recyclerview.widget.ItemTouchHelper.RIGHT
                armedReply = null
                armedShare = null
                if (shouldReply) settleBack(viewHolder.itemView, message)
                else {
                    viewHolder.itemView.animate().translationX(0f).setDuration(220L).start()
                    if (message != null) shareMessageOutsideApp(message)
                }
            }

            override fun onChildDraw(
                c: android.graphics.Canvas,
                recyclerView: androidx.recyclerview.widget.RecyclerView,
                viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                // The first 76dp follows the finger 1:1. Beyond that the row
                // resists gently, so releasing it starts moving home at once
                // rather than waiting for the hidden overshoot to unwind.
                val capPx = 76 * density
                val distance = kotlin.math.abs(dX)
                val magnitude = if (distance <= capPx) distance else capPx + (distance - capPx) * 0.18f
                val visualX = kotlin.math.sign(dX) * magnitude
                val message = adapter.messageAt(viewHolder.bindingAdapterPosition)

                if (isCurrentlyActive && message != null) {
                    when {
                        dX > 0f && magnitude >= triggerPx && armedReply != message -> {
                            armedReply = message
                            armedShare = null
                            viewHolder.itemView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        }
                        dX < 0f && magnitude >= triggerPx && armedShare != message -> {
                            armedShare = message
                            armedReply = null
                            viewHolder.itemView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        }
                        magnitude < triggerPx * 0.65f -> {
                            armedReply = null
                            armedShare = null
                        }
                    }
                }

                if (message != null && visualX != 0f) {
                    val itemView = viewHolder.itemView
                    val sharing = visualX < 0f
                    val icon = ContextCompat.getDrawable(
                        this@ChatActivity,
                        if (sharing) R.drawable.ic_share else R.drawable.ic_reply
                    )
                    if (icon != null) {
                        val progress = (magnitude / triggerPx).coerceIn(0f, 1f)
                        val size = ((22 + 5 * progress) * density).toInt()
                        val cy = (itemView.top + itemView.bottom) / 2
                        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = ContextCompat.getColor(this@ChatActivity, R.color.brand_primary_soft)
                            style = android.graphics.Paint.Style.FILL
                            alpha = (90 + progress * 165).toInt()
                        }
                        val cx = if (sharing) itemView.right - 34 * density else itemView.left + 34 * density
                        c.drawCircle(cx, cy.toFloat(), (17 + 4 * progress) * density, paint)
                        icon.setBounds(
                            (cx - size / 2).toInt(), cy - size / 2,
                            (cx + size / 2).toInt(), cy + size / 2
                        )
                        icon.alpha = paint.alpha
                        icon.draw(c)
                    }
                }
                super.onChildDraw(c, recyclerView, viewHolder, visualX, dY, actionState, isCurrentlyActive)
            }
        }
        androidx.recyclerview.widget.ItemTouchHelper(callback).attachToRecyclerView(b.rvMessages)
    }

    // ---------------- reply suggestions (built on the device) ----------------

    /** The message the visible suggestions belong to. */
    private var suggestionSourceId: Long = 0L

    /**
     * Shows up to three ready-to-send replies for the newest message —
     * but only when that message is from the other side and the user has
     * not started typing yet.
     *
     * The suggestions are produced by the on-device engine: nothing is
     * sent anywhere, and they show up instantly (no network call).
     */
    private fun updateReplySuggestions() {
        if (!::b.isInitialized) return
        val typed = b.etMessage.text?.toString().orEmpty()
        if (typed.isNotBlank()) {
            hideReplySuggestions()
            return
        }
        val last = messages.lastOrNull()
        if (last == null || last.isDeleted || last.id <= 0L || last.msgType != "text" ||
            last.text.isBlank() || last.senderDeviceId == deviceId
        ) {
            hideReplySuggestions()
            return
        }
        if (last.id == suggestionSourceId && b.suggestionRow.childCount > 0) return
        suggestionSourceId = last.id
        val suggestions = LocalAi.replySuggestions(last.text, 3)
        b.suggestionRow.removeAllViews()
        if (suggestions.isEmpty()) {
            b.suggestionScroll.visibility = View.GONE
            return
        }
        for (text in suggestions) {
            val chip = TextView(this)
            chip.text = text
            chip.textSize = 13f
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            chip.setBackgroundResource(R.drawable.bg_search_pill)
            chip.setPadding(dp(14), dp(7), dp(14), dp(7))
            chip.maxLines = 1
            chip.ellipsize = android.text.TextUtils.TruncateAt.END
            chip.setOnClickListener {
                // Fill the field, never send: the user stays in control.
                b.etMessage.setText(text)
                b.etMessage.setSelection(text.length)
                hideReplySuggestions()
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = dp(8)
            b.suggestionRow.addView(chip, lp)
        }
        b.suggestionScroll.visibility = View.VISIBLE
    }

    /** Hides the suggestion chips (the user is typing or the chat moved on). */
    private fun hideReplySuggestions() {
        suggestionSourceId = 0L
        if (!::b.isInitialized) return
        b.suggestionRow.removeAllViews()
        b.suggestionScroll.visibility = View.GONE
    }

    private fun renderMessages(scrollToEnd: Boolean) {
        val nowMs = System.currentTimeMillis()
        val alive = messages.filter {
            it.systemEvent != "call_log" &&
                !(it.disappearSec > 0 && it.id > 0L && nowMs - it.createdAtMs > it.disappearSec * 1000L)
        }
        // «الخيط» index: a cheap allocation-free fingerprint of the
        // thread-relevant fields gates the real build — grouping only
        // happens when a thread actually changed, never per render.
        val hiddenRoots = store.getHiddenThreadRoots(room.roomHash)
        var fp = alive.size
        for (m in alive) {
            fp = fp * 31 + m.clientMsgId.hashCode()
            fp = fp * 31 + m.threadRootId.hashCode()
            // An edited thread reply must refresh its root's snippet.
            if (m.threadRootId.isNotBlank()) fp = fp * 31 + m.text.hashCode()
            if (m.isDeleted) fp = fp * 31 + 7
        }
        fp = fp * 31 + hiddenRoots.hashCode()
        if (fp != threadIndexFingerprint) {
            threadIndexFingerprint = fp
            val threadReplies = alive.filter {
                it.threadRootId.isNotBlank() && !it.isDeleted &&
                    it.threadRootId !in hiddenRoots
            }
            threadCountsCache = threadReplies.groupingBy { it.threadRootId }.eachCount()
            // Hidden threads that GREW past their hide-time baseline
            // resurface as «خيط مخفي — رد جديد» (badge only, tap unhides).
            val hiddenNew = HashSet<String>()
            if (hiddenRoots.isNotEmpty()) {
                val hiddenCounts = alive
                    .filter { it.threadRootId in hiddenRoots && !it.isDeleted }
                    .groupingBy { it.threadRootId }
                    .eachCount()
                for ((root, c) in hiddenCounts) {
                    if (c > store.getHiddenThreadBaseline(room.roomHash, root)) {
                        hiddenNew.add(root)
                    }
                }
            }
            threadHiddenNewCache = hiddenNew
            if (hiddenNew.isNotEmpty()) {
                val merged = threadCountsCache.toMutableMap()
                for (root in hiddenNew) {
                    if ((merged[root] ?: 0) == 0) merged[root] = 1
                }
                threadCountsCache = merged
            }
            threadSnippetsCache = if (!room.isGroup) {
                threadReplies.groupBy { it.threadRootId }.mapValues { (_, rs) ->
                    rs.maxByOrNull { it.createdAtMs }?.summaryPreview()?.take(40).orEmpty()
                }
            } else {
                emptyMap()
            }
        }
        if (::adapter.isInitialized) {
            adapter.threadCounts = threadCountsCache
            adapter.threadSnippets = threadSnippetsCache
            adapter.threadHiddenNewRoots = threadHiddenNewCache
            adapter.threadBadgesEnabled = store.isThreadBadgesEnabled()
        }

        val visible = if (searchQuery.isNotBlank()) {
            alive.filter {
                !it.isDeleted && it.threadRootId !in hiddenRoots &&
                    (it.text.contains(searchQuery, ignoreCase = true) ||
                        (it.msgType == "file" && it.fileName.contains(searchQuery, ignoreCase = true)))
            }
        } else {
            // Thread replies live only inside their thread.
            alive.filter { it.threadRootId.isBlank() }
        }
        b.emptyChatHint.visibility = if (visible.isEmpty() && searchQuery.isBlank()) View.VISIBLE else View.GONE

        maybeAutoTranscribe()
        val rows = ArrayList<ChatRow>(visible.size + 8)
        if (visible.isNotEmpty() && searchQuery.isBlank()) {
            rows.add(ChatRow.E2eHeader)
        }

        val partnerReadId = partnerStatus?.lastReadMsgId ?: 0L
        var lastDay = ""
        var aiNoteIdx = 0
        for (m in visible) {
            val dayKey = TimeFormatter.formatDayKey(m.createdAtMs)
            if (dayKey != lastDay) {
                lastDay = dayKey
                rows.add(ChatRow.DateHeader(dayKey, TimeFormatter.formatDateHeader(m.createdAtMs)))
            }
            while (aiNotes.isNotEmpty() && aiNoteIdx < aiNotes.size && aiNotes[aiNoteIdx].createdAtMs <= m.createdAtMs) {
                rows.add(aiNotes[aiNoteIdx]); aiNoteIdx++
            }
            // Marked AI messages render as the third party, even on the
            // operator's own phone where they are technically sent by this device.
            val isMine = m.senderDeviceId == deviceId && !m.isAi
            val isRead = isMine && m.id > 0L && m.id <= partnerReadId
            val isPlaying = m.clientMsgId.isNotEmpty() && m.clientMsgId == playingClientMsgId
            rows.add(
                ChatRow.Msg(
                    message = m,
                    isMine = isMine,
                    isReadByPartner = isRead,
                    isHighlighted = m.id > 0L && m.id == highlightedMsgId,
                    searchQuery = searchQuery,
                    isVoicePlaying = isPlaying,
                    voiceProgress = if (isPlaying) playingProgress else 0,
                    voicePositionSec = if (isPlaying) playingSec else 0,
                    // Snapshot delivery per message: today's presence must not
                    // retroactively change old messages' ticks. Read receipts
                    // remain authoritative; groups keep the existing behavior.
                    isDeliveredToPartner = isRead || m.deliveredAtSend || room.isGroup,
                    // 👁 the server's count of the people who opened it.
                    viewCount = myMessageViews[m.id] ?: 0
                )
            )
        }

        while (aiNoteIdx < aiNotes.size) {
            rows.add(aiNotes[aiNoteIdx]); aiNoteIdx++
        }

        adapter.submitList(rows) {
            if (!didFirstRender) {
                didFirstRender = true
                adapter.animateNewMessages = true
            }
            if (scrollToEnd && rows.isNotEmpty()) {
                scrollToBottom(smooth = false)
            }
        }
        refreshOpenThread()
        maybeRecordMoodBucket()
        noteVisibleViews(visible)
    }

    // ---------------- 👁 views (who opened what) ----------------

    /**
     * Reports the messages of OTHER people that are now on the screen
     * as "opened by me", and asks the server how many people opened
     * MY messages.
     *
     * Both directions are the truth from the server, not a number this
     * phone made up:
     *  - opening somebody else's message counts as one view of it;
     *  - my own messages get a counter of the people who opened them.
     */
    private fun noteVisibleViews(visible: List<ChatMessage>) {
        if (visible.isEmpty()) return
        val theirs = visible.filter {
            it.id > 0L && it.senderDeviceId != deviceId && !it.isDeleted && !reportedViewIds.contains(it.id)
        }
        if (theirs.isNotEmpty()) {
            for (m in theirs) reportedViewIds.add(m.id)
            // One request for the whole page, not one per bubble.
            lifecycleScope.launch(Dispatchers.IO) {
                SupabaseApi.recordMessageViews(room.roomHash, deviceId, theirs.map { it.id })
            }
        }
        scheduleViewCountRefresh()
    }

    /** Asks the server for the counters of my messages (a little later,
     *  so a burst of typing does not turn into a burst of requests). */
    private fun scheduleViewCountRefresh() {
        if (viewSyncJob?.isActive == true) return
        viewSyncJob = lifecycleScope.launch {
            delay(1_500L)
            refreshViewCounts()
        }
    }

    private suspend fun refreshViewCounts() {
        val mine = messages.filter { it.id > 0L && it.senderDeviceId == deviceId }
        if (mine.isEmpty()) return
        val ids = mine.takeLast(120).map { it.id }
        when (val res = SupabaseApi.messageViews(room.roomHash, deviceId, ids)) {
            is ApiResult.Success -> {
                var changed = false
                for ((id, info) in res.data) {
                    if (myMessageViews[id] != info.views) {
                        myMessageViews[id] = info.views
                        changed = true
                    }
                }
                // The count lives in the row, so the list diff rebinds
                // exactly the bubbles whose counter moved.
                if (changed) renderMessages(scrollToEnd = false)
            }
            is ApiResult.Error -> Unit
        }
    }

    private fun scrollToBottom(smooth: Boolean) {
        val count = adapter.itemCount
        if (count <= 0) return
        if (smooth) b.rvMessages.smoothScrollToPosition(count - 1)
        else b.rvMessages.scrollToPosition(count - 1)
    }

    private fun jumpToMessage(targetId: Long) {
        val pos = adapter.currentList.indexOfFirst { it is ChatRow.Msg && it.message.id == targetId }
        if (pos < 0) return
        b.rvMessages.smoothScrollToPosition(pos)
        highlightedMsgId = targetId
        renderMessages(scrollToEnd = false)
        lifecycleScope.launch {
            delay(1_400L)
            if (highlightedMsgId == targetId) {
                highlightedMsgId = -1L
                renderMessages(scrollToEnd = false)
            }
        }
    }

    // --- Export chat as a plain-text file (local, user-initiated) ---

    private fun confirmExportChat() {
        MaterialAlertDialogBuilder(this)
            .setTitle("تصدير المحادثة كنص")
            .setMessage("هنعمل ملف نصي (.txt) فيه رسائل المحادثة المحمّلة حاليًا على جهازك بصيغة مقروءة، وتقدر تشاركه أو تحفظه من قائمة المشاركة. خد بالك: الملف هيكون نص صريح مش مشفر — شاركه بس مع اللي تثق فيهم.")
            .setPositiveButton("تصدير") { _, _ -> doExportChat() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun doExportChat() {
        Toast.makeText(this, "جارٍ تجهيز ملف المحادثة…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) { buildChatExportFile() }
            if (file == null) {
                Toast.makeText(this@ChatActivity, "تعذر عمل ملف التصدير", Toast.LENGTH_LONG).show()
                return@launch
            }
            try {
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this@ChatActivity, packageName + ".fileprovider", file
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "محادثة وصال — ${room.effectiveTitle()}")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "تصدير المحادثة عبر…"))
            } catch (_: Throwable) {
                Toast.makeText(this@ChatActivity, "تعذرت مشاركة ملف التصدير", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun buildChatExportFile(): java.io.File? {
        return try {
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
            val sorted = messages
                .filter { !it.isDeleted && !it.decryptFailed }
                .sortedBy { it.createdAtMs }
            val partnerTitle = room.effectiveTitle()
            val sb = StringBuilder()
            sb.appendLine("محادثة وصال — $partnerTitle")
            sb.appendLine("اتصدّرت: ${fmt.format(java.util.Date())}")
            sb.appendLine("عدد الرسائل: ${sorted.size}")
            sb.appendLine("----------------------------------------")
            for (m in sorted) {
                if (m.systemEvent.isNotBlank()) {
                    sb.appendLine("— ${m.systemEvent} —")
                    continue
                }
                val who = when {
                    m.senderDeviceId == deviceId -> "أنت"
                    m.isAi -> "وصال AI"
                    room.isGroup -> "عضو"
                    else -> partnerTitle
                }
                val body = when {
                    m.pollQuestion.isNotBlank() -> "استطلاع: ${m.pollQuestion}"
                    m.msgType == "image" -> "صورة" + if (m.text.isNotBlank()) " — ${m.text}" else ""
                    m.msgType == "file" && m.mediaMime.startsWith("video/", ignoreCase = true) -> "فيديو"
                    m.msgType == "voice" -> "رسالة صوتية (${m.durationSec} ثانية)"
                    m.msgType == "file" -> "ملف: ${m.fileName.ifBlank { "ملف" }} (${FileStorage.formatSize(m.fileSize)})"

                    else -> m.text
                }
                val editedMark = if (m.edited) " (معدّلة)" else ""
                sb.appendLine("[${fmt.format(java.util.Date(m.createdAtMs))}] $who: $body$editedMark")
            }
            val dir = java.io.File(cacheDir, "chat_exports").apply { mkdirs() }
            val out = java.io.File(dir, "wesal-chat-${room.roomHash.take(8)}.txt")
            out.writeText(sb.toString(), Charsets.UTF_8)
            out
        } catch (_: Throwable) {
            null
        }
    }

    // --- Message Actions (Reply, React, Copy, Save, Delete) ---

    private fun showMessageActionsSheet(msg: ChatMessage) {
        if (msg.isDeleted || msg.decryptFailed) return
        // The menu must never take the screen down.
        try {
            showMessageActionsSheetSafe(msg)
        } catch (_: Throwable) {
            Toast.makeText(this, "مقدرناش نفتح قائمة الرسالة", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showMessageActionsSheetSafe(msg: ChatMessage) {
        val dlg = BottomSheetDialog(this)
        val sb = SheetMessageActionsBinding.inflate(layoutInflater)
        dlg.setContentView(sb.root)
        Motion.pressAll(sb.root)

        val canServerMutate = msg.id > 0L && msg.sendState == SendState.SENT
        // No reaction bar on your own message: a reaction is what
        // somebody else feels about it.
        val isOwn = msg.senderDeviceId == deviceId
        sb.reactionBar.visibility = if (canServerMutate && !isOwn) View.VISIBLE else View.GONE

        val reactions = listOf(
            sb.rxHeart to "❤️",
            sb.rxLaugh to "😂",
            sb.rxLike to "👍",
            sb.rxWow to "😮",
            sb.rxSad to "😢",
            sb.rxPray to "🙏"
        )
        reactions.forEach { (view, emoji) ->
            view.setOnClickListener {
                dlg.dismiss()
                sendReaction(msg, emoji)
            }
        }

        sb.actReply.setOnClickListener {
            dlg.dismiss()
            startReply(msg)
        }
        sb.actThread.setOnClickListener {
            dlg.dismiss()
            openThreadFor(msg)
        }
        sb.actForward.setOnClickListener {
            dlg.dismiss()
            showForwardSheet(msg)
        }
        // A voice note that already lives in a chat is not a status:
        // it gets its own action, and it travels to a PERSON — the
        // clip is picked out of the room (memory or the cached file)
        // and lands in their chat as a voice note.
        sb.actForwardAudio.visibility =
            if (ChatAudioForward.isForwardable(msg)) View.VISIBLE else View.GONE
        sb.actForwardAudio.setOnClickListener {
            dlg.dismiss()
            forwardAudioToPerson(msg)
        }
        // The sending bar is gone (the user asked for it), so stopping
        // a message that is still on its way lives here instead.
        val stillSending = msg.sendState == SendState.SENDING
        sb.actCancelSend.visibility = if (stillSending) View.VISIBLE else View.GONE
        sb.actCancelSend.setOnClickListener {
            dlg.dismiss()
            cancelSend(msg.clientMsgId)
        }
        val canAdminDelete = room.isGroup && !msg.isDeleted &&
            (myGroupRole == "admin" || myGroupRole == "owner") && msg.senderDeviceId != deviceId
        sb.actAdminDelete.visibility = if (canAdminDelete) View.VISIBLE else View.GONE
        sb.actAdminDelete.setOnClickListener {
            dlg.dismiss()
            lifecycleScope.launch {
                when (SupabaseApi.adminDeleteMessage(store.getMyPhoneHash(), store.getAuthTokenHash(), room.roomHash, msg.id)) {
                    is ApiResult.Success -> {
                        val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                        if (idx >= 0) messages[idx] = messages[idx].copy(isDeleted = true, mediaBase64 = "", text = "")
                        renderMessages(scrollToEnd = false)
                        persistCache()
                        Toast.makeText(this@ChatActivity, "تم حذف الرسالة من أجهزة الجميع", Toast.LENGTH_SHORT).show()
                    }
                    is ApiResult.Error -> Toast.makeText(this@ChatActivity, "تعذر الحذف — صلاحية المشرف مطلوبة", Toast.LENGTH_SHORT).show()
                }
            }
        }
        sb.actStar.text = if (store.isStarred(room.roomHash, msg.clientMsgId)) "★   إلغاء التفضيل" else "★   تفضيل الرسالة"
        sb.actStar.setOnClickListener {
            dlg.dismiss()
            toggleStar(msg)
        }


        sb.actCopy.visibility = if (msg.text.isNotBlank()) View.VISIBLE else View.GONE
        sb.actCopy.setOnClickListener {
            dlg.dismiss()
            copyText(msg.text, "تم نسخ النص ✓")
        }

        val voiceKey = msg.clientMsgId.ifEmpty { "id_${msg.id}" }
        sb.actTranscribe.visibility =
            if (msg.msgType == "voice" && hasMedia(msg) && !msg.isDeleted) View.VISIBLE else View.GONE
        sb.actTranscribe.text =
            if (store.getVoiceTranscript(voiceKey).isNotBlank()) "النص المكتوب (تم التحويل ✓)" else "تحويل الصوت إلى نص"
        sb.actTranscribe.setOnClickListener {
            dlg.dismiss()
            transcribeVoiceMessage(msg)
        }

        sb.actSaveImage.visibility =
            if (msg.msgType == "image" && hasMedia(msg)) View.VISIBLE else View.GONE
        sb.actSaveImage.setOnClickListener {
            dlg.dismiss()
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    val bytes = mediaBytesOf(msg)
                    if (bytes == null) false
                    else MediaHelper.saveBytesToGallery(this@ChatActivity, bytes)
                }
                Toast.makeText(
                    this@ChatActivity,
                    if (ok) "تم حفظ الصورة في المعرض ✓" else "تعذر حفظ الصورة",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        val hasText = msg.text.isNotBlank() && msg.pollQuestion.isBlank()
        sb.actAiTranslate.visibility = if (hasText) View.VISIBLE else View.GONE
        sb.actAiTranslate.setOnClickListener {
            dlg.dismiss()
            translateMessageWithAi(msg)
        }
        sb.actAiAsk.visibility = if (hasText) View.VISIBLE else View.GONE
        sb.actAiAsk.setOnClickListener {
            dlg.dismiss()
            startActivity(
                Intent(this, AiChatActivity::class.java)
                    .putExtra(AiChatActivity.EXTRA_PREFILL, "ساعدني أرد على الرسالة دي: «${msg.text.take(500)}»")
            )
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        sb.actPin.setOnClickListener {
            dlg.dismiss()
            pinMessage(msg)
        }
        sb.actEdit.visibility = if (msg.senderDeviceId == deviceId && msg.msgType == "text" && msg.pollQuestion.isBlank() && msg.id > 0L && msg.text.isNotBlank()) View.VISIBLE else View.GONE
        sb.actEdit.setOnClickListener {
            dlg.dismiss()
            showEditMessageDialog(msg)
        }
        // The pencil on a picture I sent: the very same editor.
        val canEditPhoto = msg.senderDeviceId == deviceId && msg.msgType == "image" &&
            hasMedia(msg) && msg.id > 0L
        sb.actEditPhoto.visibility = if (canEditPhoto) View.VISIBLE else View.GONE
        sb.actEditPhoto.setOnClickListener {
            dlg.dismiss()
            editSentPhoto(msg)
        }
        sb.actJourney.visibility = if (msg.senderDeviceId == deviceId && msg.id > 0L) View.VISIBLE else View.GONE
        sb.actJourney.setOnClickListener {
            dlg.dismiss()
            showMessageJourney(msg)
        }

        val isMine = msg.senderDeviceId == deviceId
        sb.actDelete.visibility = if (isMine) View.VISIBLE else View.GONE
        sb.actDelete.setOnClickListener {
            dlg.dismiss()
            confirmDeleteMessage(msg)
        }
        dlg.show()
    }

    /** Voice note -> readable text under the player (Gemini/Whisper on the server). */
    private val autoTranscribeTried = mutableSetOf<String>()
    private var autoTranscribing = false

    /** Automatic: every voice note turns into text under itself, once. */
    private fun maybeAutoTranscribe() {
        if (autoTranscribing) return
        val next = messages.firstOrNull {
            it.msgType == "voice" && hasMedia(it) && !it.isDeleted &&
                store.getVoiceTranscript(it.clientMsgId.ifEmpty { "id_${it.id}" }).isBlank() &&
                it.clientMsgId.ifEmpty { "id_${it.id}" } !in autoTranscribeTried
        } ?: return
        autoTranscribeTried.add(next.clientMsgId.ifEmpty { "id_${next.id}" })
        autoTranscribing = true
        transcribeVoiceMessage(next, silent = true) {
            autoTranscribing = false
            maybeAutoTranscribe()
        }
    }

    private fun transcribeVoiceMessage(msg: ChatMessage, silent: Boolean = false, onDone: (() -> Unit)? = null) {
        val key = msg.clientMsgId.ifEmpty { "id_${msg.id}" }
        if (store.getVoiceTranscript(key).isNotBlank()) {
            if (!silent) Toast.makeText(this, "النص موجود أسفل التسجيل", Toast.LENGTH_SHORT).show()
            onDone?.invoke()
            return
        }
        if (!silent) Toast.makeText(this, "جارٍ تحويل الصوت إلى نص…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    mediaBytesOf(msg) ?: ByteArray(0)
                }
                val text = if (bytes.isEmpty()) null else AiHelper.transcribeAudio(bytes, msg.mediaMime.ifBlank { "audio/mp4" })
                if (!text.isNullOrBlank()) {
                    store.setVoiceTranscript(key, text)
                    adapter.voiceTranscripts = store.getAllVoiceTranscripts()
                    renderMessages(scrollToEnd = false)
                    if (!silent) Toast.makeText(this@ChatActivity, "أُضيف النص أسفل التسجيل", Toast.LENGTH_SHORT).show()
                } else if (!silent) {
                    Toast.makeText(this@ChatActivity, "التحويل مشغول دلوقتي — جرّب تاني كمان شوية", Toast.LENGTH_SHORT).show()
                }
            } finally {
                onDone?.invoke()
            }
        }
    }

    /** Starts replying to [msg] (used by the actions sheet and by swipe-to-reply). */
    private fun startReply(msg: ChatMessage) {
        if (msg.isDeleted) return
        val senderName = if (msg.senderDeviceId == deviceId) "أنت" else room.effectiveTitle()
        activeReply = ReplyRef(msg.id, senderName, msg.summaryPreview().take(120))
        b.replyBar.visibility = View.VISIBLE
        b.tvReplySender.text = "رد على $senderName"
        b.tvReplyPreview.text = activeReply?.preview
        b.etMessage.requestFocus()
        try {
            val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(b.etMessage, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        } catch (_: Throwable) {
        }
    }

    private fun clearReply() {
        activeReply = null
        b.replyBar.visibility = View.GONE
    }

    // ---------------- «رد مطوّل» (FocusReply) ----------------

    private var focusReplyEnabled = false

    private fun setupFocusReply() {
        b.tvFocusContext.setOnClickListener { toggleFocusReply() }
        // NOTE: no insets listener here — the keyboard behaviour of the
        // FocusReply strip lives in the ONE root listener (onCreate).
        // Auto-grow: the editor starts at its resting share and grows
        // with the text up to 50% of the screen, then scrolls inside.
        b.etMessage.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b2: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (focusReplyEnabled) growFocusEditor()
            }
        })
    }

    /** Grows the FocusReply editor with its content, clamped to 50%. */
    private fun growFocusEditor() {
        val dm = resources.displayMetrics
        val smallScreen = dm.heightPixels / dm.density < 640f
        val minH = (dm.heightPixels * if (smallScreen) 0.30f else 0.38f).toInt()
        val maxH = (dm.heightPixels * 0.50f).toInt()
        val et = b.etMessage
        val lines = maxOf(et.lineCount, 1)
        val desired = et.paddingTop + et.paddingBottom + lines * et.lineHeight
        val target = desired.coerceIn(minH, maxH)
        val lp = et.layoutParams
        if (lp.height != target) {
            lp.height = target
            et.layoutParams = lp
        }
    }

    private fun toggleFocusReply() {
        focusReplyEnabled = !focusReplyEnabled
        applyFocusReplyLayout()
        if (focusReplyEnabled) {
            b.etMessage.requestFocus()
            try {
                val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
                imm.showSoftInput(b.etMessage, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Throwable) {
            }
        }
    }

    private fun applyFocusReplyLayout() {
        val dm = resources.displayMetrics
        val density = dm.density
        // Under ~6" (short screens) a true split starves the timeline:
        // the editor takes a sheet-like share instead of half the screen.
        val smallScreen = dm.heightPixels / density < 640f
        if (focusReplyEnabled) {
            val contextText = when {
                activeReply != null -> "رد مطوّل على: ${activeReply?.preview?.take(90)} (اضغط للإنهاء)"
                messages.isNotEmpty() -> "رد مطوّل — آخر رسالة: ${messages.last().summaryPreview().take(90)} (اضغط للإنهاء)"
                else -> "رد مطوّل (اضغط للإنهاء)"
            }
            b.tvFocusContext.text = contextText
            b.tvFocusContext.visibility = View.VISIBLE
            b.tvFocusContext.maxLines = 2
            // Resting share: ~38% (30% on short screens); typing grows
            // it toward 50% via growFocusEditor, then it scrolls inside.
            b.etMessage.maxLines = Int.MAX_VALUE
            b.etMessage.layoutParams = b.etMessage.layoutParams.apply {
                height = (dm.heightPixels * if (smallScreen) 0.30f else 0.38f).toInt()
            }
            growFocusEditor()
        } else {
            b.tvFocusContext.visibility = View.GONE
            b.etMessage.maxLines = 5
            b.etMessage.minHeight = (38 * density).toInt()
            b.etMessage.layoutParams = b.etMessage.layoutParams.apply {
                height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
    }

    // ---------------- «الخيط» (threads, level-1, payload-embedded) ----------------

    /** Cached thread index (rebuilt only when the fingerprint changes). */
    private var threadIndexFingerprint: Int = Int.MIN_VALUE
    private var threadCountsCache: Map<String, Int> = emptyMap()
    private var threadSnippetsCache: Map<String, String> = emptyMap()
    private var threadHiddenNewCache: Set<String> = emptySet()

    /** Root clientMsgId of the currently open thread sheet, if any. */
    private var openThreadRootId: String? = null
    private var threadAdapter: MessagesAdapter? = null
    private var threadBinding: SheetThreadBinding? = null

    /** Opens the thread for [msg]: for a root it IS the root; for a reply,
     *  its root (threads are one level deep, never nested). */
    private fun openThreadFor(msg: ChatMessage) {
        val rootId = msg.threadRootId.ifBlank { msg.clientMsgId }
        if (rootId.isBlank()) return
        // Opening a resurfaced hidden thread unhides it for good.
        if (rootId in store.getHiddenThreadRoots(room.roomHash)) {
            store.unhideThreadRoot(room.roomHash, rootId)
            threadIndexFingerprint = Int.MIN_VALUE
            renderMessages(scrollToEnd = false)
        }
        openThreadSheet(rootId)
    }

    private fun openThreadSheet(rootClientId: String) {
        openThreadRootId = rootClientId
        val tb = SheetThreadBinding.inflate(layoutInflater)
        threadBinding = tb
        val dlg = BottomSheetDialog(this)
        dlg.setContentView(tb.root)
        Motion.pressAll(tb.root)
        // ~85% of the screen: the thread is a sheet, the chat stays behind.
        tb.root.layoutParams = tb.root.layoutParams.apply {
            height = (resources.displayMetrics.heightPixels * 0.85).toInt()
        }
        val ta = MessagesAdapter(
            scope = lifecycleScope,
            onLongPress = { m -> showMessageActionsSheet(m) },
            onImageClick = { m -> openImageViewer(m) },
            onVoiceToggle = { m -> toggleVoicePlayback(m) },
            onVoiceSpeed = { m -> cycleVoiceSpeed(m) },
            onReplyClick = { },
            onRetryClick = { m -> retryFailedMessage(m) },
            onSwipeReply = { m -> startReply(m) },
            onPollVote = { m, emoji -> votePoll(m, emoji) },
            onDoubleTapReact = { m -> if (!m.isDeleted && m.id > 0L) sendReaction(m, "❤️") },
            onAiNoteClick = { },
            onFileClick = { m -> handleFileClick(m) },
            mediaProvider = { msg -> store.cachedMediaBytes(room.roomHash, msg.mediaFile) }
        )
        ta.myDeviceId = deviceId
        ta.groupSenderNames = adapter.groupSenderNames
        ta.voiceTranscripts = store.getAllVoiceTranscripts()
        ta.threadBadgesEnabled = false
        threadAdapter = ta
        tb.rvThread.layoutManager = LinearLayoutManager(this)
        tb.rvThread.adapter = ta
        tb.btnThreadSend.setOnClickListener {
            val text = tb.etThreadInput.text?.toString()?.trim().orEmpty()
            if (text.isBlank()) return@setOnClickListener
            tb.etThreadInput.text?.clear()
            sendThreadReply(rootClientId, text)
        }
        dlg.setOnDismissListener {
            if (openThreadRootId == rootClientId) {
                openThreadRootId = null
                threadAdapter = null
                threadBinding = null
            }
        }
        dlg.show()
        refreshOpenThread()
    }

    /** Rebuilds the open thread sheet (root pinned on top, replies below). */
    private fun refreshOpenThread() {
        val rootId = openThreadRootId ?: return
        val tb = threadBinding ?: return
        val ta = threadAdapter ?: return
        val root = messages.firstOrNull { it.clientMsgId == rootId }
        tb.tvThreadRoot.text = when {
            root == null -> "الرسالة الأصلية غير متاحة على الجهاز"
            root.isDeleted -> "حُذفت الرسالة الأصلية — ما زالت الردود محفوظة"
            else -> root.summaryPreview().take(280)
        }
        val threadHidden = rootId in store.getHiddenThreadRoots(room.roomHash)
        val replies = if (threadHidden) {
            emptyList()
        } else {
            messages
                .filter { it.threadRootId == rootId }
                .sortedBy { it.createdAtMs }
        }
        UiKit.bindEmptyState(
            tb.emptyThread,
            R.drawable.ic_reply,
            "مفيش ردود في الخيط ده",
            "الخيط هيفتح أول ما حد يرد على الرسالة الأصلية."
        )
        tb.emptyThread.root.visibility = if (replies.isEmpty()) View.VISIBLE else View.GONE
        val rows = ArrayList<ChatRow>(replies.size + 4)
        var lastDay = ""
        for (m in replies) {
            val dayKey = TimeFormatter.formatDayKey(m.createdAtMs)
            if (dayKey != lastDay) {
                lastDay = dayKey
                rows.add(ChatRow.DateHeader(dayKey, TimeFormatter.formatDateHeader(m.createdAtMs)))
            }
            val isMine = m.senderDeviceId == deviceId && !m.isAi
            rows.add(
                ChatRow.Msg(
                    message = m,
                    isMine = isMine,
                    isReadByPartner = false,
                    isHighlighted = false,
                    searchQuery = "",
                    isVoicePlaying = false,
                    voiceProgress = 0,
                    voicePositionSec = 0,
                    isDeliveredToPartner = true
                )
            )
        }
        ta.submitList(rows) {
            if (rows.isNotEmpty()) tb.rvThread.scrollToPosition(rows.size - 1)
        }
    }

    // ---------------- 📞 1:1 voice calls (signalling over E2E messages) ----------------

    /** Wires CallManager's transport + end-of-call logging to this room. */
    private fun setupCallTransport() {
        // The background router may have installed a transport of its
        // own (a call that rang while the app was away). It is kept as
        // a fallback so a signal for ANOTHER room still goes out.
        val fallback = CallManager.transport
        val fallbackEnd = CallManager.onCallEnded
        // What was there before this chat took over: it goes back
        // when the chat closes, so a signal never goes out through a
        // screen that is already gone.
        previousTransport = fallback
        previousCallEnd = fallbackEnd
        callTransportInstalled = true
        CallManager.transport = { targetRoom, callJson, isPing ->
            if (targetRoom == room.roomHash) {
                val msg = ChatMessage(
                    id = 0L,
                    rev = 0L,
                    clientMsgId = java.util.UUID.randomUUID().toString(),
                    senderDeviceId = deviceId,
                    msgType = if (isPing) "call_ping" else "call_signal",
                    callJson = callJson,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
                uploadMessage(msg)
            } else {
                fallback?.invoke(targetRoom, callJson, isPing)
            }
        }
        CallManager.onCallEnded = { reason, callId, wasCaller, endedRoom, durationMs ->
            if (endedRoom == room.roomHash) {
                runOnUiThread { appendCallLog(reason, callId, wasCaller, durationMs) }
            } else {
                // A call that ended in ANOTHER room (it rang while this
                // chat was open) still has to leave a log line.
                fallbackEnd?.invoke(reason, callId, wasCaller, endedRoom, durationMs)
            }
        }
    }

    private fun startOutgoingCall() {
        if (room.isGroup) return
        if (CallManager.engine == null) {
            Toast.makeText(this, "المكالمات الصوتية غير متاحة حاليًا؛ لا يوجد محرك صوت مثبت", Toast.LENGTH_LONG).show()
            return
        }
        if (CallManager.isBusy()) {
            Toast.makeText(this, "توجد مكالمة جارية بالفعل", Toast.LENGTH_SHORT).show()
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.RECORD_AUDIO
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            androidx.core.app.ActivityCompat.requestPermissions(
                this, arrayOf(android.Manifest.permission.RECORD_AUDIO), 9917
            )
            Toast.makeText(this, "يلزم إذن الميكروفون لإجراء المكالمة", Toast.LENGTH_SHORT).show()
            return
        }
        CallManager.startCall(room.roomHash, room.effectiveTitle())
        store.setCallRole(room.roomHash, CallManager.callId, isCaller = true)
        startActivity(Intent(this, CallActivity::class.java))
    }

    /** Routes an incoming call signal; opens the call screen on offers. */
    private fun routeCallSignal(dm: ChatMessage) {
        val callObj = try {
            org.json.JSONObject(dm.callJson)
        } catch (_: Throwable) {
            null
        }
        val type = callObj?.optString("type", "") ?: ""
        val callId = callObj?.optString("id", "") ?: ""

        // Reconcile: signals for calls this device never saw live (app
        // was closed) still owe the user a truthful log line.
        if (callId.isNotBlank()) {
            val hasLog = messages.any {
                it.clientMsgId == "calllog_${callId}_in" ||
                    it.clientMsgId == "calllog_${callId}_out"
            }
            if (!hasLog) {
                when {
                    type == "offer" &&
                        System.currentTimeMillis() - dm.createdAtMs > 35_000L -> {
                        // Expired offer: it rang, nobody here heard it.
                        appendCallLog("missed", callId, wasCaller = false, durationMs = 0L)
                        return
                    }
                    type == "end" && (callObj?.optLong("duration", 0L) ?: 0L) > 0L &&
                        CallManager.callId != callId -> {
                        // A completed call we never logged (app was away).
                        appendCallLog(
                            "ended", callId,
                            wasCaller = store.getCallRole(room.roomHash, callId) ?: false,
                            durationMs = callObj?.optLong("duration", 0L) ?: 0L
                        )
                        return
                    }
                }
            }
        }

        val fresh = System.currentTimeMillis() - dm.createdAtMs < 90_000L
        if (!fresh) return
        val consumed = CallManager.onSignal(room.roomHash, room.effectiveTitle(), dm.callJson)
        if (consumed && type == "offer" && CallManager.state == CallManager.State.INCOMING) {
            store.setCallRole(room.roomHash, CallManager.callId, isCaller = false)
            startActivity(Intent(this, CallActivity::class.java))
        }
    }

    /** Local-only call-log line (never uploaded — each side logs itself). */
    private fun appendCallLog(reason: String, callId: String, wasCaller: Boolean, durationMs: Long) {
        val key = "calllog_" + callId + if (wasCaller) "_out" else "_in"
        if (messages.any { it.clientMsgId == key }) return
        // One pure derivation on both devices = matching log lines.
        val text = CallManager.deriveLogText(wasCaller, reason, durationMs)
        messages.add(
            ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = key,
                senderDeviceId = deviceId,
                msgType = "text",
                text = text,
                systemEvent = "call_log",
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENT
            )
        )
        sortAndDedupeMessages()
        persistCache()
        renderMessages(scrollToEnd = false)
    }

    /** Sends a reply INSIDE the thread (never in the main timeline). */
    private fun sendThreadReply(rootClientId: String, text: String) {
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = UUID.randomUUID().toString(),
            senderDeviceId = deviceId,
            msgType = "text",
            text = text,
            threadRootId = rootClientId,
            createdAtMs = System.currentTimeMillis(),
            sendState = SendState.SENDING
        )
        dispatchOptimisticMessage(msg)
        refreshOpenThread()
    }

    /** Poll vote: single-choice replaces my reaction; multi-choice toggles options. */
    private fun votePoll(msg: ChatMessage, emoji: String) {
        if (msg.id <= 0L) return
        if (!msg.pollMulti) {
            sendReaction(msg, emoji)
            return
        }
        val idx = messages.indexOfFirst { it.id == msg.id }
        if (idx < 0) return
        val current = messages[idx].reactions[deviceId].orEmpty()
        val newValue = if (current.contains(emoji)) current.replace(emoji, "") else current + emoji
        val map = messages[idx].reactions.toMutableMap()
        if (newValue.isBlank()) map.remove(deviceId) else map[deviceId] = newValue
        messages[idx] = messages[idx].copy(reactions = map)
        renderMessages(scrollToEnd = false)
        val msgId = msg.id
        lifecycleScope.launch {
            SupabaseApi.reactMessage(room.roomHash, deviceId, msgId, newValue)
            persistCache()
        }
    }

    /**
     * A reaction on your own message is not a reaction — it is you
     * liking yourself. The server refuses it anyway (`self_reaction`),
     * but the check here is what keeps the heart from popping up on
     * your own bubble and then disappearing again.
     */
    private fun canReactTo(msg: ChatMessage): Boolean {
        if (msg.id <= 0L) return false
        if (msg.senderDeviceId == deviceId) {
            Toast.makeText(this, "لا يمكنك الإعجاب برسالتك أنت", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    private fun sendReaction(msg: ChatMessage, emoji: String) {
        if (!canReactTo(msg)) return
        val idx = messages.indexOfFirst { it.id == msg.id }
        if (idx >= 0) {
            val map = messages[idx].reactions.toMutableMap()
            if (map[deviceId] == emoji) map.remove(deviceId) else map[deviceId] = emoji
            messages[idx] = messages[idx].copy(reactions = map)
            renderMessages(scrollToEnd = false)
        }
        lifecycleScope.launch {
            SupabaseApi.reactMessage(room.roomHash, deviceId, msg.id, emoji)
            persistCache()
        }
    }

    private fun confirmDeleteMessage(msg: ChatMessage) {
        if (msg.id <= 0L) {
            messages.removeAll { it.clientMsgId == msg.clientMsgId }
            persistCache()
            renderMessages(scrollToEnd = false)
            return
        }
        // A thread root is never promised away for everyone: my message
        // is deleted for everyone, and the whole thread is HIDDEN here.
        // Other people's replies remain theirs — the wording says so.
        val threadCount = if (msg.threadRootId.isBlank()) {
            messages.count { it.threadRootId == msg.clientMsgId && !it.isDeleted }
        } else {
            0
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (threadCount > 0) "حذف الرسالة وإخفاء الخيط؟" else "حذف الرسالة للجميع؟")
            .setMessage(
                if (threadCount > 0) {
                    "رسالتك هتتحذف عند الكل، والخيط ($threadCount رد) هيختفي من عندك انت بس. ردود الآخرين هتفضل عندهم زي ما هي."
                } else {
                    "سيتم مسح محتوى الرسالة نهائياً من عندك ومن عند الطرف الآخر."
                }
            )
            .setPositiveButton(if (threadCount > 0) "حذف وإخفاء" else "حذف") { _, _ ->
                lifecycleScope.launch {
                    when (val res = SupabaseApi.deleteMessage(room.roomHash, deviceId, msg.id)) {
                        is ApiResult.Success -> {
                            val idx = messages.indexOfFirst { it.id == msg.id }
                            if (idx >= 0) {
                                messages[idx] = messages[idx].copy(
                                    isDeleted = true,
                                    text = "",
                                    mediaBase64 = "",
                                    reactions = emptyMap()
                                )
                            }
                            if (threadCount > 0) {
                                // Local hide only — nobody else's data moves.
                                store.hideThreadRoot(room.roomHash, msg.clientMsgId, threadCount)
                                if (openThreadRootId == msg.clientMsgId) {
                                    openThreadRootId = null
                                    threadAdapter = null
                                    threadBinding = null
                                }
                            }
                            updateRoomSummaryFromMessages()
                            persistCache()
                            renderMessages(scrollToEnd = false)
                            if (msg.msgType == "file" && msg.filePath.isNotBlank() &&
                                msg.senderDeviceId == deviceId
                            ) {
                                withContext(Dispatchers.IO) {
                                    FileStorage.deleteEncryptedFile(msg.filePath, store.getMyPhoneHash(), store.getAuthTokenHash())
                                }
                            }
                        }
                        is ApiResult.Error -> {
                            Toast.makeText(this@ChatActivity, res.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirmClearChat() {
        MaterialAlertDialogBuilder(this)
            .setTitle("مسح كل الرسائل؟")
            .setMessage("سيتم حذف جميع رسائل هذه المحادثة من السيرفر ومن عند الطرفين نهائياً.")
            .setPositiveButton("مسح الكل") { _, _ ->
                lifecycleScope.launch {
                    when (val res = SupabaseApi.clearChat(room.roomHash, deviceId)) {
                        is ApiResult.Success -> {
                            messages.clear()
                            store.clearCachedMessages(room.roomHash)
                            lastRev = 0L
                            store.updateRoom(room.roomHash) { it.copy(lastPreview = "", unreadCount = 0) }
                            renderMessages(scrollToEnd = false)
                            Toast.makeText(this@ChatActivity, "تم مسح المحادثة", Toast.LENGTH_SHORT).show()
                        }
                        is ApiResult.Error -> {
                            Toast.makeText(this@ChatActivity, res.message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun confirmLeaveRoom() {
        MaterialAlertDialogBuilder(this)
            .setTitle("مغادرة وحذف المحادثة؟")
            .setMessage("سيتم فك ربط جهازك بهذه المحادثة وحذفها من القائمة.")
            .setPositiveButton("مغادرة") { _, _ ->
                lifecycleScope.launch {
                    SupabaseApi.leaveRoom(room.roomHash, deviceId)
                    store.deleteRoom(room.roomHash)
                    NotificationHelper.cancelRoomNotification(this@ChatActivity, room.roomHash)
                    WesalApp.refreshDelivery(this@ChatActivity)
                    finish()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---------- v1.8: pin / edit / journey / polls / scheduling ----------

    private fun pinMessage(msg: ChatMessage?) {
        // The pin must never take the screen down: whatever goes wrong
        // inside, the user gets a message and keeps talking.
        try {
            val id = msg?.id ?: 0L
            val preview = msg?.summaryPreview()?.take(90).orEmpty()
            room = room.copy(pinnedMsgId = id, pinnedPreview = preview)
            store.updateRoom(room.roomHash) { it.copy(pinnedMsgId = id, pinnedPreview = preview) }
            updatePinnedBar()
            Toast.makeText(
                this,
                if (msg == null) "تم إلغاء التثبيت" else "تم تثبيت الرسالة",
                Toast.LENGTH_SHORT
            ).show()
        } catch (_: Throwable) {
            Toast.makeText(this, "مقدرناش نثبّت الرسالة — جرّب تاني", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updatePinnedBar() {
        if (room.pinnedMsgId > 0L) {
            b.pinnedBar.visibility = View.VISIBLE
            b.tvPinnedText.text = room.pinnedPreview.ifBlank { "رسالة مثبّتة" }
        } else {
            b.pinnedBar.visibility = View.GONE
        }
    }

    private fun showEditMessageDialog(msg: ChatMessage) {
        val input = EditText(this).apply {
            setText(msg.text)
            setSelection(msg.text.length)
            minLines = 1
            maxLines = 5
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("تعديل الرسالة")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                val newText = input.text?.toString()?.trim().orEmpty()
                if (newText.isBlank() || newText == msg.text) return@setPositiveButton
                val updated = msg.copy(text = newText, edited = true)
                lifecycleScope.launch {
                    val enc = withContext(Dispatchers.Default) {
                        CryptoManager.encryptString(updated.toPayloadJson(), getOrDeriveKey())
                    }
                    when (val res = SupabaseApi.editMessage(room.roomHash, deviceId, msg.id, enc)) {
                        is ApiResult.Success -> {
                            // The server answers with the new revision: the
                            // local copy has to carry it, or the next sync
                            // would push the old one back.
                            val withRev = updated.copy(rev = res.data)
                            val idx = messages.indexOfFirst { it.clientMsgId == msg.clientMsgId }
                            if (idx >= 0) messages[idx] = withRev
                            persistCache()
                            renderMessages(scrollToEnd = false)
                            Toast.makeText(this@ChatActivity, "تم تعديل الرسالة", Toast.LENGTH_SHORT).show()
                        }
                        is ApiResult.Error ->
                            Toast.makeText(this@ChatActivity, "تعذر تعديل الرسالة", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /**
     * The pencil on a picture that is already sent: it opens the same
     * editor (pinch, drag, draw, text) and saves the result back into
     * the very same message.
     */
    private fun editSentPhoto(msg: ChatMessage) {
        Toast.makeText(this, "جاري فتح الصورة للتعديل...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val file = withContext<java.io.File?>(Dispatchers.IO) {
                try {
                    val bytes = mediaBytesOf(msg) ?: ByteArray(0)
                    if (bytes.isEmpty()) {
                        null
                    } else {
                        val f = java.io.File(cacheDir, "wesal_edit_sent_${msg.clientMsgId}.jpg")
                        java.io.FileOutputStream(f).use { it.write(bytes) }
                        f
                    }
                } catch (_: Throwable) {
                    null
                }
            }
            if (file == null) {
                Toast.makeText(this@ChatActivity, "تعذر فتح الصورة", Toast.LENGTH_SHORT).show()
                return@launch
            }
            sentPhotoEditorTarget = msg
            sentPhotoEditorLauncher.launch(
                Intent(this@ChatActivity, PhotoEditorActivity::class.java)
                    .putExtra(PhotoEditorActivity.EXTRA_URI, android.net.Uri.fromFile(file).toString())
            )
        }
    }

    /** The picture that is being edited right now (null = not editing). */
    private var sentPhotoEditorTarget: ChatMessage? = null

    private val sentPhotoEditorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val target = sentPhotoEditorTarget
        sentPhotoEditorTarget = null
        if (res.resultCode != RESULT_OK || target == null) return@registerForActivityResult
        val path = res.data?.getStringExtra(PhotoEditorActivity.EXTRA_RESULT_PATH)
        if (path.isNullOrBlank()) return@registerForActivityResult
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                android.graphics.BitmapFactory.decodeFile(path)
            } ?: return@launch
            // The picture travels inside the message, and the server
            // accepts 700,000 characters: the picture is squeezed to fit.
            val bytes = withContext(Dispatchers.Default) {
                MediaHelper.compressForPayload(bmp)
            }
            if (bytes == null) {
                Toast.makeText(this@ChatActivity, "الصورة كبيرة جداً — صغّرها أو صدّرها من المعرض", Toast.LENGTH_LONG).show()
                return@launch
            }
            val newB64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            val updated = target.copy(mediaBase64 = newB64, edited = true)
            val enc = withContext(Dispatchers.Default) {
                CryptoManager.encryptString(updated.toPayloadJson(), getOrDeriveKey())
            }
            when (val res = SupabaseApi.editMessage(room.roomHash, deviceId, target.id, enc)) {
                is ApiResult.Success -> {
                    // The new revision comes back with the answer.
                    val withRev = updated.copy(rev = res.data)
                    val idx = messages.indexOfFirst { it.clientMsgId == target.clientMsgId }
                    if (idx >= 0) messages[idx] = withRev
                    persistCache()
                    renderMessages(scrollToEnd = false)
                    Toast.makeText(this@ChatActivity, "تم تعديل الصورة", Toast.LENGTH_SHORT).show()
                }
                is ApiResult.Error ->
                    Toast.makeText(this@ChatActivity, "تعذر تعديل الصورة", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Message Journey: a visual timeline of this message's life. */
    private fun showMessageJourney(msg: ChatMessage) {
        val repliesCount = messages.count { it.reply?.msgId == msg.id && msg.id > 0L }
        val read = partnerStatus?.lastReadMsgId?.let { msg.id in 1..it } == true
        val text = buildString {
            append("أُرسلت: ").append(TimeFormatter.formatTime(msg.createdAtMs)).append("\n\n")
            append(if (msg.id > 0L) "وصلت إلى الخادم ✓" else "قيد الإرسال…").append("\n\n")
            append(
                when {
                    room.isGroup -> "مجموعة — تُعرض حالة القراءة حسب الأعضاء"
                    read -> "قُرئت من الطرف الآخر ✓✓"
                    msg.id > 0L -> "لم تُقرأ بعد"
                    else -> "في انتظار الإرسال"
                }
            ).append("\n\n")
            append(
                if (repliesCount > 0) "عدد الردود: $repliesCount" else "لا توجد ردود بعد"
            )
            if (msg.edited) append("\n\nهذه الرسالة معدّلة")
            if (msg.disappearSec > 0) append("\n\nستختفي تلقائيًا بعد ").append(msg.disappearSec / 3600).append(" ساعة من إرسالها")
            // 👁 the number of people who opened it (server truth).
            val views = myMessageViews[msg.id] ?: 0
            if (views > 0) {
                append("\n\n").append(
                    if (views == 1) "شخص واحد فتح الرسالة" else "$views أشخاص فتحوا الرسالة"
                )
            }
            if (msg.reactions.isNotEmpty()) {
                append("\n\nالتفاعلات: ")
                append(msg.reactions.values.groupingBy { it }.eachCount().entries.joinToString("  ") { (e, c) -> "$e $c" })
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("تفاصيل الرسالة")
            .setMessage(text)
            .setPositiveButton("تمام", null)
            .show()
    }

    private fun showPollDialog() {
        val question = EditText(this).apply { hint = "سؤال الاستطلاع" }
        val opts = (1..4).map { i ->
            EditText(this).apply { hint = "اختيار $i${if (i <= 2) "" else " (اختياري)"}" }
        }
        val multiToggle = android.widget.Switch(this).apply {
            text = "اختيارات متعددة (يمكن اختيار أكثر من إجابة)"
            minHeight = dp(48)
            textSize = 14f
            isChecked = false
            setPadding(0, dp(10), 0, dp(4))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(question)
            for (o in opts) addView(o)
            addView(multiToggle)
        }
        Motion.pressAll(container)
        MaterialAlertDialogBuilder(this)
            .setTitle("استطلاع رأي")
            .setView(container)
            .setPositiveButton("نشر الاستطلاع") { _, _ ->
                val q = question.text?.toString()?.trim().orEmpty()
                val options = opts.map { it.text?.toString()?.trim().orEmpty() }.filter { it.isNotBlank() }
                if (q.isBlank() || options.size < 2) {
                    Toast.makeText(this, "اكتب السؤال واختيارين على الأقل", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                clearReply()
                dispatchOptimisticMessage(
                    ChatMessage(
                        id = 0L, rev = 0L,
                        clientMsgId = UUID.randomUUID().toString(),
                        senderDeviceId = deviceId,
                        msgType = "text",
                        text = q,
                        pollQuestion = q,
                        pollOptions = options.take(4),
                        pollMulti = multiToggle.isChecked,
                        createdAtMs = System.currentTimeMillis(),
                        sendState = SendState.SENDING
                    )
                )
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Long-press send: schedule the composed text instead of sending now. */
    private fun showScheduleDialog() {
        val text = b.etMessage.text?.toString()?.trim().orEmpty()
        if (text.isBlank()) {
            Toast.makeText(this, "اكتب رسالة أولًا، ثم اضغط مطولًا على زر الإرسال لجدولتها", Toast.LENGTH_LONG).show()
            return
        }
        val now = System.currentTimeMillis()
        val labels = arrayOf("بعد ساعة", "بعد ٣ ساعات", "غدًا ٩ صباحًا", "غدًا في الوقت نفسه")
        val targets = longArrayOf(
            now + 3_600_000L,
            now + 3 * 3_600_000L,
            nextMorning9(now),
            now + 24 * 3_600_000L
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("جدولة الرسالة")
            .setItems(labels) { _, which ->
                val clientId = UUID.randomUUID().toString()
                store.addScheduledMessage(
                    ScheduledMessage(room.roomHash, clientId, text, targets[which])
                )
                uploadScheduledToServer(clientId, text, targets[which])
                b.etMessage.text?.clear()
                updateScheduledBar()
                Toast.makeText(this, "تمت الجدولة — ستُرسل ${labels[which]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Encrypts [text] and stores it server-side so pg_cron sends it at
     *  [sendAtMs] even with this phone off; the local copy is just a fallback
     *  and the server dedupes by client id, so it can never be sent twice. */
    private fun uploadScheduledToServer(clientId: String, text: String, sendAtMs: Long) {
        uploadScheduledToServer(room, clientId, text, sendAtMs)
    }

    private fun uploadScheduledToServer(target: SavedRoom, clientId: String, text: String, sendAtMs: Long) {
        lifecycleScope.launch {
            val msg = ChatMessage(
                id = 0L, rev = 0L, clientMsgId = clientId, senderDeviceId = deviceId,
                msgType = "text", text = text, createdAtMs = System.currentTimeMillis()
            )
            val cipher = withContext(Dispatchers.Default) {
                val key = CryptoManager.deriveAesKey(target.normalizedSecret, target.roomHash)
                CryptoManager.encryptString(msg.toPayloadJson(), key)
            }
            SupabaseApi.scheduleMessageServer(
                target.roomHash, deviceId, clientId, "text", cipher, sendAtMs,
                store.getMyPhoneHash(), store.getAuthTokenHash()
            )
        }
    }

    private val scheduleHints = listOf("ابعت", "إبعت", "ابعتل", "فكرني", "ذكّرني", "ذكرني", "ابعتله", "ابعت لها", "جدول")

    /** Resolves the person named in a schedule request to a room (defaults to
     *  this chat) and schedules the message server-side after confirming. */
    private fun confirmInChatSchedule(req: AiHelper.ScheduleRequest) {
        val named = store.getRooms().filter {
            !it.isGroup && it.effectiveTitle().contains(req.toName.trim(), ignoreCase = true)
        }
        val target = named.firstOrNull() ?: room
        val timeStr = java.text.SimpleDateFormat("EEEE d MMMM، h:mm a", java.util.Locale("ar"))
            .format(java.util.Date(req.atMs))
        MaterialAlertDialogBuilder(this)
            .setTitle("⏰ جدولة رسالة")
            .setMessage("هبعت لـ ${target.effectiveTitle()} $timeStr:\n«${req.text}»\n\nمحفوظة على السيرفر — هتتبعت في معادها حتى لو موبايلك مقفول. تمام؟")
            .setPositiveButton("جدولة") { _, _ ->
                val clientId = UUID.randomUUID().toString()
                store.addScheduledMessage(ScheduledMessage(target.roomHash, clientId, req.text, req.atMs))
                uploadScheduledToServer(target, clientId, req.text, req.atMs)
                if (target.roomHash == room.roomHash) updateScheduledBar()
                Toast.makeText(this, "تمت الجدولة — ستُرسل $timeStr", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun nextMorning9(now: Long): Long {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = now }
        cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 9)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        return cal.timeInMillis
    }

    private fun updateScheduledBar() {
        val pending = store.getScheduledMessages().filter { it.roomHash == room.roomHash }
        if (pending.isEmpty()) {
            b.scheduledBar.visibility = View.GONE
        } else {
            val first = pending.minByOrNull { it.sendAtMs }!!
            b.scheduledBar.visibility = View.VISIBLE
            b.scheduledBar.text = "⏰ ${pending.size} رسالة مجدولة — أولها ${TimeFormatter.formatTime(first.sendAtMs)} (اضغط للإلغاء)"
        }
    }

    private fun confirmCancelScheduled() {
        MaterialAlertDialogBuilder(this)
            .setTitle("إلغاء الرسائل المجدولة؟")
            .setMessage("هيتم إلغاء كل الرسائل المجدولة في المحادثة دي.")
            .setPositiveButton("إلغاء الجدولة") { _, _ ->
                val mine = store.getScheduledMessages().filter { it.roomHash == room.roomHash }
                for (s in mine) {
                    store.removeScheduledMessage(s.clientMsgId)
                    lifecycleScope.launch { SupabaseApi.cancelScheduledServer(room.roomHash, deviceId, s.clientMsgId) }
                }
                updateScheduledBar()
            }
            .setNegativeButton("رجوع", null)
            .show()
    }

    /** Sends any due scheduled messages for this room. Called on every sync tick. */
    private fun flushDueScheduled() {
        val now = System.currentTimeMillis()
        val due = store.getScheduledMessages().filter { it.roomHash == room.roomHash && it.sendAtMs <= now }
        for (s in due) {
            store.removeScheduledMessage(s.clientMsgId)
            dispatchOptimisticMessage(
                ChatMessage(
                    id = 0L, rev = 0L,
                    clientMsgId = s.clientMsgId,
                    senderDeviceId = deviceId,
                    msgType = "text",
                    text = s.text,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
            )
        }
        if (due.isNotEmpty()) updateScheduledBar()
    }

    // ---------- Wesal AI inside the chat (local-only animated notes) ----------

    // ---------- Persistent AI companion (third party until stopped) ----------

    /**
     * The AI companion is a GROUP feature.
     *
     * In a one-to-one chat a third party that reads everything and
     * replies to everybody is not a helper — it is somebody reading a
     * private conversation without being asked. So the companion, its
     * bar, its menu entry and its automatic replies exist in groups
     * only.
     */
    private fun aiCompanionAllowed(): Boolean = room.isGroup

    /** The companion is OFF unless it is allowed here AND was turned on. */
    private fun isAiCompanionActive(): Boolean =
        aiCompanionAllowed() && store.isAiCompanionEnabled(room.roomHash)

    private fun updateAiCompanionUi() {
        if (!::b.isInitialized) return
        // A private chat never shows the companion, and a companion that
        // was left on from before is switched off for good: the saved
        // "on" state must not survive the switch to a private chat.
        if (!aiCompanionAllowed() && store.isAiCompanionEnabled(room.roomHash)) {
            store.setAiCompanionEnabled(room.roomHash, false)
            store.setAiCompanionLastHandledId(room.roomHash, 0L)
            aiCompanionPending.clear()
            aiCompanionQueuedClientIds.clear()
            aiCompanionJob?.cancel()
            aiCompanionJob = null
        }
        val enabled = isAiCompanionActive()
        b.aiCompanionBar.visibility = if (enabled) View.VISIBLE else View.GONE
        b.tvAiCompanionState.text = if (enabled) {
            "رفيق الذكاء الاصطناعي نشط في هذه المحادثة — يرد على الرسائل حتى توقفه"
        } else {
            "رفيق الذكاء الاصطناعي متوقف"
        }
        b.btnComposerAi.visibility = if (aiCompanionAllowed()) View.VISIBLE else View.GONE
        b.btnComposerAi.contentDescription = if (enabled) {
            "وصال AI — الرفيق شغّال، اضغط للسؤال أو الإيقاف من القائمة"
        } else {
            "اسأل وصال AI أو شغّل الرفيق من القائمة"
        }
    }

    private fun confirmStartAiCompanion() {
        if (!aiCompanionAllowed()) {
            Toast.makeText(this, "رفيق AI شغّال في المجموعات بس", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("تشغيل رفيق الذكاء الاصطناعي هنا؟")
            .setMessage(
                "من لحظة التشغيل، وصال AI هيبقى طرف تالت في المحادثة دي: هيقرأ الرسائل الجديدة اللي توصله هنا ويرد عليها قدام الكل، سواء جت منك أو من أي حد تاني، ويفضل شغّال لحد ما توقّفه أنت من نفس الجهاز.\n\n" +
                    "تنبيه خصوصية: أثناء التشغيل فقط، آخر رسائل من المحادثة دي هتتبعت لخدمة الذكاء عشان يقدر يرد. أول ما توقّفه ده بيقف فورًا."
            )
            .setPositiveButton("تشغيل الرفيق") { _, _ -> startAiCompanion() }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun startAiCompanion() {
        if (!aiCompanionAllowed()) return
        val handled = maxOf(
            messages.maxOfOrNull { it.id } ?: 0L,
            room.lastMessageId
        )
        store.setAiCompanionLastHandledId(room.roomHash, handled)
        store.setAiCompanionEnabled(room.roomHash, true)
        if (!store.isLiveBgEnabled()) {
            store.setLiveBgEnabled(true)
        }
        WesalApp.refreshDelivery(this)
        updateAiCompanionUi()
        dispatchOptimisticMessage(
            ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "text",
                text = "وصال AI أصبح مشاركًا في هذه المحادثة. يمكن للجميع الكتابة هنا، وسأرد حتى يوقفني المشغّل.",
                isAi = true,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
        )
        Toast.makeText(this, "تم تشغيل رفيق الذكاء الاصطناعي؛ سيرد هنا حتى توقفه", Toast.LENGTH_LONG).show()
    }

    private fun confirmStopAiCompanion() {
        if (!isAiCompanionActive()) return
        MaterialAlertDialogBuilder(this)
            .setTitle("إيقاف رفيق الذكاء الاصطناعي؟")
            .setMessage("الرفيق هيبطل يقرأ أو يرد على الرسائل الجديدة في المحادثة دي فورًا. تقدر تشغّله تاني في أي وقت من زر ⋮ أو زر الذكاء.")
            .setPositiveButton("إيقاف الرفيق") { _, _ -> stopAiCompanion() }
            .setNegativeButton("خليه شغّال", null)
            .show()
    }

    private fun stopAiCompanion() {
        store.setAiCompanionEnabled(room.roomHash, false)
        aiCompanionJob?.cancel()
        aiCompanionJob = null
        aiCompanionPending.clear()
        aiCompanionQueuedClientIds.clear()
        clearAiCompanionTyping()
        updateAiCompanionUi()
        dispatchOptimisticMessage(
            ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = UUID.randomUUID().toString(),
                senderDeviceId = deviceId,
                msgType = "text",
                text = "⏸️ تم إيقاف رفيق وصال AI — مش هيرد على الرسائل الجديدة لحد ما يتشغّل تاني.",
                isAi = true,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
        )
        Toast.makeText(this, "تم إيقاف رفيق AI ⏸️", Toast.LENGTH_SHORT).show()
    }

    private fun clearAiCompanionTyping() {
        val before = aiNotes.size
        aiNotes.removeAll { it.isTyping && it.text.isBlank() }
        if (aiNotes.size != before && ::adapter.isInitialized) renderMessages(scrollToEnd = false)
    }

    private fun queueAiCompanionReply(candidates: List<ChatMessage>) {
        if (!isAiCompanionActive()) return
        val handled = store.getAiCompanionLastHandledId(room.roomHash)
        var added = false
        for (candidate in candidates) {
            if (!AiCompanionEngine.isEligibleTrigger(candidate)) continue
            if (candidate.id > 0L && candidate.id <= handled) continue
            val key = candidate.clientMsgId.ifBlank { "id:${candidate.id}" }
            if (!aiCompanionQueuedClientIds.add(key)) continue
            aiCompanionPending.add(candidate)
            added = true
        }
        if (!added || aiCompanionBusy) return
        scheduleAiCompanionReply()
    }

    private fun scheduleAiCompanionReply() {
        if (aiCompanionBusy || aiCompanionPending.isEmpty()) return
        aiCompanionJob?.cancel()
        aiCompanionJob = lifecycleScope.launch {
            // Coalesce a quick burst into one coherent third-party reply.
            delay(1_800L)
            if (!isAiCompanionActive()) return@launch
            val triggers = aiCompanionPending.sortedBy { it.createdAtMs }
            aiCompanionPending.clear()
            aiCompanionBusy = true
            val noteId = nextAiNoteId++
            aiNotes.add(ChatRow.AiNote(noteId, "", isTyping = true, createdAtMs = System.currentTimeMillis()))
            renderMessages(scrollToEnd = isNearBottom)
            try {
                val answer = AiCompanionEngine.buildReply(
                    store = store,
                    room = room,
                    recentMessages = messages,
                    myDeviceId = deviceId
                ) { message ->
                    when {
                        message.isAi -> "وصال AI"
                        message.senderDeviceId == deviceId -> "أنا (المشغّل)"
                        room.isGroup -> adapter.groupSenderNames[message.senderDeviceId] ?: "عضو"
                        else -> room.effectiveTitle()
                    }
                }
                aiNotes.removeAll { it.noteId == noteId }
                val triggerMaxId = triggers.maxOfOrNull { it.id } ?: 0L
                if (!answer.isNullOrBlank() && isAiCompanionActive()) {
                    // The reply is an ordinary chat message: it goes out
                    // through the normal encrypted path and everybody in
                    // the conversation sees it.
                    dispatchOptimisticMessage(
                        AiCompanionEngine.buildReplyMessage(answer, deviceId)
                    )
                }
                if (triggerMaxId > 0L) {
                    store.setAiCompanionLastHandledId(room.roomHash, triggerMaxId)
                }
            } finally {
                aiNotes.removeAll { it.noteId == noteId }
                aiCompanionBusy = false
                if (aiCompanionPending.isNotEmpty() && isAiCompanionActive() &&
                    WesalApp.activeRoomHash == room.roomHash
                ) {
                    scheduleAiCompanionReply()
                } else {
                    renderMessages(scrollToEnd = false)
                }
            }
        }
    }

    /** AI button by the composer: asks with the typed text, or prompts for a question. */
    private fun onComposerAiTapped() {
        // The button is not even shown in a private chat.
        if (!aiCompanionAllowed()) return
        val typed = b.etMessage.text?.toString()?.trim().orEmpty()
        if (typed.isNotEmpty()) {
            b.etMessage.setText("")
            store.setDraft(room.roomHash, "")
            askAiInChat(typed)
            return
        }
        val input = EditText(this).apply {
            hint = "اسأل صاحبك الـ AI أي حاجة..."
            setSingleLine(false)
            maxLines = 3
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
            addView(TextView(this@ChatActivity).apply {
                text = if (isAiCompanionActive()) {
                    "الرفيق شغّال أصلًا وهيرد على الرسائل الجديدة. ده سؤال سريع منفصل، أو استخدم «إيقاف الرفيق» لو عايز توقّفه."
                } else {
                    "الرد هيظهر كرسالة جوه المحادثة — كل اللي فيها هيشوفه. أو شغّل «رفيق AI» فيفضل موجود كطرف تالت ويرد على أي حد لحد ما توقّفه."
                }
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.text_secondary))
                setPadding(0, dp(8), 0, 0)
            })
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("اسأل وصال AI")
            .setView(container)
            .setPositiveButton("اسأل") { _, _ ->
                val q = input.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) askAiInChat(q)
            }
            .setNeutralButton(
                if (isAiCompanionActive()) "إيقاف الرفيق" else "تشغيل الرفيق"
            ) { _, _ ->
                if (isAiCompanionActive()) confirmStopAiCompanion()
                else confirmStartAiCompanion()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Asks the shared in-chat AI; the answer is posted as a real message. */
    private fun askAiInChat(question: String) {
        val noteId = nextAiNoteId++
        val nowMs = System.currentTimeMillis()
        aiNotes.add(ChatRow.AiNote(noteId, "", isTyping = true, createdAtMs = nowMs))
        renderMessages(scrollToEnd = true)
        lifecycleScope.launch {
            // "ابعت له الساعة 1 إنه..." inside a chat = schedule it for real
            // (server-guaranteed), not just an AI answer.
            if (scheduleHints.any { question.contains(it) }) {
                val req = AiHelper.extractSchedule(store, question)
                if (req != null) {
                    aiNotes.removeAll { it.noteId == noteId }
                    renderMessages(scrollToEnd = false)
                    confirmInChatSchedule(req)
                    return@launch
                }
            }
            val res = AiHelper.ask(store, question)
            val answer = when (res) {
                is ApiResult.Success -> res.data
                is ApiResult.Error -> LocalAi.respond(question)
            }
            // Shared AI: the answer is posted as a real message so everyone
            // in the chat sees it and anyone can ask next (still only the
            // typed question is sent to the AI — never the chat history).
            aiNotes.removeAll { it.noteId == noteId }
            dispatchOptimisticMessage(
                ChatMessage(
                    id = 0L, rev = 0L,
                    clientMsgId = UUID.randomUUID().toString(),
                    senderDeviceId = deviceId,
                    msgType = "text",
                    text = "وصال AI رد على سؤال «${question.take(60)}»:\n$answer",
                    isAi = true,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
            )
        }
    }

    // ---------- Wesal AI (explicit, consent-based) ----------

    /** Translates one message with AI — only when the user explicitly taps it. */
    private fun translateMessageWithAi(msg: ChatMessage) {
        val toEnglish = !AiHelper.isMostlyArabic(msg.text)
        Toast.makeText(this, "جارٍ إعداد الترجمة…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            when (val res = AiHelper.ask(store, AiHelper.buildTranslatePrompt(msg.text, toEnglish))) {
                is ApiResult.Success -> {
                    MaterialAlertDialogBuilder(this@ChatActivity)
                        .setTitle("الترجمة")
                        .setMessage(res.data)
                        .setPositiveButton("نسخ") { _, _ -> copyText(res.data, "تم نسخ الترجمة ✓") }
                        .setNegativeButton("إغلاق", null)
                        .show()
                }
                is ApiResult.Error ->
                    Toast.makeText(this@ChatActivity, res.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Catch Me Up: summarizes what I missed — asks for consent before sending anything. */
    /**
     * "What did I miss?" — the summary of the recent conversation.
     *
     * Two ways, and the user picks:
     *  * on the device (default): the summary is built by the local
     *    engine — nothing leaves the phone, and it works offline;
     *  * on the server: the last 30 text messages are sent to the AI
     *    service for a better summary.
     *
     * The local option is the default because this app's promise is that
     * the message never leaves the two devices.
     */
    private fun confirmCatchMeUp() {
        MaterialAlertDialogBuilder(this)
            .setTitle("تلخيص ما فاتني")
            .setMessage(
                "فيه طريقتين:\n\n" +
                    "على جهازك: تُلخّص آخر 30 رسالة محليًا، ولا تغادر الجهاز، ويمكن استخدام هذه الطريقة دون اتصال بالإنترنت.\n" +
                    "على الخادم: تُرسل آخر 30 رسالة نصية إلى خدمة الذكاء الاصطناعي للحصول على ملخص أدق؛ ولا نخزّن الرسائل لدى الخدمة."
            )
            .setPositiveButton("لخّص على جهازك") { _, _ -> runCatchMeUp(local = true) }
            .setNeutralButton("لخّص عبر الخادم") { _, _ -> runCatchMeUp(local = false) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun runCatchMeUp(local: Boolean) {
        val readable = messages
            .filter { !it.isDeleted && (it.text.isNotBlank() || it.pollQuestion.isNotBlank()) }
            .takeLast(30)
        if (readable.isEmpty()) {
            Toast.makeText(this, "مفيش رسائل نصية تتلخص", Toast.LENGTH_SHORT).show()
            return
        }
        val transcript = readable.joinToString("\n") { m ->
            val name = when {
                m.senderDeviceId == deviceId -> "أنا"
                room.isGroup -> adapter.groupSenderNames[m.senderDeviceId] ?: "عضو"
                else -> room.effectiveTitle()
            }
            val body = if (m.pollQuestion.isNotBlank()) "استطلاع: ${m.pollQuestion} (${m.pollOptions.joinToString(" / ")})" else m.text.take(400)
            "$name: $body"
        }
        if (local) {
            // Everything stays on this device.
            Toast.makeText(this, "جارٍ تلخيص المحادثة على جهازك", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val summary = withContext(Dispatchers.Default) {
                    LocalAi.summarize(transcript, maxPoints = 5)
                }
                showCatchMeUp(summary, local = true)
            }
            return
        }
        Toast.makeText(this, "جارٍ تلخيص المحادثة عبر الخادم…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            when (val res = AiHelper.ask(store, AiHelper.buildSummaryPrompt("محادثة: ${room.effectiveTitle()}\n$transcript"))) {
                is ApiResult.Success -> showCatchMeUp(res.data, local = false)
                is ApiResult.Error ->
                    Toast.makeText(this@ChatActivity, res.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Shows the summary and says where it came from — no pretending. */
    private fun showCatchMeUp(summary: String, local: Boolean) {
        MaterialAlertDialogBuilder(this)
            .setTitle(if (local) "ملخص ما فاتك (على الجهاز)" else "ملخص ما فاتك (عبر الخادم)")
            .setMessage(summary)
            .setPositiveButton("نسخ") { _, _ -> copyText(summary, "تم نسخ الملخص ✓") }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    /** Per-chat disappearing messages: new messages vanish from both devices after the chosen period. */
    private fun showDisappearingDialog() {
        val options = arrayOf("إيقاف", "بعد ٢٤ ساعة ⏳", "بعد ٧ أيام ⏳")
        val values = intArrayOf(0, 24, 24 * 7)
        val checked = values.indexOf(room.disappearingHours).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle("⏳ رسائل ذاتية الاختفاء")
            .setSingleChoiceItems(options, checked) { dlg, which ->
                val hours = values[which]
                room = room.copy(disappearingHours = hours)
                store.updateRoom(room.roomHash) { it.copy(disappearingHours = hours) }
                dlg.dismiss()
                Toast.makeText(
                    this,
                    if (hours <= 0) "تم إيقاف الاختفاء الذاتي" else "الرسائل الجديدة هتختفي بعد ${if (hours == 24) "٢٤ ساعة" else "٧ أيام"} ⏳",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun toggleBlockPhoneUser() {
        if (!room.isPhoneDm()) return
        val isBlocking = !room.iBlocked
        val action = if (isBlocking) "حظر" else "إلغاء الحظر"
        MaterialAlertDialogBuilder(this)
            .setTitle("${if (isBlocking) "حظر" else "إلغاء حظر"} «${room.effectiveTitle()}»؟")
            .setMessage("سيتم ${if (isBlocking) "حظر" else "إلغاء حظر"} «${room.effectiveTitle()}» (${room.partnerPhoneDisplay}). ${if (isBlocking) "لن يتم استلام رسائله" else "سيتم استلام رسائله مرة أخرى"}.")
            .setPositiveButton(action) { _, _ ->
                lifecycleScope.launch {
                    val myPhoneHash = store.getMyPhoneHash()
                    val authTokenHash = store.getAuthTokenHash()
                    val targetPhoneHash = room.partnerPhoneHash
                    if (myPhoneHash.isBlank() || targetPhoneHash.isBlank()) {
                        Toast.makeText(this@ChatActivity, "تعذر العثور على بيانات الحساب", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val res = SupabaseApi.setBlock(myPhoneHash, authTokenHash, targetPhoneHash, isBlocking)
                    when (res) {
                        is ApiResult.Success -> {
                            store.updateRoom(room.roomHash) { r ->
                                r.copy(iBlocked = isBlocking)
                            }
                            room = room.copy(iBlocked = isBlocking)
                            updateHeaderText()
                            updateComposerState()
                            Toast.makeText(
                                this@ChatActivity,
                                if (isBlocking) "تم حظر جهة الاتصال" else "تم إلغاء حظر جهة الاتصال",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        is ApiResult.Error -> {
                            Toast.makeText(this@ChatActivity, "خطأ: ${res.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun updateComposerState() {
        val isBlocked = room.iBlocked || room.blockedMe
        b.composerWrapper.visibility = if (isBlocked) View.GONE else View.VISIBLE
        if (isBlocked) {
            b.tvComposerBlockedHint.visibility = View.VISIBLE
            b.tvComposerBlockedHint.text = if (room.iBlocked) "أنت حظرت هذا الاتصال" else "هذا الاتصال حظرك"
        } else {
            b.tvComposerBlockedHint.visibility = View.GONE
        }
    }

    // --- Media Viewer & Voice Playback ---

    /**
     * Does this message still have its media?
     *
     * The bytes are either in memory or in the cached media file of
     * the room — the cache keeps the pictures on the disk, so a long
     * history costs no RAM.
     */
    private fun hasMedia(msg: ChatMessage): Boolean =
        msg.mediaBase64.isNotEmpty() || msg.mediaFile.isNotBlank()

    /** The bytes of the media of a message, from wherever they are. */
    private fun mediaBytesOf(msg: ChatMessage): ByteArray? {
        if (msg.mediaBase64.isNotEmpty()) {
            return try {
                CryptoManager.decodeBase64(msg.mediaBase64)
            } catch (_: Throwable) {
                null
            }
        }
        return store.cachedMediaBytes(room.roomHash, msg.mediaFile)
    }

    private fun openImageViewer(msg: ChatMessage) {
        if (msg.mediaBase64.isEmpty() && msg.mediaFile.isBlank()) return
        lifecycleScope.launch {
            val file = withContext<File?>(Dispatchers.IO) {
                try {
                    // The picture is either in memory or in its cached
                    // media file.
                    val bytes = if (msg.mediaBase64.isNotEmpty()) {
                        CryptoManager.decodeBase64(msg.mediaBase64)
                    } else {
                        store.cachedMediaBytes(room.roomHash, msg.mediaFile) ?: ByteArray(0)
                    }
                    if (bytes.isEmpty()) {
                        null
                    } else {
                        val out = File(cacheDir, "viewer_image.jpg")
                        out.writeBytes(bytes)
                        out
                    }
                } catch (_: Throwable) {
                    null
                }
            }
            if (file == null) {
                Toast.makeText(this@ChatActivity, "تعذر فتح الصورة", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val sender = if (msg.senderDeviceId == deviceId) "أنت" else room.effectiveTitle()
            val meta = "$sender • ${TimeFormatter.formatTime(msg.createdAtMs)}"
            startActivity(
                Intent(this@ChatActivity, ImageViewerActivity::class.java)
                    .putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, file.absolutePath)
                    .putExtra(ImageViewerActivity.EXTRA_META, meta)
            )
        }
    }

    private fun toggleVoicePlayback(msg: ChatMessage) {
        AudioPlayerEngine.stopAll()
        val key = msg.clientMsgId.ifEmpty { "id_${msg.id}" }
        if (VoicePlayback.currentKey == key) {
            stopVoicePlayback()
            renderMessages(scrollToEnd = false)
            return
        }
        // Queue: every voice note in this chat, in order — when one finishes
        // the next starts on its own, even with the app in the background.
        val voiceMsgs = messages.filter {
            it.msgType == "voice" && hasMedia(it) && !it.isDeleted
        }
        val keys = voiceMsgs.map { it.clientMsgId.ifEmpty { "id_${it.id}" } }
        val byKey = voiceMsgs.associateBy { it.clientMsgId.ifEmpty { "id_${it.id}" } }
        playingClientMsgId = key
        playingProgress = 0
        playingSec = 0
        renderMessages(scrollToEnd = false)
        VoicePlayback.play(key, keys) { k ->
            val m = byKey[k] ?: return@play null
            if (m.mediaBase64.isNotEmpty()) {
                MediaHelper.writeTempAudio(this, k, m.mediaBase64, m.mediaMime)
            } else {
                // The voice note is not in memory: it waits in its
                // cached media file.
                val bytes = store.cachedMediaBytes(room.roomHash, m.mediaFile)
                if (bytes != null) {
                    MediaHelper.writeTempAudioBytes(this, k, bytes, m.mediaMime)
                } else {
                    null
                }
            }
        }
        VoicePlayback.setSpeed(voiceSpeedValues[store.getVoiceSpeedIndex()])
        startPlaybackTick()
    }

    private fun startPlaybackTick() {
        playbackTickJob?.cancel()
        playbackTickJob = lifecycleScope.launch {
            var lastKey: String? = null
            while (isActive && VoicePlayback.currentKey != null) {
                val key = VoicePlayback.currentKey
                if (key != playingClientMsgId) {
                    playingClientMsgId = key
                    playingProgress = 0
                    playingSec = 0
                }
                val dur = VoicePlayback.durationMs().coerceAtLeast(1)
                val pos = VoicePlayback.positionMs()
                playingProgress = ((pos * 100L) / dur).toInt().coerceIn(0, 100)
                playingSec = pos / 1000
                // Perf: rebind only the playing row (and the previous one when
                // the track changes) instead of rebuilding the whole list.
                adapter.livePlayingKey = VoicePlayback.currentKey
                adapter.liveProgress = playingProgress
                adapter.livePosSec = playingSec
                refreshPlayingRow(lastKey, key)
                lastKey = key
                delay(220L)
            }
            adapter.livePlayingKey = null
            lastKey = null
            playingClientMsgId = null
            playingProgress = 0
            playingSec = 0
            renderMessages(scrollToEnd = false)
        }
    }

    private fun refreshPlayingRow(prevKey: String?, newKey: String?) {
        val list = adapter.currentList
        for (k in listOf(prevKey, newKey)) {
            if (k.isNullOrBlank()) continue
            val pos = list.indexOfFirst { it is ChatRow.Msg && it.message.clientMsgId == k }
            if (pos >= 0) adapter.notifyItemChanged(pos)
        }
    }

    // --- Voice playback speed (1× / 1.5× / 2×, one tap cycles) ---

    private val voiceSpeedValues = floatArrayOf(1.0f, 1.5f, 2.0f)

    private fun voiceSpeedLabel(): String = when (store.getVoiceSpeedIndex()) {
        1 -> "1.5×"
        2 -> "2×"
        else -> "1×"
    }

    private fun applyVoiceSpeed() {
        VoicePlayback.setSpeed(voiceSpeedValues[store.getVoiceSpeedIndex()])
    }

    private fun cycleVoiceSpeed(msg: ChatMessage) {
        val next = (store.getVoiceSpeedIndex() + 1) % voiceSpeedValues.size
        store.setVoiceSpeedIndex(next)
        adapter.voiceSpeedLabel = voiceSpeedLabel()
        val playingKey = msg.clientMsgId.ifEmpty { "id_${msg.id}" }
        if (playingClientMsgId == playingKey) applyVoiceSpeed()
        Toast.makeText(this, "⏩ سرعة تشغيل الصوت: ${voiceSpeedLabel()}", Toast.LENGTH_SHORT).show()
        renderMessages(scrollToEnd = false)
    }

    private fun stopVoicePlayback() {
        playbackTickJob?.cancel()
        playbackTickJob = null
        adapter.livePlayingKey = null
        VoicePlayback.stop()
        playingClientMsgId = null
        playingProgress = 0
        playingSec = 0
    }

    // --- Helpers ---

    private var groupAdminsOnly: Boolean = false
    private var myGroupRole: String = "member"

    /** When a group is admins-only, regular members get a read-only composer. */
    private fun applyAdminsOnlyGate() {
        if (!room.isGroup) return
        val blocked = groupAdminsOnly && myGroupRole == "member"
        b.etMessage.isEnabled = !blocked
        b.btnSendOrMic.isEnabled = !blocked
        b.btnAttachImage.isEnabled = !blocked
        if (blocked) {
            b.etMessage.hint = "المشرفون فقط يمكنهم الكتابة في هذه المجموعة"
        }
    }

    private fun showGroupMembersManager() {
        val mine = groupMembers.firstOrNull { it.accountId == deviceId }
        val iAmAdmin = mine?.isAdminLike == true
        val labels = groupMembers.map { m ->
            val badge = when (m.role) {
                "owner" -> "المالك"
                "admin" -> "مشرف"
                else -> "عضو"
            } + if (m.muted) " • مكتوم" else ""
            "${m.displayName.ifBlank { "عضو" }} — $badge"
        }.toTypedArray()
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("أعضاء المجموعة (${groupMembers.size})")
            .setItems(labels) { _, which ->
                val target = groupMembers.getOrNull(which) ?: return@setItems
                if (!iAmAdmin || target.role == "owner" || target.accountId == deviceId) return@setItems
                val actions = arrayOf(
                    if (target.role == "admin") "إلغاء الإشراف" else "ترقية إلى مشرف",
                    if (target.muted) "إلغاء الكتم" else "كتم لمدة 24 ساعة",
                    "إزالة من المجموعة"
                )
                MaterialAlertDialogBuilder(this)
                    .setTitle(target.displayName)
                    .setItems(actions) { _, a ->
                        val action = when (a) {
                            0 -> if (target.role == "admin") "demote" else "promote"
                            1 -> if (target.muted) "unmute" else "mute"
                            else -> "kick"
                        }
                        lifecycleScope.launch {
                            val res = SupabaseApi.groupAdminAction(
                                store.getMyPhoneHash(), store.getAuthTokenHash(), room.roomHash, target.accountId, action
                            )
                            if (res is ApiResult.Success && res.data) {
                                val confirmation = when (action) {
                                    "promote" -> "تمت ترقية العضو إلى مشرف"
                                    "demote" -> "تم إلغاء إشراف العضو"
                                    "mute" -> "تم كتم العضو"
                                    "unmute" -> "تم إلغاء كتم العضو"
                                    else -> "تمت إزالة العضو من المجموعة"
                                }
                                Toast.makeText(this@ChatActivity, confirmation, Toast.LENGTH_SHORT).show()
                                loadGroupMembers()
                            } else {
                                Toast.makeText(this@ChatActivity, "تعذر تنفيذ الإجراء", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            .setNegativeButton("إغلاق", null)
        if (iAmAdmin) {
            builder.setNeutralButton(if (groupAdminsOnly) "السماح للجميع بالكتابة" else "قصر الكتابة على المشرفين") { _, _ ->
                lifecycleScope.launch {
                    val res = SupabaseApi.setGroupAdminsOnly(
                        store.getMyPhoneHash(), store.getAuthTokenHash(), room.roomHash, !groupAdminsOnly
                    )
                    if (res is ApiResult.Success) {
                        groupAdminsOnly = res.data
                        applyAdminsOnlyGate()
                        Toast.makeText(
                            this@ChatActivity,
                            if (groupAdminsOnly) "أصبح بإمكان المشرفين فقط الكتابة" else "أصبح بإمكان الجميع الكتابة",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(this@ChatActivity, "تعذر تغيير الإعداد", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        builder.show()
    }

    private var groupPhotoTargetRoom: String = ""

    private val groupPhotoPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val target = groupPhotoTargetRoom
        if (uri != null && target.isNotBlank()) {
            groupPhotoCropLauncher.launch(
                Intent(this, CropActivity::class.java)
                    .putExtra(CropActivity.EXTRA_URI, uri.toString())
                    .putExtra(CropActivity.EXTRA_ASPECT, 1f)
            )
        }
    }

    /** Crop completion is encoded and uploaded using the existing account-authenticated group-avatar RPC. */
    private val groupPhotoCropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(CropActivity.EXTRA_RESULT_PATH)
        val target = groupPhotoTargetRoom
        if (result.resultCode != RESULT_OK || path.isNullOrBlank() || target.isBlank()) return@registerForActivityResult
        lifecycleScope.launch {
            val file = java.io.File(path)
            val b64 = withContext(Dispatchers.IO) {
                try {
                    val bytes = AvatarImageEncoder.encode(contentResolver, android.net.Uri.fromFile(file))
                    bytes?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
                } catch (_: Throwable) {
                    null
                } finally {
                    file.delete()
                }
            }
            if (b64.isNullOrBlank()) {
                Toast.makeText(this@ChatActivity, "تعذر تجهيز الصورة المقصوصة", Toast.LENGTH_SHORT).show()
                return@launch
            }
            when (val res = SupabaseApi.setGroupAvatar(
                store.getMyPhoneHash(), store.getAuthTokenHash(), deviceId, target, b64
            )) {
                is ApiResult.Success -> {
                    store.putAvatarEntry("g:" + target, res.data, b64)
                    updateHeaderText()
                    Toast.makeText(this@ChatActivity, "تم تحديث صورة المجموعة", Toast.LENGTH_SHORT).show()
                }
                is ApiResult.Error -> Toast.makeText(this@ChatActivity, "تعذر رفع الصورة — اتأكد من الإنترنت", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ------- per-chat theme (wallpaper + bubble colors) -------

    private val bubblePresets = listOf(
        "violet" to (0xFF7C3AED.toInt() to 0xFFC026D3.toInt()),
        "whatsapp" to (0xFF075E54.toInt() to 0xFF128C7E.toInt()),
        "ocean" to (0xFF2563EB.toInt() to 0xFF06B6D4.toInt()),
        "rose" to (0xFFE11D48.toInt() to 0xFFF59E0B.toInt()),
        "mono" to (0xFF334155.toInt() to 0xFF64748B.toInt())
    )

    private val wallpaperPresets = listOf(
        "default" to null,
        "lavender" to (0xFFEDE9FE.toInt() to 0xFFFDF4FF.toInt()),
        "mint" to (0xFFD1FAE5.toInt() to 0xFFECFDF5.toInt()),
        "sunset" to (0xFFFFE4E6.toInt() to 0xFFFFF7ED.toInt()),
        "night" to (0xFF1E1B4B.toInt() to 0xFF0F172A.toInt())
    )

    private fun applyChatTheme() {
        val (bg, bubble) = store.getChatTheme(room.roomHash)
        adapter.outBubbleColors = bubblePresets.firstOrNull { it.first == bubble }?.second
            ?: WesalTheme.current(store).let { it.bubbleStart to it.bubbleEnd }
        when {
            bg == "photo" && store.chatBgFile(room.roomHash).exists() -> {
                val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(store.chatBgFile(room.roomHash).absolutePath) }.getOrNull()
                if (bmp != null) {
                    b.rvMessages.background = android.graphics.drawable.BitmapDrawable(resources, bmp)
                }
            }
            bg == "default" -> b.rvMessages.background = null
            else -> {
                val colors = wallpaperPresets.firstOrNull { it.first == bg }?.second
                if (colors != null) {
                    b.rvMessages.background = android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(colors.first, colors.second)
                    )
                }
            }
        }
    }

    private fun showChatThemeSheet() {
        val sheet = BottomSheetDialog(this)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val (curBg, curBubble) = store.getChatTheme(room.roomHash)
        var selBg = curBg
        var selBubble = curBubble
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(22))
        }
        fun title(text: String) = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.text_primary))
            setPadding(0, dp(12), 0, dp(8))
        }
        fun swatch(colors: Pair<Int, Int>?, label: String, selected: Boolean, onClick: () -> Unit): View {
            val v = View(this@ChatActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(10) }
                background = if (colors == null) {
                    android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(ContextCompat.getColor(this@ChatActivity, R.color.bg_app))
                        setStroke(dp(2), ContextCompat.getColor(this@ChatActivity, R.color.divider))
                    }
                } else {
                    android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        intArrayOf(colors.first, colors.second)
                    ).apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        if (selected) setStroke(dp(3), ContextCompat.getColor(this@ChatActivity, R.color.accent_pink))
                    }
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val col = LinearLayout(this@ChatActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                isSelected = selected
                contentDescription = "$label${if (selected) ", محدد" else ""}"
                setOnClickListener { onClick() }
                addView(v)
                addView(TextView(this@ChatActivity).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    text = label
                    textSize = 10.5f
                    setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.text_secondary))
                })
            }
            return col
        }
        root.addView(title("خلفية المحادثة"))
        val bgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bgLabels = mapOf("default" to "افتراضي", "lavender" to "بنفسجي", "mint" to "نعناعي", "sunset" to "غروب", "night" to "ليلي")
        for ((id, colors) in wallpaperPresets) {
            bgRow.addView(swatch(colors, bgLabels[id] ?: id, selBg == id) {
                selBg = id
                store.setChatTheme(room.roomHash, selBg, selBubble)
                applyChatTheme()
                sheet.dismiss()
                showChatThemeSheet()
            })
        }
        root.addView(bgRow)
        root.addView(MaterialButton(this).apply {
            text = "اختيار صورة من المعرض كخلفية"
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) }
            setOnClickListener {
                sheet.dismiss()
                chatBgPicker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        })
        root.addView(title("لون فقاعاتي"))
        val bubbleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bubbleLabels = mapOf("violet" to "وصال", "whatsapp" to "أخضر", "ocean" to "محيط", "rose" to "وردي", "mono" to "رصاصي")
        for ((id, colors) in bubblePresets) {
            bubbleRow.addView(swatch(colors, bubbleLabels[id] ?: id, selBubble == id) {
                selBubble = id
                store.setChatTheme(room.roomHash, selBg, selBubble)
                applyChatTheme()
                adapter.notifyDataSetChanged()
                sheet.dismiss()
                showChatThemeSheet()
            })
        }
        root.addView(bubbleRow)
        sheet.setContentView(root)
        Motion.pressAll(root)
        sheet.show()
    }

    private val chatBgPicker = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val bmp = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: return@runCatching false
                        val maxSide = 1080
                        val scale = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height).coerceAtLeast(1))
                        val scaled = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
                        store.chatBgFile(room.roomHash).outputStream().use { out -> scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, out) }
                        true
                    }.getOrDefault(false)
                }
                if (ok) {
                    val (_, bubble) = store.getChatTheme(room.roomHash)
                    store.setChatTheme(room.roomHash, "photo", bubble)
                    applyChatTheme()
                    Toast.makeText(this@ChatActivity, "تم تعيين الخلفية", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@ChatActivity, "تعذر قراءة الصورة", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ------- per-chat lock -------

    private fun toggleChatLock() {
        val locked = store.isChatLocked(room.roomHash)
        if (locked) {
            // The chat lock has its OWN key — it is not the key of the
            // app lock.
            ChatLockManager.unlockChat(
                activity = this,
                store = store,
                roomHash = room.roomHash,
                onUnlocked = {
                    store.setChatLocked(room.roomHash, false)
                    Toast.makeText(this, "تم إلغاء قفل المحادثة", Toast.LENGTH_SHORT).show()
                    refreshLockedChatUi()
                },
                onFail = { }
            )
        } else {
            ChatLockManager.lockChat(
                activity = this,
                store = store,
                roomHash = room.roomHash
            ) {
                Toast.makeText(this, "تم قفل المحادثة", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    /** Hides the content of the chat while it is locked. */
    private fun refreshLockedChatUi() {
        val locked = store.isChatLocked(room.roomHash)
        if (locked) {
            messages.clear()
            renderMessages(scrollToEnd = false)
            b.rvMessages.visibility = android.view.View.GONE
            b.emptyChatHint.visibility = android.view.View.GONE
        } else {
            b.rvMessages.visibility = android.view.View.VISIBLE
            val cached = store.loadCachedMessages(room.roomHash)
            if (cached.isNotEmpty()) {
                messages.clear()
                messages.addAll(cached)
            }
            renderMessages(scrollToEnd = false)
        }
    }

    private fun enforceChatLock() {
        if (!store.isChatLocked(room.roomHash)) return
        if (store.unlockedSessionChats.contains(room.roomHash)) return
        // The chat lock has its own key: a number code or a pattern.
        // It is NOT the app lock.
        if (!store.isChatLockCredentialSet()) {
            // A chat that was locked before the key existed: the key is
            // created now, and the chat opens with it.
            ChatLockManager.askKind(
                activity = this,
                title = "اختر مفتاح قفل المحادثات",
                onPin = {
                    ChatLockManager.askNewPin(this, store, "رقم قفل المحادثات") {
                        store.unlockedSessionChats.add(room.roomHash)
                        refreshLockedChatUi()
                    }
                },
                onPattern = {
                    ChatLockManager.askNewPattern(this, store) {
                        store.unlockedSessionChats.add(room.roomHash)
                        refreshLockedChatUi()
                    }
                }
            )
            return
        }
        ChatLockManager.askKey(
            activity = this,
            store = store,
            title = "محادثة مقفلة",
            message = "المحادثة دي مقفلة. ارسم نمطك أو اكتب رقمك السري عشان تفتحها.",
            onOk = {
                store.unlockedSessionChats.add(room.roomHash)
                refreshLockedChatUi()
            },
            onFail = { finish() }
        )
    }

    // ------- starred messages -------

    private fun toggleStar(msg: ChatMessage) {
        val now = !store.isStarred(room.roomHash, msg.clientMsgId)
        store.setStarred(room.roomHash, msg.clientMsgId, now)
        adapter.starredIds = store.getStarredIds(room.roomHash)
        adapter.notifyDataSetChanged()
        Toast.makeText(this, if (now) "اتضافت للمفضلة ⭐" else "اتشالت من المفضلة", Toast.LENGTH_SHORT).show()
    }

    private fun showStarredMessages() {
        val ids = store.getStarredIds(room.roomHash)
        val starred = messages.filter { ids.contains(it.clientMsgId) && !it.isDeleted }
        if (starred.isEmpty()) {
            Toast.makeText(this, "مفيش رسائل مفضلة لسه — ضغطة طويلة على أي رسالة ⭐", Toast.LENGTH_LONG).show()
            return
        }
        val labels = starred.map { m ->
            val body = when {
                m.text.isNotBlank() -> m.text.replace("\n", " ").take(70)
                m.msgType == "voice" -> "🎤 رسالة صوتية"
                m.msgType == "image" -> "📷 صورة"
                m.msgType == "file" -> "📎 ${m.fileName.ifBlank { "ملف" }}"
        
                else -> "رسالة"
            }
            (if (m.senderDeviceId == deviceId) "أنت: " else "") + body
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("⭐ الرسائل المفضلة (${starred.size})")
            .setItems(labels) { _, which ->
                val target = starred[which]
                val idx = messages.indexOf(target)
                if (idx >= 0) b.rvMessages.smoothScrollToPosition(idx)
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    // ------- forward (WhatsApp-style, to any chat) -------

    /**
     * Sends a chat voice note to another person.
     *
     * The clip is picked out of THIS room — from memory, or from the
     * cached media file when the message is old — and then sealed with
     * the key of the OTHER chat, so only the two of them can open it.
     */
    private fun forwardAudioToPerson(msg: ChatMessage) {
        if (!ChatAudioForward.isForwardable(msg)) {
            Toast.makeText(this, "مفيش صوت في الرسالة دي", Toast.LENGTH_SHORT).show()
            return
        }
        // The format is written down: the user may want to replace the
        // clip with their own recording.
        MaterialAlertDialogBuilder(this)
            .setTitle("إلى من تريد إرسال التسجيل الصوتي؟")
            .setMessage(
                "الصوت المرسل بصيغة: ${VoiceFormat.short()}\n\n" +
                    "لإرسال تسجيلك، اختر «ملف» ثم أرسل الملف مباشرة."
            )
            .setPositiveButton("تمام") { _, _ -> pickAudioTarget(msg) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** The picker of the person the clip goes to. */
    private fun pickAudioTarget(msg: ChatMessage) {
        PeoplePicker.pick(this, "إلى من تريد إرسال التسجيل الصوتي؟") { user ->
            lifecycleScope.launch {
                val base64 = withContext(Dispatchers.IO) {
                    val cached = if (msg.mediaBase64.isEmpty()) {
                        store.cachedMediaBytes(room.roomHash, msg.mediaFile)
                    } else null
                    ChatAudioForward.base64Of(msg, cached)
                }
                if (base64.isEmpty()) {
                    Toast.makeText(
                        this@ChatActivity,
                        "تعذر قراءة الصوت — اتأكد إن الرسالة اتحمّلت بالكامل",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                val roomHash = DmLauncher.ensureDmRoom(store, user, user.displayName)
                if (roomHash == null) {
                    Toast.makeText(
                        this@ChatActivity,
                        "تعذر فتح المحادثة — اتأكد من الإنترنت",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                val target = store.getRooms().firstOrNull { it.roomHash == roomHash }
                if (target == null) {
                    Toast.makeText(
                        this@ChatActivity,
                        "تعذر فتح المحادثة — اتأكد من الإنترنت",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
                val forwarded = ChatAudioForward.forwardedMessage(
                    clientMsgId = UUID.randomUUID().toString(),
                    senderDeviceId = deviceId,
                    source = msg,
                    mediaBase64 = base64
                )
                val encrypted = withContext(Dispatchers.Default) {
                    val key = CryptoManager.deriveAesKey(target.normalizedSecret, target.roomHash)
                    CryptoManager.encryptString(forwarded.toPayloadJson(), key)
                }
                when (SupabaseApi.sendMessage(
                    target.roomHash,
                    deviceId,
                    forwarded.clientMsgId,
                    forwarded.msgType,
                    encrypted,
                    phoneHash = store.getMyPhoneHash(),
                    authTokenHash = store.getAuthTokenHash()
                )) {
                    is ApiResult.Success -> Toast.makeText(
                        this@ChatActivity,
                        "تم إرسال التسجيل الصوتي إلى «${user.displayName.ifBlank { "صديق" }}»",
                        Toast.LENGTH_SHORT
                    ).show()
                    is ApiResult.Error -> Toast.makeText(
                        this@ChatActivity,
                        "تعذر إرسال الصوت — ممكن مفيش نت",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private fun showForwardSheet(msg: ChatMessage) {
        val targets = store.getRooms()
            .filter { it.roomHash != room.roomHash }
            .sortedByDescending { maxOf(it.lastMessageAt, it.createdAt) }
        if (targets.isEmpty()) {
            Toast.makeText(this, "مفيش محادثات تانية توجّه لها", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = targets.map { t ->
            val custom = if (!t.isGroup) store.getCustomName(t.partnerPhoneHash) else ""
            (if (t.isGroup) "👥 " else "👤 ") + custom.ifBlank { t.effectiveTitle() }
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("↪️ إعادة توجيه إلى...")
            .setItems(labels) { _, which -> forwardMessage(msg, targets[which]) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun forwardMessage(msg: ChatMessage, target: SavedRoom) {
        lifecycleScope.launch {
            val forwardedClientId = UUID.randomUUID().toString()
            var forwardedFilePath = ""
            var forwardedFileSize = 0L
            if (msg.msgType == "file") {
                // A file blob is encrypted with the source room's key, so a
                // forward must decrypt it here and re-encrypt/upload it under
                // the target room's key — never reuse the source reference.
                val prepared = withContext(Dispatchers.IO) {
                    val safeName = msg.fileName.ifBlank { "wesal-file" }
                        .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
                        .take(120)
                    val plain = File(
                        File(cacheDir, "opened_files"),
                        "${room.roomHash.take(12)}_${msg.clientMsgId}_$safeName"
                    )
                    val plainReady = (plain.isFile && plain.length() > 0L) || run {
                        val encrypted = File(cacheDir, "opened_files/${msg.clientMsgId}.enc")
                        val ok = msg.filePath.isNotBlank() &&
                            FileStorage.downloadEncryptedFile(msg.filePath, encrypted, store.getMyPhoneHash(), store.getAuthTokenHash()) &&
                            FileStorage.decryptToFile(encrypted, plain, getOrDeriveKey())
                        encrypted.delete()
                        ok
                    }
                    if (!plainReady) return@withContext false
                    val targetKey = CryptoManager.deriveAesKey(target.normalizedSecret, target.roomHash)
                    val targetPath = FileStorage.storagePath(target.roomHash, forwardedClientId)
                    val encryptedTarget = File(cacheDir, "file_uploads/${forwardedClientId}.enc")
                    try {
                        encryptedTarget.parentFile?.mkdirs()
                        val count = plain.inputStream().use { input ->
                            encryptedTarget.outputStream().use { output ->
                                CryptoManager.encryptStream(input, output, targetKey, FileStorage.MAX_FILE_BYTES)
                            }
                        }
                        forwardedFileSize = count
                        forwardedFilePath = targetPath
                        FileStorage.uploadEncryptedFile(targetPath, encryptedTarget, store.getMyPhoneHash(), store.getAuthTokenHash())
                    } catch (_: Throwable) {
                        false
                    } finally {
                        encryptedTarget.delete()
                    }
                }
                if (!prepared) {
                    Toast.makeText(
                        this@ChatActivity,
                        "تعذرت إعادة توجيه الملف — جرّب تفتحه الأول عشان يتنزّل، وبعدين وجّهه",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }
            }
            val forwarded = ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = forwardedClientId,
                senderDeviceId = deviceId,
                msgType = msg.msgType,
                text = msg.text,
                mediaBase64 = msg.mediaBase64,
                mediaMime = msg.mediaMime,
                fileName = if (msg.msgType == "file") msg.fileName else "",
                filePath = forwardedFilePath,
                fileSize = forwardedFileSize,
                durationSec = msg.durationSec,
                forwarded = true,
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENDING
            )
            val encrypted = withContext(Dispatchers.Default) {
                val key = CryptoManager.deriveAesKey(target.normalizedSecret, target.roomHash)
                CryptoManager.encryptString(forwarded.toPayloadJson(), key)
            }
            when (SupabaseApi.sendMessage(
                target.roomHash, deviceId, forwarded.clientMsgId, forwarded.msgType, encrypted,
                phoneHash = store.getMyPhoneHash(), authTokenHash = store.getAuthTokenHash()
            )) {
                is ApiResult.Success -> Toast.makeText(
                    this@ChatActivity,
                    "تمت إعادة التوجيه إلى «${target.effectiveTitle()}» ↪️",
                    Toast.LENGTH_SHORT
                ).show()
                is ApiResult.Error -> Toast.makeText(
                    this@ChatActivity,
                    "تعذرت إعادة التوجيه — ممكن الجروب للمشرفين فقط أو مفيش نت",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // ------- screenshot detection (privacy heads-up to the partner) -------

    private var lastScreenshotEventMs: Long = 0L
    private var screenshotCallback: Any? = null
    private var screenshotObserver: android.database.ContentObserver? = null
    private var lastSeenScreenshotKey: String = ""

    private fun onScreenshotDetected() {
        val now = System.currentTimeMillis()
        if (now - lastScreenshotEventMs < 10_000L) return
        lastScreenshotEventMs = now
        Toast.makeText(this, "التقطت لقطة شاشة — سيصل تنبيه إلى الطرف الآخر", Toast.LENGTH_SHORT).show()
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = UUID.randomUUID().toString(),
            senderDeviceId = deviceId,
            msgType = "text",
            systemEvent = "screenshot",
            createdAtMs = now,
            sendState = SendState.SENDING
        )
        dispatchOptimisticMessage(msg)
    }

    private fun registerScreenshotWatch() {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                val cb = object : android.app.Activity.ScreenCaptureCallback {
                    override fun onScreenCaptured() = onScreenshotDetected()
                }
                registerScreenCaptureCallback(mainExecutor, cb)
                screenshotCallback = cb
            } catch (_: Throwable) {
            }
        } else {
            try {
                val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean, uri: android.net.Uri?) {
                        super.onChange(selfChange, uri)
                        checkLatestScreenshot()
                    }
                }
                contentResolver.registerContentObserver(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer
                )
                screenshotObserver = observer
            } catch (_: Throwable) {
            }
        }
    }

    private fun checkLatestScreenshot() {
        try {
            val uri = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                android.provider.MediaStore.Images.Media._ID,
                android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                android.provider.MediaStore.Images.Media.DATE_ADDED
            )
            contentResolver.query(uri, projection, null, null, "${android.provider.MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(1).orEmpty()
                    val addedSec = cursor.getLong(2)
                    val key = cursor.getLong(0).toString() + ":" + name
                    val fresh = System.currentTimeMillis() / 1000 - addedSec <= 8
                    if (fresh && name.contains("screenshot", ignoreCase = true) && key != lastSeenScreenshotKey) {
                        lastSeenScreenshotKey = key
                        onScreenshotDetected()
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun unregisterScreenshotWatch() {
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            try {
                (screenshotCallback as? android.app.Activity.ScreenCaptureCallback)?.let {
                    unregisterScreenCaptureCallback(it)
                }
            } catch (_: Throwable) {
            }
            screenshotCallback = null
        }
        screenshotObserver?.let {
            try { contentResolver.unregisterContentObserver(it) } catch (_: Throwable) {}
        }
        screenshotObserver = null
    }

    private fun showBigProfile() {
        val pb = DialogProfileBinding.inflate(layoutInflater)
        pb.tvProfileAvatar.text = if (room.isGroup) "م" else room.avatarLetter()
        UiKit.avatarGradient(pb.tvProfileAvatar, room.roomHash)
        val profileBmp = when {
            room.isGroup -> store.avatarBitmap("g:" + room.roomHash)
            room.partnerPhoneHash.isNotBlank() -> store.avatarBitmap(room.partnerPhoneHash)
            else -> null
        }
        if (profileBmp != null) {
            pb.imgProfileAvatar.setImageBitmap(profileBmp)
            pb.imgProfileAvatar.visibility = View.VISIBLE
        } else {
            pb.imgProfileAvatar.visibility = View.GONE
        }
        pb.tvProfileName.text = room.effectiveTitle()
        pb.tvProfileSub.text = when {
            room.isGroup -> "مجموعة · ${if (room.groupMemberCount > 0) room.groupMemberCount else groupMembers.size} عضو"
            room.partnerPhoneDisplay.isNotBlank() -> CryptoManager.formatPhonePretty(room.partnerPhoneDisplay)
            else -> "محادثة خاصة"
        }
        pb.tvProfileMeta.text = buildString {
            if (room.isGroup && groupMembers.isNotEmpty()) {
                append(groupMembers.joinToString(" • ") { it.displayName }).append("\n\n")
            }
            if (!room.isGroup && room.partnerAbout.isNotBlank()) {
                append(room.partnerAbout).append("\n\n")
            }
            if (!room.isGroup) {
                append(presenceInfoLine()).append("\n\n")
            }
            if (store.isMoodEnabled()) {
                append(moodInfoLine()).append("\n")
            }
            append("مشفّرة طرفًا لطرف (ECDH P-256 + AES-256-GCM)\nالمفاتيح محفوظة على الأجهزة فقط، ولا يستطيع الخادم قراءة الرسائل")
            if (screenCaptureBlocked) {
                append("\nالمحادثة محمية من لقطات الشاشة والتسجيل")
            }
            if (room.iBlocked) append("\n\nأنت حظرت جهة الاتصال هذه")
            if (room.blockedMe) append("\n\nجهة الاتصال هذه حظرتك")
            if (room.isGroup) {
                append("\n\nيمكن للمشرفين تغيير صورة المجموعة. اضغط هنا لإدارة الأعضاء.")
            }
        }
        val dlg = MaterialAlertDialogBuilder(this).setView(pb.root).create()
        // The chat window already blocks screen capture (when the setting
        // is on); the dialog gets its own flag so it is protected even if
        // the chat setting is off — and the chat flag is NOT cleared on
        // dismiss, otherwise the protection would vanish with the dialog.
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dlg.setOnShowListener {
            dlg.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        }
        dlg.setOnDismissListener {
            // Restore the chat window to the state the setting asks for.
            if (screenCaptureBlocked) {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        pb.btnProfileClose.setOnClickListener { dlg.dismiss() }
        if (room.isGroup) {
            pb.tvProfileMeta.setOnClickListener {
                dlg.dismiss()
                showGroupMembersManager()
            }
            val pick = View.OnClickListener {
                if (myGroupRole == "member") {
                    // Changing the group photo is an admin power now
                    if (profileBmp != null) {
                        dlg.dismiss()
                        openSecureProfilePhoto(profileBmp, room.effectiveTitle(), "👥 صورة الجروب")
                    } else {
                        Toast.makeText(this@ChatActivity, "يمكن لمشرفي المجموعة فقط تغيير صورتها", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    groupPhotoTargetRoom = room.roomHash
                    groupPhotoPicker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                    dlg.dismiss()
                }
            }
            pb.imgProfileAvatar.setOnClickListener(pick)
            pb.tvProfileAvatar.setOnClickListener(pick)
            // Long-press the group photo to view it big (in the secure viewer)
            val viewBig = View.OnLongClickListener {
                if (profileBmp != null) {
                    dlg.dismiss()
                    openSecureProfilePhoto(profileBmp, room.effectiveTitle(), "👥 صورة الجروب")
                }
                true
            }
            pb.imgProfileAvatar.setOnLongClickListener(viewBig)
            pb.tvProfileAvatar.setOnLongClickListener(viewBig)
            pb.tvProfileMeta.append("\nاضغط مطولًا على الصورة لعرضها مكبّرة")
        } else {
            pb.tvProfileMeta.append("\n\nاضغط على الصورة لعرضها مكبّرة. تظل الشاشة محمية من لقطات الشاشة.")
            val viewBig = View.OnClickListener {
                if (profileBmp != null) {
                    dlg.dismiss()
                    openSecureProfilePhoto(
                        profileBmp,
                        room.effectiveTitle(),
                        pb.tvProfileSub.text.toString()
                    )
                }
            }
            pb.imgProfileAvatar.setOnClickListener(viewBig)
            pb.tvProfileAvatar.setOnClickListener(viewBig)
        }
        dlg.show()
        Motion.adorn(dlg)
    }

    /** Opens a profile/group photo in the screenshot-proof full-screen viewer. */
    private fun openSecureProfilePhoto(bmp: android.graphics.Bitmap, name: String, sub: String) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                try {
                    val f = File(cacheDir, "profile_view.jpg")
                    f.outputStream().use { out -> bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out) }
                    f
                } catch (_: Throwable) {
                    null
                }
            } ?: return@launch
            startActivity(
                Intent(this@ChatActivity, ProfilePhotoActivity::class.java)
                    .putExtra(ProfilePhotoActivity.EXTRA_PATH, file.absolutePath)
                    .putExtra(ProfilePhotoActivity.EXTRA_NAME, name)
                    .putExtra(ProfilePhotoActivity.EXTRA_SUB, sub)
                    .putExtra(ProfilePhotoActivity.EXTRA_MINE, false)
            )
        }
    }

    /**
     * Opens this contact's status feed from the chat.
     *
     * The same viewer as the home feed, so the song of a status plays
     * the same way here. If the feed was not loaded yet, it is fetched
     * once and then opened.
     */
    private fun openPartnerStatus() {
        if (room.isGroup) return
        val hash = room.partnerPhoneHash
        if (hash.isBlank()) return
        val known = StatusRepository.ownerByHash(hash)
        if (known != null && known.items.isNotEmpty()) {
            startActivity(
                Intent(this, StatusViewerActivity::class.java)
                    .putExtra(StatusViewerActivity.EXTRA_OWNER_HASH, hash)
            )
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
            return
        }
        Toast.makeText(this, "جاري تحميل الحالات... ⏳", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val refreshed = StatusRepository.refresh(store)
            StatusRepository.owners = refreshed.owners
            val owner = refreshed.owners.firstOrNull { it.ownerHash == hash }
            if (owner == null || owner.items.isEmpty()) {
                Toast.makeText(this@ChatActivity, "مفيش حالات عنده دلوقتي", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(this@ChatActivity, StatusViewerActivity::class.java)
                        .putExtra(StatusViewerActivity.EXTRA_OWNER_HASH, hash)
                )
                overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
            }
        }
    }

    private fun showShareCodeDialog() {
        if (room.isGroup || room.isPhoneDm()) {
            showBigProfile()
            return
        }
        if (room.isPhoneDm()) {
            val sb = StringBuilder()
            sb.append("👤 ").append(room.effectiveTitle()).append("\n\n")
            if (room.partnerPhoneDisplay.isNotBlank()) {
                sb.append("📞 ").append(CryptoManager.formatPhonePretty(room.partnerPhoneDisplay)).append("\n")
            }
            if (room.partnerAbout.isNotBlank()) {
                sb.append("💬 ").append(room.partnerAbout).append("\n")
            }
            sb.append("\n🔒 محادثة خاصة ومشفّرة طرف لطرف\n")
            sb.append("• تبادل المفاتيح: ECDH P-256\n")
            sb.append("• التشفير: AES-256-GCM\n")
            if (room.iBlocked) {
                sb.append("\n⚠️ أنت حظرت هذا الاتصال")
            }
            if (room.blockedMe) {
                sb.append("\n⚠️ هذا الاتصال حظرك")
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("معلومات الاتصال")
                .setMessage(sb.toString())
                .setPositiveButton("تمام", null)
                .show()
            return
        }
        if (room.isAutoPaired()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("محادثة خاصة ومشفّرة")
                .setMessage(
                    "مربوطة تلقائياً ومقفولة على جهازك وجهاز «${room.effectiveTitle()}» فقط.\n\n" +
                        presenceInfoLine() + "\n\n" +
                        "• تبادل المفاتيح: ECDH P-256\n" +
                        "• التشفير: AES-256-GCM (طرف لطرف)\n" +
                        "• بصمة الغرفة: ${room.roomHash.take(12).uppercase()}"
                )
                .setPositiveButton("تمام", null)
                .show()
            return
        }
        val db = DialogShareCodeBinding.inflate(layoutInflater)
        db.tvCode.text = room.displayCode
        if (room.pin.isNotEmpty()) {
            db.tvPinHint.visibility = View.VISIBLE
            db.tvPinHint.text = "الرقم السري (PIN): ${room.pin}"
        }
        db.btnOpenChat.visibility = View.GONE
        val dlg = MaterialAlertDialogBuilder(this).setView(db.root).create()
        db.btnCopyCode.setOnClickListener {
            val txt = if (room.pin.isNotEmpty()) "${room.displayCode}\nPIN: ${room.pin}" else room.displayCode
            copyText(txt, "تم نسخ الكود ✓")
        }
        db.btnShareInvite.setOnClickListener { shareInvite() }
        dlg.show()
        Motion.adorn(dlg)
    }

    private fun shareInvite() {
        val invite = CryptoManager.buildInviteMessage(room.displayCode, room.pin)
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, invite)
                },
                "مشاركة دعوة وصال"
            )
        )
    }

    private fun copyText(text: String, toast: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Wesal", text))
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
    }

    private fun getOrDeriveKey(): SecretKeySpec {
        aesKey?.let { return it }
        val derived = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
        aesKey = derived
        return derived
    }

    private fun markUnreadZeroLocally(latestId: Long = messages.maxOfOrNull { it.id } ?: 0L) {
        store.updateRoom(room.roomHash) { r ->
            val maxId = maxOf(r.lastReadId, r.lastMessageId, latestId)
            r.copy(
                unreadCount = 0,
                lastReadId = maxId,
                lastNotifiedId = maxOf(r.lastNotifiedId, maxId)
            )
        }
    }

    private fun updateRoomSummaryFromMessages() {
        val last = messages.lastOrNull() ?: return
        val maxId = messages.maxOfOrNull { it.id } ?: 0L
        // A locked chat keeps its placeholder: the content never lands
        // in the recents.
        val preview = if (store.isChatLocked(room.roomHash)) {
            store.lockedChatPreview()
        } else last.summaryPreview().take(120)
        val mineLast = last.senderDeviceId == deviceId
        val readLast = mineLast && last.id > 0L && last.id <= (partnerStatus?.lastReadMsgId ?: 0L)
        room = room.copy(
            lastMsgMine = mineLast,
            lastMsgRead = readLast,
            lastPreview = preview,
            lastMessageAt = last.createdAtMs,
            lastMessageId = maxOf(room.lastMessageId, maxId),
            lastReadId = maxOf(room.lastReadId, maxId),
            lastNotifiedId = maxOf(room.lastNotifiedId, maxId),
            unreadCount = 0
        )
        store.updateRoom(room.roomHash) { r ->
            r.copy(
                partnerName = room.partnerName.ifBlank { r.partnerName },
                partnerOnline = partnerStatus?.isOnline ?: r.partnerOnline,
                lastMsgMine = mineLast,
                lastMsgRead = readLast,
                lastPreview = preview,
                lastMessageAt = last.createdAtMs,
                lastMessageId = maxOf(r.lastMessageId, maxId),
                lastReadId = maxOf(r.lastReadId, maxId),
                lastNotifiedId = maxOf(r.lastNotifiedId, maxId),
                unreadCount = 0
            )
        }
    }

    private fun persistCache() {
        val snap = messages.toList()
        lifecycleScope.launch(Dispatchers.IO) {
            store.saveCachedMessages(room.roomHash, snap)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_ROOM_HASH = "extra_room_hash"
        /** The file with a status that is sent onward to this person. */
        const val EXTRA_SHARE_STATUS_PATH = "extra_share_status_path"
        const val EXTRA_HIGHLIGHT_MSG_ID = "extra_highlight_msg_id"
        const val EXTRA_DRAFT_TEXT = "extra_draft_text"
    }
}
