package com.wesal.chat

/** Pure input rules for the existing phone/PIN account RPC; never calls a server. */
internal object PhoneAuthValidation {
    const val MIN_PASSWORD_LENGTH = 4
    const val MIN_DISPLAY_NAME_LENGTH = 2

    fun validPassword(password: String): Boolean = password.trim().length >= MIN_PASSWORD_LENGTH
    fun validDisplayName(name: String): Boolean = name.trim().length >= MIN_DISPLAY_NAME_LENGTH

    /**
     * Egypt local numbers must be exactly 11 digits and use a mobile prefix.
     * Explicit international input is accepted in E.164 form; other selected
     * countries use the app's existing E.164 normalizer.
     */
    fun validPhoneInput(raw: String, countryDial: String): Boolean {
        val normalized = CryptoManager.normalizeDigits(raw.trim())
        if (normalized.isBlank()) return false
        val digits = normalized.filter(Char::isDigit)
        if (countryDial.filter(Char::isDigit) != "20") {
            return CryptoManager.normalizePhoneE164(normalized, countryDial) != null
        }
        val localPrefixes = setOf("010", "011", "012", "015")
        val explicitInternational = normalized.startsWith("+") || digits.startsWith("00") ||
            (digits.startsWith("20") && digits.length >= 12)
        if (!explicitInternational) {
            return digits.length == 11 && localPrefixes.any(digits::startsWith)
        }
        val e164 = CryptoManager.normalizePhoneE164(normalized, countryDial) ?: return false
        if (!e164.startsWith("+20")) return true
        val national = e164.removePrefix("+20")
        return national.length == 10 && setOf("10", "11", "12", "15").any(national::startsWith)
    }
}
