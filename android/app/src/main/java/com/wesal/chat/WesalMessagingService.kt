package com.wesal.chat

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * The push receiver.
 *
 * Android starts this service when a push arrives — even when the app
 * was not running at all. The service does one thing: it wakes the
 * delivery up, which syncs the room, shows the notification, and stops.
 *
 * The push itself carries no content: only the hash of the room that
 * moved. The message is fetched through the normal encrypted sync, so
 * nobody can read a conversation from the push channel.
 */
class WesalMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        // The room is in the data payload, but it does not even matter:
        // the delivery asks the server what changed.
        DeliveryCoordinator.enqueueWakeUp(applicationContext)
    }

    override fun onNewToken(token: String) {
        // Firebase rotated the token: tell the server the new one, so it
        // keeps waking this phone up.
        PushManager.register(applicationContext, token)
    }
}
