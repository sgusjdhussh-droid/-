package com.wesal.chat

/**
 * The presence of the other side of a conversation.
 *
 * The class lives in its own file (and knows nothing about Android)
 * so the exact same code can be exercised by a JVM test in CI — the
 * truth about "آخر ظهور" is worth a test, not a hope.
 *
 * The two extra flags are what make the app honest:
 *
 *  * [lastSeenHidden] — the other side hid their last seen on
 *    purpose. Without it the app could not tell "hidden" from "there
 *    is no data yet", and it showed the same (wrong) line for both.
 *
 *  * [hasLastSeen] — is there a last seen at all? A brand-new
 *    conversation has none until somebody says something, and that is
 *    not the same thing as "hidden".
 */
data class PartnerStatus(
    val deviceId: String,
    val displayNameEnc: String,
    val lastSeenMs: Long,
    val isOnline: Boolean,
    val isTyping: Boolean,
    val lastReadMsgId: Long,
    val isRecording: Boolean = false,
    /** The other side hid their last seen on purpose. */
    val lastSeenHidden: Boolean = false,
    /** Is there a last seen at all? */
    val hasLastSeen: Boolean = true
)
