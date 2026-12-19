package com.wesal.chat

/**
 * The rules of the statuses screen — pure, so they can be tested
 * without a phone.
 *
 * The screen has ONE job that it kept failing at: the statuses were
 * a thin strip under the chat list, so nobody found them, and your
 * own status was the easiest thing in the strip to miss. The screen
 * is a tab now, and these are the rules it follows:
 *
 *  1. «حالتك» (your own status) is ALWAYS the first row — even when
 *     you have not posted one yet, so you can post one in one tap.
 *  2. After it come the friends who posted something, and the ones
 *     you have not watched yet come first.
 *  3. Only friends are in the list at all. The server only hands over
 *     the statuses of accepted friends, so the screen never has to
 *     filter a stranger out — but it never shows one either.
 */
object StatusFeed {

    /** One line of the statuses list. */
    data class Row(
        val ownerHash: String,
        val ownerName: String,
        val mine: Boolean,
        /** How many statuses this owner has right now. */
        val itemCount: Int,
        /** True when you already watched them (a grey ring). */
        val seen: Boolean
    ) {
        /** A row without a status is only your own — it is the "+" row. */
        val hasStatus: Boolean get() = itemCount > 0
    }

    /**
     * The rows of the list.
     *
     * @param myHash the hash of the phone this app runs on.
     * @param owners the statuses that came back from the server.
     * @param isSeen tells whether an owner was already watched.
     */
    fun rows(
        myHash: String,
        owners: List<OwnerStatuses>,
        isSeen: (String, Long) -> Boolean
    ): List<Row> {
        val mine = owners.firstOrNull { it.mine }
        val out = ArrayList<Row>(owners.size + 1)
        // 1) your own status is always first.
        out.add(
            Row(
                ownerHash = myHash,
                ownerName = "حالتك",
                mine = true,
                itemCount = mine?.items?.size ?: 0,
                seen = true
            )
        )
        // 2) the friends — the ones you have not watched yet first.
        fun seen(owner: OwnerStatuses): Boolean {
            val newestId = owner.items.maxOfOrNull { it.post.id } ?: 0L
            return isSeen(owner.ownerHash, newestId)
        }
        val others = owners.filter { !it.mine }
            .sortedBy { if (seen(it)) 1 else 0 }
        for (owner in others) {
            out.add(
                Row(
                    ownerHash = owner.ownerHash,
                    ownerName = owner.ownerName.ifBlank { "صديق" },
                    mine = false,
                    itemCount = owner.items.size,
                    seen = seen(owner)
                )
            )
        }
        return out
    }

    /**
     * How many statuses of your friends you have not watched yet —
     * the little red number on the «الحالة» tab.
     */
    fun unseenCount(myHash: String, owners: List<OwnerStatuses>, isSeen: (String, Long) -> Boolean): Int =
        owners.count { owner ->
            !owner.mine && owner.ownerHash != myHash &&
                !isSeen(owner.ownerHash, owner.items.maxOfOrNull { it.post.id } ?: 0L)
        }
}
