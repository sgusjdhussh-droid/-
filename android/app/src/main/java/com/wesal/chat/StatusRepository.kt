package com.wesal.chat

/** In-memory holder for decrypted statuses (media can be large, so nothing goes through Intents). */
object StatusRepository {
    @Volatile
    var owners: List<OwnerStatuses> = emptyList()

    fun ownerByHash(hash: String): OwnerStatuses? = owners.firstOrNull { it.ownerHash == hash }
}
