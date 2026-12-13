package com.wesal.chat

/**
 * Forwarding a chat audio clip to somebody else.
 *
 * A voice note that already lives in a chat is not a status: the user
 * wants to hand the very same clip to another person, and it has to
 * arrive there as a voice note — not as a status, and not as a broken
 * bubble with no sound in it.
 *
 * The clip travels inside the encrypted message payload, so the target
 * room's key is the one that seals it. Nothing here touches the
 * network: it only says WHAT the forwarded message looks like.
 */
object ChatAudioForward {

    /**
     * Can this message be forwarded as an audio clip?
     *
     * A voice note with its bytes — in memory or in the cached media
     * file of the room — is one. A deleted or undecryptable message is
     * not.
     */
    fun isForwardable(msg: ChatMessage): Boolean {
        if (msg.isDeleted || msg.decryptFailed) return false
        if (msg.msgType != "voice") return false
        return msg.mediaBase64.isNotEmpty() || msg.mediaFile.isNotBlank()
    }

    /**
     * The base64 of the clip, from wherever the bytes really are.
     *
     * The cache keeps the media of the older messages on the disk, so
     * the message itself may carry no bytes at all — the cached file is
     * then the only place the clip still exists.
     */
    fun base64Of(source: ChatMessage, cachedBytes: ByteArray?): String {
        if (source.mediaBase64.isNotEmpty()) return source.mediaBase64
        if (cachedBytes == null || cachedBytes.isEmpty()) return ""
        return CryptoManager.encodeBase64(cachedBytes)
    }

    /**
     * The message the clip becomes in the other chat: a voice note,
     * marked as forwarded, with its length and its type.
     */
    fun forwardedMessage(
        clientMsgId: String,
        senderDeviceId: String,
        source: ChatMessage,
        mediaBase64: String
    ): ChatMessage = ChatMessage(
        id = 0L,
        rev = 0L,
        clientMsgId = clientMsgId,
        senderDeviceId = senderDeviceId,
        msgType = "voice",
        mediaBase64 = mediaBase64,
        mediaMime = source.mediaMime.ifBlank { "audio/mp4" },
        durationSec = source.durationSec,
        forwarded = true,
        createdAtMs = System.currentTimeMillis(),
        sendState = SendState.SENDING
    )
}
