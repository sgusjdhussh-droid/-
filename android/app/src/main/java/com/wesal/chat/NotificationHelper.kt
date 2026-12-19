package com.wesal.chat

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object NotificationHelper {

    const val CHANNEL_MESSAGES = "wesal_messages_v1"
    const val CHANNEL_BG_SERVICE = "wesal_live_service_v1"
    const val CHANNEL_UPDATES = "wesal_updates_v1"
    const val CHANNEL_DIGEST = "wesal_daily_digest_v1"

    /**
     * True when a decrypted payload is a call signal. Signals must never
     * surface as raw JSON in room previews or fire message alerts.
     */
    fun isCallSignalPayload(plain: String): Boolean = try {
        JSONObject(plain).has("call")
    } catch (_: Throwable) {
        false
    }

    /** Room-list preview for a decrypted payload (call-aware). */
    fun payloadPreview(plain: String): String = try {
        val o = JSONObject(plain)
        val call = o.optJSONObject("call")
        when {
            call != null -> when (call.optString("type")) {
                "end" -> {
                    val d = call.optLong("duration", 0L)
                    if (d > 0) "📞 مكالمة صوتية • " + CallManager.durationText(d) else "📞 مكالمة"
                }
                "decline", "busy" -> "📞 مكالمة لم تكتمل"
                else -> "📞 مكالمة صوتية"
            }
            o.optString("sys") == "screenshot" -> "📸 تنبيه: حد أخذ لقطة شاشة من المحادثة"
            else -> o.optString("t", plain).ifBlank { "رسالة جديدة" }
        }
    } catch (_: Throwable) {
        plain
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val msgChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "رسائل وصال",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعارات الرسائل الجديدة الواردة"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 90, 180)
            val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(msgChannel)

        // The voice note that keeps playing in the background. It used to
        // share the channel of the (now gone) permanent delivery service.
        val bgChannel = NotificationChannel(
            CHANNEL_BG_SERVICE,
            "تشغيل الصوت في الخلفية",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "يظهر أثناء تشغيل رسالة صوتية في الخلفية"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(bgChannel)

        val updChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "تحديثات وصال",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعار يخبرك إن فيه إصدار جديد من وصال"
        }
        nm.createNotificationChannel(updChannel)

        // The daily summary gets its own channel so the user can silence
        // it without losing the message alerts — and so a summary never
        // rings like a new message.
        val digestChannel = NotificationChannel(
            CHANNEL_DIGEST,
            "ملخص اليوم",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "ملخص محلي للمحادثات التي فاتتك بالأمس"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            enableVibration(true)
            setSound(null, null)
        }
        nm.createNotificationChannel(digestChannel)
    }

    fun notifyNewMessage(
        context: Context,
        room: SavedRoom,
        senderTitle: String,
        bodyPreview: String,
        unreadCount: Int
    ) {
        if (WesalApp.activeRoomHash == room.roomHash) return
        // The user turned the background notifications off: the app still
        // counts what is waiting, it just stays quiet.
        if (!LocalStore(context).isLiveBgEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureChannels(context)

        val intent = Intent(context, ChatActivity::class.java).apply {
            putExtra(ChatActivity.EXTRA_ROOM_HASH, room.roomHash)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notifId = (room.roomHash.hashCode() and 0x00FFFFFF) + 1000
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Quick reply straight from the notification — no need to open the app.
        val replyIntent = Intent(context, NotificationReplyReceiver::class.java).apply {
            action = NotificationReplyReceiver.ACTION_REPLY
            putExtra(NotificationReplyReceiver.EXTRA_ROOM_HASH, room.roomHash)
            putExtra(NotificationReplyReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val replyPi = PendingIntent.getBroadcast(
            context,
            notifId + 777,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val remoteInput = androidx.core.app.RemoteInput.Builder(NotificationReplyReceiver.KEY_REPLY_TEXT)
            .setLabel("اكتب ردك هنا...")
            .build()
        val replyAction = NotificationCompat.Action.Builder(R.drawable.ic_reply, "رد سريع ✍️", replyPi)
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()

        val notificationStore = LocalStore(context)
        // An enabled app lock means notification previews must not expose
        // who wrote, their avatar, or any message text—even on an unlocked shade.
        val redactForAppLock = notificationStore.isAppLockEnabled()
        val subtitle = if (redactForAppLock) "Wesal" else if (unreadCount > 1) "$senderTitle ($unreadCount رسائل جديدة)" else senderTitle
        val safeBody = if (redactForAppLock) "لديك رسالة جديدة" else bodyPreview
        val senderAvatar = if (!redactForAppLock && !room.isGroup && room.partnerPhoneHash.isNotBlank()) {
            runCatching { notificationStore.avatarBitmap(room.partnerPhoneHash) }.getOrNull()
        } else null
        // Android shows this redacted public version on the lock screen: never
        // expose the conversation name, sender avatar, or message preview there.
        val lockScreenNotification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Wesal")
            .setContentText("لديك رسالة جديدة")
            .setStyle(NotificationCompat.BigTextStyle().bigText("لديك رسالة جديدة"))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()

        val notif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_primary))
            .setContentTitle(subtitle)
            .setContentText(safeBody)
            .setLargeIcon(senderAvatar)
            .setStyle(NotificationCompat.BigTextStyle().bigText(safeBody))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(lockScreenNotification)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setContentIntent(pi)
            .apply { if (!redactForAppLock) addAction(replyAction) }
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notifId, notif)
        } catch (_: SecurityException) {
        }
    }

    fun cancelRoomNotification(context: Context, roomHash: String) {
        val notifId = (roomHash.hashCode() and 0x00FFFFFF) + 1000
        NotificationManagerCompat.from(context).cancel(notifId)
    }

    /**
     * The daily summary notification («ملخص اللي فاتك امبارح»).
     *
     * The body is the summary itself, so the user can read what they
     * missed without opening the app — and it says out loud that the
     * summary was made on their own phone.
     */
    fun notifyDailyDigest(context: Context, digest: DailyDigest) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureChannels(context)

        val intent = Intent(context, DigestActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // Tapping the notification opens the very period it talks about.
            putExtra(DigestActivity.EXTRA_PERIOD, digest.period.id)
        }
        val pi = PendingIntent.getActivity(
            context,
            digest.period.notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = digest.fullText()
        val lockScreenDigest = NotificationCompat.Builder(context, CHANNEL_DIGEST)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Wesal")
            .setContentText("ملخص جديد — افتح التطبيق")
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        val notif = NotificationCompat.Builder(context, CHANNEL_DIGEST)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_primary))
            .setContentTitle(digest.period.notificationTitle)
            .setContentText(digest.notificationText())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(lockScreenDigest)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(digest.period.notificationId, notif)
        } catch (_: SecurityException) {
        }
    }

    /** Removes every summary notification (after the user reads them). */
    fun cancelDigest(context: Context) {
        for (period in DigestPeriod.entries) {
            NotificationManagerCompat.from(context).cancel(period.notificationId)
        }
    }

    /**
     * The one and only delivery pass.
     *
     * It answers a single question: "what moved since I last looked?"
     * The answer comes from the server in two parts — the conversations
     * that changed (the incremental listing) and the rooms that are not
     * phone conversations (the unread check) — and it ends with the
     * notification for anything that is waiting.
     *
     * There is no timer around it any more. It runs when something
     * happened (the signal, the push, the screen opened) and it stops.
     */
    suspend fun pollUnreadAndNotify(
        context: Context,
        store: LocalStore,
        /** The room that moved, when the caller knows it. */
        roomHash: String? = null,
        /** Ask the server for the whole list instead of only what changed. */
        forceFull: Boolean = false
    ) = withContext(Dispatchers.IO) {
        try {
            pollUnreadInternal(context, store, roomHash, forceFull)
            // new arrivals should show on the home-screen widget too
            runCatching { WesalWidgetProvider.refresh(context) }
            // ... and on the launcher icon — but only while the app is
            // closed, otherwise the number shows on the icon of an app
            // the user is looking at.
            runCatching {
                if (!WesalApp.isForeground) {
                    val unread = HomeRooms.unreadBadgeCount(store.getRooms())
                    LauncherBadge.apply(context, unread)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private var lastFullRefreshAtMs = 0L

    /**
     * What this phone already knows: { room_hash: last_message_id }.
     *
     * The server uses it to answer with only what moved, which is the
     * difference between a few hundred bytes and the whole conversation
     * list on every single event.
     */
    private fun knownMessageIds(store: LocalStore): JSONObject {
        val out = JSONObject()
        try {
            for (room in store.getRooms()) {
                if (room.roomHash.isBlank()) continue
                out.put(room.roomHash, room.lastMessageId)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private suspend fun pollUnreadInternal(
        context: Context,
        store: LocalStore,
        roomHash: String?,
        forceFull: Boolean
    ) = withContext(Dispatchers.IO) {
        val deviceId = store.getOrCreateDeviceId()
        val now = System.currentTimeMillis()
        // A full pass now and then keeps the "last seen" of a silent
        // conversation honest; every other pass asks only for the change.
        val full = forceFull || DeliveryPolicy.needsFullRefresh(lastFullRefreshAtMs, now)
        if (full) lastFullRefreshAtMs = now

        // 1. Discover & sync all phone-number DMs (including brand-new incoming friends!)
        if (store.isPhoneRegistered()) {
            val myHash = store.getMyPhoneHash()
            val authHash = store.getAuthTokenHash()
            val dmRes = SupabaseApi.listMyDmsLight(
                myPhoneHash = myHash,
                authTokenHash = authHash,
                known = knownMessageIds(store),
                full = full
            )
            if (dmRes is ApiResult.Success) {
                // Resolve any already-known newer avatars before we post
                // notifications, so the first alert can carry the sender photo.
                val staleAvatars = dmRes.data.filter { dm ->
                    dm.partnerAvatarVer > 0L &&
                        dm.partnerAvatarVer > (store.getAvatarEntry(dm.partnerPhoneHash)?.first ?: 0L)
                }.map { it.partnerPhoneHash }.distinct()
                if (staleAvatars.isNotEmpty()) {
                    val avatars = SupabaseApi.getAvatars(myHash, authHash, staleAvatars)
                    if (avatars is ApiResult.Success) {
                        avatars.data.forEach { store.putAvatarEntry(it.phoneHash, it.avatarVer, it.avatarB64) }
                    }
                }
                val myIdentity = store.getOrCreateIdentityEcdhPair()
                val contactNames = store.getContactNamesMap()
                // The room that just moved goes first: its notification is
                // the one the user is waiting for.
                val changed = if (roomHash.isNullOrBlank()) {
                    dmRes.data
                } else {
                    dmRes.data.sortedByDescending { it.roomHash == roomHash }
                }
                for (dm in changed) {
                    val existing = store.getRoom(dm.roomHash)
                    val secret = existing?.normalizedSecret
                        ?.takeIf { it.startsWith(CryptoManager.ECDH_PREFIX) }
                        ?: try {
                            if (dm.partnerPubSpki.isBlank()) continue
                            CryptoManager.deriveEcdhRoomSecret(
                                myIdentity.privatePkcs8B64,
                                dm.partnerPubSpki,
                                dm.roomHash
                            )
                        } catch (_: Throwable) {
                            continue
                        }

                    val key = CryptoManager.deriveAesKey(secret, dm.roomHash)
                    val preview = when {
                        store.isChatLocked(dm.roomHash) -> store.lockedChatPreview()
                        dm.iBlocked -> "🚫 قمت بحظر هذا الرقم"
                        dm.latestMsgId <= 0L -> existing?.lastPreview.orEmpty()
                        dm.latestDeleted -> "🚫 رسالة محذوفة"
                        dm.latestMsgType == "image" -> "📷 صورة"
                        dm.latestMsgType == "voice" -> "🎤 رسالة صوتية"
                        dm.latestMsgType == "file" -> "📎 ملف"
                        dm.latestMsgType == "location" -> "📍 موقع"
                        dm.latestPayloadEnc.isNotEmpty() -> {
                            val plain = CryptoManager.decryptString(dm.latestPayloadEnc, key)
                            if (plain != null) payloadPreview(plain) else "رسالة مشفّرة جديدة"
                        }
                        else -> existing?.lastPreview.orEmpty()
                    }

                    val prevNotified = existing?.lastNotifiedId ?: 0L
                    val prevRead = maxOf(existing?.lastReadId ?: 0L, dm.myLastReadId)
                    val isFromPartner = dm.latestSenderId.isNotEmpty() && dm.latestSenderId != deviceId
                    val latestIsCall = dm.latestPayloadEnc.isNotEmpty() &&
                        !store.isChatLocked(dm.roomHash) &&
                        (CryptoManager.decryptString(dm.latestPayloadEnc, key)
                            ?.let { isCallSignalPayload(it) } == true)

                    // A CALL IS NOT A MESSAGE: it must ring the phone, even
                    // when the app is in the background and no chat screen
                    // is open. Before, the offer was quietly dropped here
                    // and the caller rang an empty room.
                    if (latestIsCall && isFromPartner && !dm.iBlocked && !dm.latestDeleted &&
                        // An open chat handles the call by itself: two
                        // paths ringing the same call is one too many.
                        WesalApp.activeRoomHash != dm.roomHash
                    ) {
                        val plain = CryptoManager.decryptString(dm.latestPayloadEnc, key)
                        val callJson = try {
                            JSONObject(plain ?: "{}").optJSONObject("call")?.toString()
                        } catch (_: Throwable) {
                            null
                        }
                        if (!callJson.isNullOrBlank()) {
                            val peerName = dm.partnerName.ifBlank {
                                contactNames[dm.partnerPhoneHash].orEmpty()
                            }
                            runCatching {
                                CallSignalRouter.route(
                                    context = context,
                                    store = store,
                                    roomHash = dm.roomHash,
                                    peerName = peerName,
                                    callJson = callJson,
                                    roomSecret = secret
                                )
                            }
                        }
                    }
                    val shouldAlert = !latestIsCall && !dm.iBlocked &&
                        isFromPartner &&
                        dm.unreadCount > 0 &&
                        !dm.latestDeleted &&
                        dm.latestMsgId > prevNotified &&
                        dm.latestMsgId > prevRead &&
                        WesalApp.activeRoomHash != dm.roomHash &&
                        // v1.68: archived rooms must never ring.
                        existing?.archived != true

                    val label = existing?.customLabel?.ifBlank { null }
                        ?: contactNames[dm.partnerPhoneHash].orEmpty()

                    val updatedRoom = SavedRoom(
                        roomHash = dm.roomHash,
                        displayCode = CryptoManager.formatPhonePretty(dm.partnerPhoneDisplay),
                        pin = "",
                        normalizedSecret = secret,
                        customLabel = label,
                        partnerName = dm.partnerName.ifBlank { existing?.partnerName.orEmpty() },
                        partnerPhoneHash = dm.partnerPhoneHash,
                        partnerPhoneDisplay = dm.partnerPhoneDisplay,
                        partnerAbout = dm.partnerAbout,
                        partnerPubSpki = dm.partnerPubSpki.ifBlank { existing?.partnerPubSpki.orEmpty() },
                        iBlocked = dm.iBlocked,
                        blockedMe = dm.blockedMe,
                        lastPreview = preview,
                        lastMessageAt = maxOf(existing?.lastMessageAt ?: 0L, dm.latestCreatedAtMs),
                        lastMessageId = maxOf(existing?.lastMessageId ?: 0L, dm.latestMsgId),
                        lastReadId = prevRead,
                        lastMsgMine = dm.latestSenderId.isNotEmpty() && dm.latestSenderId == deviceId,
                        lastNotifiedId = if (shouldAlert) maxOf(prevNotified, dm.latestMsgId) else prevNotified,
                        unreadCount = if (WesalApp.activeRoomHash == dm.roomHash) 0 else dm.unreadCount,
                        partnerOnline = dm.partnerOnline,
                        partnerAvatarVer = maxOf(existing?.partnerAvatarVer ?: 0L, dm.partnerAvatarVer),
                        createdAt = existing?.createdAt ?: dm.latestCreatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    )
                    store.upsertRoom(updatedRoom)

                    if (shouldAlert) {
                        notifyNewMessage(context, updatedRoom, updatedRoom.effectiveTitle(), preview, dm.unreadCount)
                    }
                }

            }
        }

        // 1b. Discover group chats I was added to & unwrap the shared group key
        if (store.isPhoneRegistered()) {
            val myHash = store.getMyPhoneHash()
            val authHash = store.getAuthTokenHash()
            val groupsRes = SupabaseApi.listMyGroups(myHash, authHash)
            if (groupsRes is ApiResult.Success) {
                val identity = store.getOrCreateIdentityEcdhPair()
                for (g in groupsRes.data) {
                    val existing = store.getRoom(g.roomHash)
                    val secret = existing?.normalizedSecret?.takeIf { it.startsWith(CryptoManager.ECDH_PREFIX) }
                        ?: try {
                            if (g.wrappedKeyEnc.isBlank() || g.creatorPubSpki.isBlank()) continue
                            val wrapKey = if (g.creatorHash == myHash) {
                                CryptoManager.deriveAesKey(
                                    CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, identity.publicSpkiB64, g.roomHash),
                                    g.roomHash
                                )
                            } else {
                                val dmRoom = CryptoManager.deriveDmRoomHash(myHash, g.creatorHash)
                                CryptoManager.deriveAesKey(
                                    CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, g.creatorPubSpki, dmRoom),
                                    dmRoom
                                )
                            }
                            CryptoManager.decryptString(g.wrappedKeyEnc, wrapKey) ?: continue
                        } catch (_: Throwable) { continue }

                    val groupKey = CryptoManager.deriveAesKey(secret, g.roomHash)
                    val groupName = CryptoManager.decryptString(g.groupNameEnc, groupKey)
                        ?.ifBlank { null } ?: existing?.groupName?.ifBlank { null } ?: "مجموعة وصال 👥"
                    val preview = when {
                        store.isChatLocked(g.roomHash) -> store.lockedChatPreview()
                        g.latestMsgId <= 0L -> existing?.lastPreview.orEmpty()
                        g.latestDeleted -> "🚫 رسالة محذوفة"
                        g.latestMsgType == "image" -> "📷 صورة"
                        g.latestMsgType == "voice" -> "🎤 رسالة صوتية"
                        g.latestMsgType == "file" -> "📎 ملف"
                        g.latestMsgType == "location" -> "📍 موقع"
                        g.latestPayloadEnc.isNotEmpty() -> {
                            val plain = CryptoManager.decryptString(g.latestPayloadEnc, groupKey)
                            if (plain != null) payloadPreview(plain) else "رسالة مشفّرة جديدة"
                        }
                        else -> existing?.lastPreview.orEmpty()
                    }
                    val prevNotified = existing?.lastNotifiedId ?: 0L
                    val prevRead = maxOf(existing?.lastReadId ?: 0L, g.myLastReadId)
                    val isFromOther = g.latestSenderId.isNotEmpty() && g.latestSenderId != deviceId
                    val shouldAlert = isFromOther && g.unreadCount > 0 && !g.latestDeleted &&
                        g.latestMsgId > prevNotified && g.latestMsgId > prevRead &&
                        WesalApp.activeRoomHash != g.roomHash
                    val updated = SavedRoom(
                        roomHash = g.roomHash,
                        displayCode = "",
                        normalizedSecret = secret,
                        customLabel = existing?.customLabel.orEmpty(),
                        partnerName = groupName,
                        isGroup = true,
                        groupName = groupName,
                        groupCreatorHash = g.creatorHash,
                        groupMemberCount = g.memberCount,
                        lastPreview = preview,
                        lastMessageAt = maxOf(existing?.lastMessageAt ?: 0L, g.latestCreatedAtMs),
                        lastMessageId = maxOf(existing?.lastMessageId ?: 0L, g.latestMsgId),
                        lastReadId = prevRead,
                        lastMsgMine = g.latestSenderId.isNotEmpty() && g.latestSenderId == deviceId,
                        lastNotifiedId = if (shouldAlert) maxOf(prevNotified, g.latestMsgId) else prevNotified,
                        unreadCount = if (WesalApp.activeRoomHash == g.roomHash) 0 else g.unreadCount,
                        createdAt = existing?.createdAt ?: System.currentTimeMillis()
                    )
                    store.upsertRoom(updated)
                    if (shouldAlert) {
                        notifyNewMessage(context, updated, groupName, preview, g.unreadCount)
                    }
                }
            }
        }

        // Persistent AI companions run on the enabling phone. This pass is
        // deliberately before the legacy-room early return below.
        AiCompanionEngine.processEnabledRooms(context, store)

        // 2. Also poll any non-phone legacy/auto-paired rooms
        val otherRooms = store.getRooms().filterNot { it.isPhoneDm() }
        if (otherRooms.isEmpty()) return@withContext
        val result = SupabaseApi.checkUnread(otherRooms, deviceId)
        if (result !is ApiResult.Success) return@withContext

        val roomMap = otherRooms.associateBy { it.roomHash }
        for (info in result.data) {
            val saved = roomMap[info.roomHash] ?: continue
            if (!info.isMember) continue

            val key = CryptoManager.deriveAesKey(saved.normalizedSecret, saved.roomHash)
            val partnerName = info.partnerNameEnc
                ?.let { CryptoManager.decryptString(it, key) }
                ?.takeIf { it.isNotBlank() }
                ?: saved.partnerName

            val preview = when {
                info.latestMsgId <= 0L -> saved.lastPreview
                info.latestDeleted -> "🚫 رسالة محذوفة"
                info.latestMsgType == "image" -> "📷 صورة جديدة"
                info.latestMsgType == "voice" -> "🎤 رسالة صوتية"
                info.latestMsgType == "file" -> "📎 ملف"
                info.latestMsgType == "location" -> "📍 موقع"
                info.latestPayloadEnc.isNotEmpty() -> {
                    val plain = CryptoManager.decryptString(info.latestPayloadEnc, key)
                    if (plain != null) payloadPreview(plain) else "رسالة مشفّرة جديدة"
                }
                else -> saved.lastPreview
            }

            val isFromPartner = info.latestSenderId.isNotEmpty() && info.latestSenderId != deviceId
            val latestIsCall = info.latestPayloadEnc.isNotEmpty() &&
                (CryptoManager.decryptString(info.latestPayloadEnc, key)
                    ?.let { isCallSignalPayload(it) } == true)
            val shouldAlert = !latestIsCall && isFromPartner &&
                info.unreadCount > 0 &&
                !info.latestDeleted &&
                info.latestMsgId > saved.lastNotifiedId &&
                info.latestMsgId > saved.lastReadId &&
                WesalApp.activeRoomHash != saved.roomHash

            store.updateRoom(saved.roomHash) { r ->
                r.copy(
                    partnerName = partnerName,
                    partnerOnline = info.partnerOnline,
                    unreadCount = if (WesalApp.activeRoomHash == r.roomHash) 0 else info.unreadCount,
                    lastPreview = preview,
                    lastMsgMine = if (info.latestMsgId > 0L) info.latestSenderId == deviceId else r.lastMsgMine,
                    lastMsgRead = if (info.latestMsgId > 0L && info.latestSenderId == deviceId) {
                        info.latestMsgId in 1..info.partnerLastReadId
                    } else {
                        r.lastMsgRead
                    },
                    lastMessageId = maxOf(r.lastMessageId, info.latestMsgId),
                    lastMessageAt = maxOf(r.lastMessageAt, info.latestCreatedAtMs),
                    lastNotifiedId = if (shouldAlert) maxOf(r.lastNotifiedId, info.latestMsgId) else r.lastNotifiedId
                )
            }

            if (shouldAlert) {
                val title = partnerName.ifBlank { saved.customLabel.ifBlank { "وصال" } }
                notifyNewMessage(context, saved, title, preview, info.unreadCount)
            }
        }
    }
}
