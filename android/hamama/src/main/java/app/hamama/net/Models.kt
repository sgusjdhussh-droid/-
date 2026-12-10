package app.hamama.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Wire models. Mirrors `server/src/protocol.ts`; the backend is the authority.
 * Unknown fields are ignored (Json { ignoreUnknownKeys = true }) so adding a
 * server field never crashes an installed app.
 */

@Serializable
data class User(
    val id: String,
    val pseudonym: String,
    val avatarSeed: Int = 0,
    val createdAt: String = "",
    val lastSeenAt: String = "",
    val trustScore: Int = 0,
)

@Serializable
data class Room(
    val id: String,
    val slug: String,
    val titleAr: String,
    val introAr: String,
    val isDefault: Boolean = false,
)

@Serializable
data class Reaction(val emoji: String, val count: Int, val mine: Boolean = false)

@Serializable
data class MessageAuthor(val id: String, val pseudonym: String, val avatarSeed: Int = 0)

@Serializable
data class ReplyTarget(val id: String, val excerpt: String, val pseudonym: String)

@Serializable
data class Message(
    val id: String,
    val roomId: String,
    val kind: String = "text",
    val body: String = "",
    val mediaUrl: String? = null,
    val author: MessageAuthor? = null,
    val replyTo: ReplyTarget? = null,
    val reactions: List<Reaction> = emptyList(),
    val moderation: String = "visible",
    val createdAt: String = "",
    val editedAt: String? = null,
)

@Serializable
data class CrisisResource(
    val id: Int,
    val countryCode: String,
    val labelAr: String,
    val contact: String,
    val url: String? = null,
)

@Serializable
data class SessionResponse(
    val token: String,
    val user: User,
    val deviceSecret: String? = null,
    val storage: String = "memory",
)

@Serializable
data class LobbyIntro(
    val titleAr: String = "",
    val taglineAr: String = "",
    val stepsAr: List<String> = emptyList(),
    val rulesAr: List<String> = emptyList(),
)

@Serializable
data class Lobby(
    val rooms: List<Room> = emptyList(),
    val crisis: List<CrisisResource> = emptyList(),
    val intro: LobbyIntro = LobbyIntro(),
)

/* ── Inbound frames ─────────────────────────────────────────────────────────── */

/**
 * Sealed by the `t` discriminator. Framing errors are tolerated by falling back
 * to [Unknown] rather than throwing, so a future server frame cannot crash an
 * older client.
 */
@Serializable
sealed interface ServerFrame {
    @Serializable
    @SerialName("ready")
    data class Ready(
        val me: User,
        val room: Room,
        val onlineCount: Int = 0,
        val crisis: List<CrisisResource> = emptyList(),
    ) : ServerFrame

    @Serializable
    @SerialName("history")
    data class History(val messages: List<Message>, val truncated: Boolean = false) : ServerFrame

    @Serializable
    @SerialName("message")
    data class NewMessage(val message: Message) : ServerFrame

    @Serializable
    @SerialName("message:removed")
    data class Removed(val id: String, val moderation: String) : ServerFrame

    @Serializable
    @SerialName("presence")
    data class Presence(val onlineCount: Int) : ServerFrame

    @Serializable
    @SerialName("typing")
    data class Typing(val userId: String, val pseudonym: String, val typing: Boolean) : ServerFrame

    @Serializable
    @SerialName("identity")
    data class Identity(val me: User) : ServerFrame

    @Serializable
    @SerialName("error")
    data class Failure(
        val code: String,
        val messageAr: String,
        val retryAfter: Int? = null,
    ) : ServerFrame

    @Serializable
    @SerialName("rtc:offer")
    data class RtcOffer(val from: String, val pseudonym: String, val sdp: JsonElement? = null) : ServerFrame

    @Serializable
    @SerialName("rtc:answer")
    data class RtcAnswer(val from: String, val pseudonym: String, val sdp: JsonElement? = null) : ServerFrame

    @Serializable
    @SerialName("rtc:ice")
    data class RtcIce(val from: String, val pseudonym: String, val candidate: JsonElement? = null) : ServerFrame

    @Serializable
    @SerialName("unknown")
    data class Unknown(val t: String = "unknown") : ServerFrame
}

/* ── Outbound frames ────────────────────────────────────────────────────────── */

@Serializable
sealed interface ClientFrame {
    @Serializable
    @SerialName("join")
    data class Join(val afterId: String? = null) : ClientFrame

    @Serializable
    @SerialName("send")
    data class Send(
        val clientId: String,
        val body: String,
        val replyTo: String? = null,
        val kind: String = "text",
    ) : ClientFrame

    @Serializable
    @SerialName("react")
    data class React(val messageId: String, val emoji: String) : ClientFrame

    @Serializable
    @SerialName("typing")
    data class Typing(val typing: Boolean) : ClientFrame

    @Serializable
    @SerialName("report")
    data class Report(val messageId: String, val reason: String, val note: String? = null) : ClientFrame

    @Serializable
    @SerialName("rotate")
    data class Rotate(val pseudonym: String? = null) : ClientFrame
}

const val BODY_MAX = 2000
