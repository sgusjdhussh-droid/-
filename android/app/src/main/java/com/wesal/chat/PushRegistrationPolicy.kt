package com.wesal.chat

/** Pure policy for deciding whether the cached FCM registration belongs to this account. */
internal object PushRegistrationPolicy {
    fun needsRegistration(
        isPhoneRegistered: Boolean,
        cachedToken: String,
        cachedAccountId: String,
        currentToken: String,
        currentAccountId: String,
    ): Boolean = isPhoneRegistered &&
        currentToken.isNotBlank() &&
        currentAccountId.isNotBlank() &&
        (cachedToken != currentToken || cachedAccountId != currentAccountId)
}
