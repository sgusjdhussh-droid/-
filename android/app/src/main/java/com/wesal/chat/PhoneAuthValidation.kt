package com.wesal.chat

/** Pure input rules for the existing phone/PIN account RPC; never calls a server. */
internal object PhoneAuthValidation {
    const val MIN_PASSWORD_LENGTH = 4
    const val MIN_DISPLAY_NAME_LENGTH = 2

    fun validPassword(password: String): Boolean = password.trim().length >= MIN_PASSWORD_LENGTH
    fun validDisplayName(name: String): Boolean = name.trim().length >= MIN_DISPLAY_NAME_LENGTH
}
