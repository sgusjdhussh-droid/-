package com.wesal.chat

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The push channel — the only way to wake a phone that is not running.
 *
 * The Realtime signal can only reach an app that is alive. When Android
 * killed the process (the user swiped the app away, the phone ran out
 * of memory, the device was off), nothing was listening. The old answer
 * was a permanent foreground service that polled the server for as long
 * as the phone was alive; that is the thing the user asked to get rid of.
 *
 * The right answer is a real push: the server sends a CONTENT-FREE
 * wake-up ("something moved in room X"), the phone wakes up, syncs that
 * room, shows the notification, and goes back to sleep. The message
 * itself still travels through the normal encrypted sync, so the push
 * layer can never read a conversation.
 *
 * THE CHANNEL IS ONLY THERE WHEN A FIREBASE PROJECT IS ATTACHED:
 *
 *   put the `google-services.json` of your Firebase project in
 *   `android/app/src/main/assets/` and the phone registers its token
 *   with the server. Without that file the app keeps working exactly as
 *   before (the Realtime signal plus the slow safety sweep), it simply
 *   cannot be woken from the outside.
 *
 * The file is read at runtime and turned into the Firebase options by
 * hand — the same four values the Google Gradle plugin would have
 * written into the resources, but without making the build depend on
 * another plugin.
 */
object PushManager {

    /** The name of the config file inside the assets. */
    private const val CONFIG_ASSET = "google-services.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var started = false

    /**
     * True when the app was built with a Firebase project — the only
     * case where the push channel exists at all.
     *
     * It never initialises anything: the question is only "is a project
     * attached?", and the answer is yes when the project's own file is
     * in the assets or when the SDK already has an app.
     */
    fun isAvailable(context: Context): Boolean {
        val app = context.applicationContext
        if (defaultApp(app) != null) return true
        return try {
            app.assets.open(CONFIG_ASSET).close()
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Registers the push token of this phone with the server. */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        // No Firebase project attached: there is no push channel, and
        // the app keeps working exactly as before.
        if (!isAvailable(app)) return
        // Build the app (from the project's own file) before the SDK is
        // asked for a token: the messaging SDK only talks to the default
        // app, and this is the call that makes it the default one.
        val ready = try {
            firebaseApp(app) != null
        } catch (_: Throwable) {
            false
        }
        if (!ready) return
        try {
            // The messaging SDK always talks to the default app, and the
            // app we just made IS the default one.
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                if (!task.isSuccessful) return@addOnCompleteListener
                val token = task.result ?: return@addOnCompleteListener
                register(app, token)
            }
        } catch (_: Throwable) {
            // No Firebase project, no push. The rest of the app does not
            // care: it never depended on this.
        }
    }

    /** Sends the token to the server (it is the server that wakes us up). */
    fun register(context: Context, token: String) {
        val app = context.applicationContext
        scope.launch {
            try {
                val store = LocalStore(app)
                if (store.getPushToken() == token) return@launch
                if (!store.isPhoneRegistered()) return@launch
                // The account secret is the proof: a stolen device id
                // alone cannot push to somebody else's phone.
                val res = SupabaseApi.registerPushToken(
                    accountId = store.getOrCreateDeviceId(),
                    deviceId = store.getInstallId(),
                    token = token,
                    authTokenHash = store.getAuthTokenHash()
                )
                if (res is ApiResult.Success) {
                    store.setPushToken(token)
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** Forgets the push token (the user turned the push off). */
    fun unregister(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                val store = LocalStore(app)
                if (store.isPhoneRegistered()) {
                    SupabaseApi.unregisterPushToken(
                        accountId = store.getOrCreateDeviceId(),
                        deviceId = store.getInstallId(),
                        authTokenHash = store.getAuthTokenHash()
                    )
                }
                store.clearPushToken()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * The Firebase app of this build — the default one when the project
     * was configured the normal way, and one built by hand from the
     * asset when it was not.
     */
    private fun firebaseApp(context: Context): FirebaseApp? {
        defaultApp(context)?.let { return it }
        // No app yet: build one from the project's own file. This call
        // creates the DEFAULT app, which is the one the messaging SDK
        // uses.
        val options = readOptions(context) ?: return null
        return FirebaseApp.initializeApp(context, options)
    }

    /** The default app of the SDK, when there is one. */
    private fun defaultApp(context: Context): FirebaseApp? {
        val apps = try {
            FirebaseApp.getApps(context)
        } catch (_: Throwable) {
            emptyList()
        }
        return apps.firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
    }

    /**
     * The four values the Firebase SDK needs, read from the project's
     * `google-services.json`.
     */
    private fun readOptions(context: Context): FirebaseOptions? {
        return try {
            val raw = context.assets.open(CONFIG_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
            val root = JSONObject(raw)
            val client = root.optJSONArray("client")?.optJSONObject(0) ?: return null
            val info = client.optJSONObject("client_info") ?: return null
            val project = root.optJSONObject("project_info") ?: return null
            val appId = info.optString("mobilesdk_app_id")
            val projectId = project.optString("project_id")
            val senderId = project.optString("project_number")
            val apiKey = client.optJSONArray("api_key")?.optJSONObject(0)?.optString("current_key").orEmpty()
            if (appId.isBlank() || projectId.isBlank() || senderId.isBlank() || apiKey.isBlank()) {
                return null
            }
            FirebaseOptions.Builder()
                .setApplicationId(appId)
                .setProjectId(projectId)
                .setGcmSenderId(senderId)
                .setApiKey(apiKey)
                .build()
        } catch (_: Throwable) {
            // No asset, or an unreadable one: no push channel.
            null
        }
    }
}
