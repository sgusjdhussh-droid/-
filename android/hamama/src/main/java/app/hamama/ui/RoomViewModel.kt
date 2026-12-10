package app.hamama.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.hamama.data.IdentityStore
import app.hamama.net.ClientFrame
import app.hamama.net.CrisisResource
import app.hamama.net.HamamaApi
import app.hamama.net.Lobby
import app.hamama.net.Message
import app.hamama.net.RoomClient
import app.hamama.net.ServerFrame
import app.hamama.net.User
import app.hamama.net.BODY_MAX
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Single source of truth for the room screen. State is one immutable [UiState]
 * so a recomposition never sees a half-applied frame (e.g. a message list that
 * grew but whose online count did not).
 */
data class UiState(
    val phase: Phase = Phase.Booting,
    val lobby: Lobby? = null,
    val me: User? = null,
    val messages: List<Message> = emptyList(),
    val online: Int = 0,
    val crisis: List<CrisisResource> = emptyList(),
    val typingWho: String? = null,
    val notice: Notice? = null,
    val draft: String = "",
    val replyTo: Message? = null,
    val connected: Boolean = false,
) {
    enum class Phase { Booting, Intro, Room, Failed }

    data class Notice(val kind: Kind, val text: String) {
        enum class Kind { Support, Warning, Error }
    }
}

class RoomViewModel(app: Application) : AndroidViewModel(app) {

    private val identity = IdentityStore(app)
    private val api = HamamaApi(identity)
    private val room = RoomClient(api)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var socketSession: Job? = null
    private var typingJob: Job? = null

    init {
        viewModelScope.launch {
            val lobby = api.lobby().getOrNull()
            _state.update { it.copy(lobby = lobby) }
            // Returning users skip the explainer; first-timers read it once.
            if (identity.token != null && identity.hasSeenIntro) enter() else showIntro()
        }
    }

    private fun showIntro() {
        _state.update { it.copy(phase = UiState.Phase.Intro) }
    }

    /**
     * Mints (or restores) the anonymous account and opens the socket. Safe to call
     * repeatedly — that is what the retry button does.
     */
    fun enter() {
        viewModelScope.launch {
            _state.update { it.copy(phase = UiState.Phase.Booting) }
            val token = identity.token ?: api.ensureSession().getOrElse {
                _state.update {
                    it.copy(
                        phase = UiState.Phase.Failed,
                        notice = UiState.Notice(
                            UiState.Notice.Kind.Error,
                            "مش قادرين نوصل للسيرفر. اتأكد من النت وجرّب تاني.",
                        ),
                    )
                }
                return@launch
            }
            identity.hasSeenIntro = true
            _state.update { it.copy(phase = UiState.Phase.Room) }
            listen(token)
        }
    }

    private fun listen(token: String) {
        socketSession?.cancel()
        socketSession = viewModelScope.launch {
            room.connect(token).collect { event ->
                when (event) {
                    is RoomClient.Event.Status ->
                        _state.update { it.copy(connected = event.state == RoomClient.State.OPEN) }

                    RoomClient.Event.Offline ->
                        _state.update { it.copy(connected = false) }

                    is RoomClient.Event.Frame -> onFrame(event.frame)
                }
            }
        }
    }

    private fun onFrame(frame: ServerFrame) {
        when (frame) {
            is ServerFrame.Ready -> _state.update {
                it.copy(me = frame.me, online = frame.onlineCount, crisis = frame.crisis)
            }

            is ServerFrame.History -> _state.update { it.copy(messages = merge(it.messages, frame.messages)) }

            is ServerFrame.NewMessage -> _state.update {
                it.copy(messages = merge(it.messages, listOf(frame.message)))
            }

            is ServerFrame.Removed -> _state.update { s ->
                s.copy(
                    messages = if (frame.moderation == "removed") {
                        s.messages.filterNot { it.id == frame.id }
                    } else {
                        s.messages.map { if (it.id == frame.id) it.copy(moderation = frame.moderation) else it }
                    },
                )
            }

            is ServerFrame.Presence -> _state.update { it.copy(online = frame.onlineCount) }

            is ServerFrame.Typing -> _state.update {
                it.copy(typingWho = if (frame.typing) frame.pseudonym else null)
            }

            is ServerFrame.Identity -> {
                identity.updatePseudonym(frame.me.pseudonym)
                _state.update { it.copy(me = frame.me) }
            }

            is ServerFrame.Failure -> {
                val kind = when (frame.code) {
                    "support_available", "report_received" -> UiState.Notice.Kind.Support
                    "rate_limited" -> UiState.Notice.Kind.Warning
                    else -> UiState.Notice.Kind.Error
                }
                _state.update { it.copy(notice = UiState.Notice(kind, frame.messageAr)) }
            }

            is ServerFrame.RtcOffer, is ServerFrame.RtcAnswer, is ServerFrame.RtcIce ->
                Unit // Voice rooms are wired in a later milestone (see docs/ROADMAP).

            is ServerFrame.Unknown -> Unit
        }
    }

    /** Merge by id and sort numerically — never lexically, or "10" < "9". */
    private fun merge(existing: List<Message>, incoming: List<Message>): List<Message> {
        val byId = existing.associateBy { it.id }.toMutableMap()
        incoming.forEach { byId[it.id] = it }
        return byId.values.sortedWith(compareBy { it.id.toLongOrNull() ?: Long.MAX_VALUE }).takeLast(400)
    }

    /* ── user actions ────────────────────────────────────────────────────────── */

    fun onDraftChange(text: String) {
        _state.update { it.copy(draft = text.take(BODY_MAX + 1)) }
        if (text.isNotBlank()) {
            // One typing ping per burst, then silence.
            if (typingJob?.isActive != true) {
                sendFrame(ClientFrame.Typing(true))
                typingJob = viewModelScope.launch {
                    delay(2500)
                    sendFrame(ClientFrame.Typing(false))
                }
            }
        }
    }

    fun onSend() {
        val s = _state.value
        val body = s.draft.trim()
        if (body.isEmpty() || body.length > BODY_MAX) return
        if (!s.connected) {
            _state.update {
                it.copy(notice = UiState.Notice(UiState.Notice.Kind.Warning, "لسه بنوصل… استنى ثانية."))
            }
            return
        }
        // Optimistic clear: the composer empties immediately, and the server echo
        // (matched by clientId) fills the feed. A failed send surfaces as a notice.
        val sent = sendFrame(
            ClientFrame.Send(
                clientId = room.newClientId(),
                body = body,
                replyTo = s.replyTo?.id,
            ),
        )
        if (sent) {
            typingJob?.cancel()
            sendFrame(ClientFrame.Typing(false))
            _state.update { it.copy(draft = "", replyTo = null) }
        } else {
            _state.update {
                it.copy(notice = UiState.Notice(UiState.Notice.Kind.Error, "الرسالة مابعتتش. النت وقع؟"))
            }
        }
    }

    fun onReact(messageId: String, emoji: String) = sendFrame(ClientFrame.React(messageId, emoji))

    fun onReply(message: Message?) = _state.update { it.copy(replyTo = message) }

    fun onReport(messageId: String, reason: String) =
        sendFrame(ClientFrame.Report(messageId, reason))

    fun onRotateIdentity() = sendFrame(ClientFrame.Rotate())

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    /**
     * Sends through the live socket. Returns false when offline so the caller can
     * keep the user's text instead of silently dropping it.
     */
    private fun sendFrame(frame: ClientFrame): Boolean = room.send(frame)

    override fun onCleared() {
        socketSession?.cancel()
        typingJob?.cancel()
        super.onCleared()
    }
}
