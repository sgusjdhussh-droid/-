package com.wesal.chat

/**
 * The ladder a picture walks down until it fits the budget of a
 * message.
 *
 * The picture that comes back from the editor (draw, text, crop) is
 * BIG — up to 2048 px, saved at quality 90 — and it used to be sent as
 * it was. Two things went wrong: the phone froze while the JPEG was
 * compressed on the main thread, and the payload was bigger than the
 * server accepts — so the message never left and the bubble just sat
 * there.
 *
 * So the picture is scaled down and compressed until it fits, and this
 * class holds the plan: the dimensions to try and the qualities to
 * try at each one.
 *
 * It knows nothing about Android, so the plan itself can be tested.
 */
object ImageBudget {

    /** The biggest side of the picture that is tried first. */
    const val DEFAULT_MAX_DIMENSION = 1280

    /** The smallest side the ladder ever goes down to. */
    const val MIN_DIMENSION = 480

    /**
     * How many dimensions are tried at most.
     *
     * Eight is enough to reach the smallest side from the biggest one
     * the editor can hand over (2048 px).
     */
    const val MAX_ROUNDS = 8

    /** The first quality that is tried. */
    const val QUALITY_START = 82

    /** How much the quality drops after a try that was too big. */
    const val QUALITY_STEP = 12

    /** The lowest quality that is still tried. */
    const val QUALITY_FLOOR = 40

    /**
     * The dimensions the picture is tried at, from the biggest to the
     * smallest.
     *
     * Every step shrinks the picture by a quarter of its side, so the
     * area shrinks by about half — which is what a JPEG needs to lose
     * a quarter of its weight.
     */
    fun ladder(maxDim: Int = DEFAULT_MAX_DIMENSION): IntArray {
        val out = ArrayList<Int>(MAX_ROUNDS)
        var dim = maxDim.coerceAtLeast(MIN_DIMENSION)
        for (i in 0 until MAX_ROUNDS) {
            if (out.contains(dim)) break
            out.add(dim)
            if (dim <= MIN_DIMENSION) break
            dim = (dim * 0.75f).toInt().coerceAtLeast(MIN_DIMENSION)
        }
        // The smallest side is ALWAYS tried: it is the last chance of
        // a picture that is too big.
        if (out.last() != MIN_DIMENSION) out.add(MIN_DIMENSION)
        return out.toIntArray()
    }

    /**
     * The qualities one dimension is tried at.
     */
    fun qualities(): IntArray {
        val out = ArrayList<Int>()
        var q = QUALITY_START
        while (q >= QUALITY_FLOOR) {
            out.add(q)
            q -= QUALITY_STEP
        }
        return out.toIntArray()
    }

    /**
     * The byte budget of a picture inside a message.
     *
     * It is the picture limit of the app, and the picture is put into
     * the payload — so it has to fit with the text of the message and
     * the encryption around it.
     */
    fun byteLimit(): Int = AppConfig.MAX_IMAGE_BYTES
}
