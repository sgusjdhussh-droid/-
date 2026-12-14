package com.wesal.chat

import org.json.JSONObject

/**
 * In-memory holder for decrypted statuses (media can be large, so
 * nothing goes through Intents).
 *
 * The feed is fetched + decrypted here so the home screen AND a chat
 * can both open the very same status viewer (and its song).
 */
object StatusRepository {

    /** The result of one refresh: grouped statuses + the raw posts. */
    data class Refresh(
        val owners: List<OwnerStatuses>,
        val posts: List<StatusPost>
    )

    @Volatile
    var owners: List<OwnerStatuses> = emptyList()

    fun ownerByHash(hash: String): OwnerStatuses? = owners.firstOrNull { it.ownerHash == hash }

    /** Decrypts one status for me (null when the key does not fit). */
    fun decrypt(store: LocalStore, post: StatusPost): StatusContent? = try {
        val identity = store.getOrCreateIdentityEcdhPair()
        val myHash = store.getMyPhoneHash()
        val dmRoom = CryptoManager.deriveDmRoomHash(myHash, post.ownerHash)
        // YOUR OWN status is wrapped for YOU: the publisher wraps the
        // self-key with the device's own public key (see
        // StatusPublisher.publish), so reading it back must use that very
        // key. Taking the public key from the server instead worked only
        // while the device key and the server copy were the same — after
        // an identity rotation the two differ, the self-key did not
        // decrypt, and your own status simply vanished from the list.
        val ownerPub = if (post.ownerHash == myHash) {
            identity.publicSpkiB64
        } else {
            post.ownerPubSpki.ifBlank { identity.publicSpkiB64 }
        }
        val pairSecret = CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, ownerPub, dmRoom)
        val secret = CryptoManager.decryptString(post.wrappedKeyEnc, CryptoManager.deriveAesKey(pairSecret, dmRoom))
        if (secret == null) {
            null
        } else {
            val plain = CryptoManager.decryptString(post.payloadEnc, CryptoManager.deriveAesKey(secret, post.keySalt))
            if (plain == null) null else StatusContent.fromJson(JSONObject(plain))
        }
    } catch (_: Throwable) {
        null
    }

    /** Fetches the active statuses and groups them per owner. */
    suspend fun refresh(store: LocalStore): Refresh {
        if (!store.isPhoneRegistered()) return Refresh(owners, emptyList())
        val res = SupabaseApi.listStatuses(store.getMyPhoneHash(), store.getAuthTokenHash())
        val posts = when (res) {
            is ApiResult.Success -> {
                store.cacheStatusPostsJson(encodePosts(res.data))
                StatusPublisher.reconcilePending(store, res.data)
                res.data + pendingPosts(store, res.data)
            }
            is ApiResult.Error -> decodePosts(store.getCachedStatusPostsJson()) + pendingPosts(store, emptyList())
        }
        if (posts.isEmpty()) return Refresh(owners, emptyList())
        val grouped = LinkedHashMap<String, MutableList<StatusBundle>>()
        val names = HashMap<String, String>()
        val nowMs = System.currentTimeMillis()
        for (post in posts) {
            if (post.expiresAtMs in 1..nowMs) continue
            val content = decrypt(store, post) ?: continue
            grouped.getOrPut(post.ownerHash) { ArrayList() }.add(StatusBundle(post, content))
            names[post.ownerHash] = post.ownerName
        }
        val myHash = store.getMyPhoneHash()
        val myName = store.getDisplayName()
        val groupedOwners = grouped.entries.map { (hash, items) ->
            OwnerStatuses(
                ownerHash = hash,
                // Your own row carries the name you chose here — not
                // the copy the server happens to have.
                ownerName = if (hash == myHash) {
                    myName.ifBlank { names[hash].orEmpty().ifBlank { "حالتك" } }
                } else {
                    names[hash].orEmpty().ifBlank { "صديق" }
                },
                mine = hash == myHash,
                items = items.sortedBy { it.post.createdAtMs }
            )
        }.sortedWith(
            compareByDescending<OwnerStatuses> { it.mine }
                .thenByDescending { it.items.maxOfOrNull { b -> b.post.createdAtMs } ?: 0L }
        )
        return Refresh(groupedOwners, posts)
    }

    private fun pendingPosts(store: LocalStore, remote: List<StatusPost>): List<StatusPost> {
        val myHash = store.getMyPhoneHash()
        val remoteSalts = remote.map { it.keySalt }.toSet()
        val now = System.currentTimeMillis()
        return store.pendingStatuses().mapNotNull { entry ->
            val salt = entry.optString("keySalt")
            val createdAt = entry.optLong("createdAtMs", now)
            val expiresAt = createdAt + entry.optInt("expiresHours", StatusPublisher.STATUS_LIFETIME_HOURS) * 3_600_000L
            if (salt.isBlank() || salt in remoteSalts || expiresAt <= now) return@mapNotNull null
            val keys = entry.optJSONArray("keys") ?: return@mapNotNull null
            val selfKey = (0 until keys.length()).mapNotNull { keys.optJSONObject(it) }
                .firstOrNull { it.optString("viewerHash") == myHash }?.optString("wrappedKeyEnc")
                .orEmpty()
            if (selfKey.isBlank()) return@mapNotNull null
            val localId = -1L - kotlin.math.abs(salt.hashCode().toLong())
            StatusPost(
                id = localId, ownerHash = myHash, ownerName = entry.optString("ownerName", "حالتك"),
                ownerPhoneDisplay = store.getMyPhoneE164(), ownerPubSpki = entry.optString("ownerPubSpki"),
                payloadEnc = entry.optString("payloadEnc"), wrappedKeyEnc = selfKey, keySalt = salt,
                mine = true, createdAtMs = createdAt, expiresAtMs = expiresAt
            )
        }
    }

    private fun encodePosts(posts: List<StatusPost>): String {
        val arr = org.json.JSONArray()
        posts.takeLast(100).forEach { p ->
            arr.put(org.json.JSONObject().apply {
                put("id", p.id); put("ownerHash", p.ownerHash); put("ownerName", p.ownerName)
                put("ownerPhoneDisplay", p.ownerPhoneDisplay); put("ownerPubSpki", p.ownerPubSpki)
                put("payloadEnc", p.payloadEnc); put("wrappedKeyEnc", p.wrappedKeyEnc); put("keySalt", p.keySalt)
                put("mine", p.mine); put("createdAtMs", p.createdAtMs); put("expiresAtMs", p.expiresAtMs)
                put("ownerAvatarVer", p.ownerAvatarVer)
            })
        }
        return arr.toString()
    }

    private fun decodePosts(raw: String?): List<StatusPost> = runCatching {
        val arr = org.json.JSONArray(raw ?: return emptyList())
        (0 until arr.length()).mapNotNull { index ->
            val o = arr.optJSONObject(index) ?: return@mapNotNull null
            StatusPost(
                id = o.optLong("id"), ownerHash = o.optString("ownerHash"), ownerName = o.optString("ownerName"),
                ownerPhoneDisplay = o.optString("ownerPhoneDisplay"), ownerPubSpki = o.optString("ownerPubSpki"),
                payloadEnc = o.optString("payloadEnc"), wrappedKeyEnc = o.optString("wrappedKeyEnc"), keySalt = o.optString("keySalt"),
                mine = o.optBoolean("mine"), createdAtMs = o.optLong("createdAtMs"), expiresAtMs = o.optLong("expiresAtMs"),
                ownerAvatarVer = o.optLong("ownerAvatarVer")
            )
        }
    }.getOrDefault(emptyList())
}
