package com.wesal.chat

/**
 * How big a message may be — and what the app says when it is not.
 *
 * The picture travels inside the encrypted payload of the message, and
 * the payload is base64 twice (once for the media, once for the
 * encryption). The server refuses anything bigger than 700 000
 * characters — and a message that is refused looks to the user like
 * "the upload hangs and nothing happens".
 *
 * So the app knows the budget BEFORE it sends, and says something
 * clear instead of leaving the user in front of a stuck bubble.
 *
 * The class is deliberately free of Android APIs so the exact same
 * numbers can be exercised by a JVM test.
 */
object PayloadBudget {

    /** What the server accepts (characters of the encrypted payload). */
    const val SERVER_LIMIT = 700_000

    /** The safety margin: never go right to the edge. */
    const val SAFE_LIMIT = 660_000

    /**
     * How much bigger a base64 text is than the bytes it carries.
     *
     * 4 characters for every 3 bytes — and the payload is base64'ed
     * twice: once for the media and once for the encrypted result.
     */
    const val BASE64_GROWTH = 4.0 / 3.0

    /** The total growth of a media that goes through both layers. */
    const val TOTAL_GROWTH = BASE64_GROWTH * BASE64_GROWTH

    /**
     * The biggest media (in BYTES) that fits inside the budget.
     *
     * The media becomes base64 (x 4/3), then the whole payload is
     * encrypted and base64'ed again (x 4/3): about x 1.78 in total.
     */
    fun maxMediaBytes(): Int = (SAFE_LIMIT / TOTAL_GROWTH).toInt()

    /**
     * Does this encrypted payload still fit?
     */
    fun fits(encryptedPayload: String): Boolean = encryptedPayload.length <= SAFE_LIMIT

    /**
     * How many characters too long is this payload? Zero when it fits.
     */
    fun overflow(encryptedPayload: String): Int =
        (encryptedPayload.length - SAFE_LIMIT).coerceAtLeast(0)

    /** The message the user sees when it does not fit. */
    const val TOO_BIG_MESSAGE = "الحمل كبير أوي للسيرفر — جرّب صورة أصغر أو تسجيل أقصر"

    /**
     * The message the user sees when the SEND did not finish in time.
     *
     * An upload must never stay pending for ever: the watch dog ends
     * it and the bubble says what happened.
     */
    const val TIMEOUT_MESSAGE = "⏳ الإرسال طلع وقت — الشبكة بطيئة. حاول تاني."

    /** How long one send may take before it is given up. */
    const val SEND_TIMEOUT_MS = 120_000L

    /**
     * The server error of a send that ran into a block — and WHICH
     * side did it.
     */
    enum class BlockDirection {
        /** Nobody blocked anybody (or the server does not know). */
        NONE,
        /** I blocked the other side. */
        BY_ME,
        /** The other side blocked me. */
        BY_THEM
    }

    /**
     * What the server error code means.
     *
     * The flat "blocked" told the user nothing: they could not tell a
     * block they set themselves from a block they ran into.
     */
    fun blockDirectionOf(errorCode: String): BlockDirection = when (errorCode) {
        "blocked_by_me" -> BlockDirection.BY_ME
        "blocked_by_them" -> BlockDirection.BY_THEM
        "blocked" -> BlockDirection.BY_THEM
        else -> BlockDirection.NONE
    }

    /** The sentence the user reads when the other side blocked them. */
    const val BLOCKED_BY_THEM_MESSAGE = "🚫 هذا الاتصال حظرك — مش هيوصلك منه رسالة"

    /** The sentence the user reads when they blocked the other side. */
    const val BLOCKED_BY_ME_MESSAGE = "🚫 انت اللي حظرت هذا الاتصال — شيل الحظر لو عايز تكتب"
}
