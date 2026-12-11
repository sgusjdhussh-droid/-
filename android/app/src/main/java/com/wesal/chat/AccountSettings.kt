package com.wesal.chat

import org.json.JSONObject

/**
 * The preferences of the account live in the account.
 *
 * The settings used to live on the phone only, so a new phone (or a
 * phone that was reinstalled) started from the defaults: the fast
 * delivery was gone, the colours of the status bubbles were gone, the
 * dark mode was gone.
 *
 * Now they are saved in the account and follow it. The PIN of the app
 * lock and the key of the chat lock are NOT here — they never leave
 * the device, that is the whole point of them.
 */
object AccountSettings {

    /** The keys that travel with the account. */
    const val KEY_SYNC_SPEED = "sync_speed"
    const val KEY_DARK_MODE = "dark_mode"
    const val KEY_DATA_SAVER = "data_saver"
    const val KEY_LIVE_BG = "live_bg"
    const val KEY_BUBBLE_COLOR = "status_bubble_color"
    const val KEY_HIDE_TYPING = "hide_typing"

    /** The settings of this phone, as the account should see them. */
    fun collect(store: LocalStore): JSONObject = JSONObject().apply {
        put(KEY_SYNC_SPEED, store.getSyncSpeed().name)
        put(KEY_DARK_MODE, store.isDarkMode())
        put(KEY_DATA_SAVER, store.isDataSaver())
        put(KEY_LIVE_BG, store.isLiveBgEnabled())
        put(KEY_BUBBLE_COLOR, store.getStatusBubbleColor())
        put(KEY_HIDE_TYPING, store.isHideTyping())
    }

    /**
     * Applies the settings of the account to this phone.
     *
     * @return the keys that were really changed (empty when nothing
     *         had to be done).
     */
    fun apply(store: LocalStore, settings: JSONObject): Set<String> {
        val changed = LinkedHashSet<String>()
        // The values come FROM the account: applying them must not
        // push them back to the account.
        store.withoutAccountPush {

        val speed = settings.optString(KEY_SYNC_SPEED, "")
        if (speed.isNotBlank()) {
            val wanted = runCatching { DeliveryPolicy.Speed.valueOf(speed) }.getOrNull()
            if (wanted != null && wanted != store.getSyncSpeed()) {
                store.setSyncSpeed(wanted)
                changed.add(KEY_SYNC_SPEED)
            }
        }
        if (settings.has(KEY_DARK_MODE)) {
            val wanted = settings.optBoolean(KEY_DARK_MODE, true)
            if (wanted != store.isDarkMode()) {
                store.setDarkMode(wanted)
                changed.add(KEY_DARK_MODE)
            }
        }
        if (settings.has(KEY_DATA_SAVER)) {
            val wanted = settings.optBoolean(KEY_DATA_SAVER, false)
            if (wanted != store.isDataSaver()) {
                store.setDataSaver(wanted)
                changed.add(KEY_DATA_SAVER)
            }
        }
        if (settings.has(KEY_LIVE_BG)) {
            val wanted = settings.optBoolean(KEY_LIVE_BG, true)
            if (wanted != store.isLiveBgEnabled()) {
                store.setLiveBgEnabled(wanted)
                changed.add(KEY_LIVE_BG)
            }
        }
        if (settings.has(KEY_BUBBLE_COLOR)) {
            val wanted = settings.optInt(KEY_BUBBLE_COLOR, StatusBubbleView.DEFAULT_COLOR)
            if (wanted != store.getStatusBubbleColor()) {
                store.setStatusBubbleColor(wanted)
                changed.add(KEY_BUBBLE_COLOR)
            }
        }
        if (settings.has(KEY_HIDE_TYPING)) {
            val wanted = settings.optBoolean(KEY_HIDE_TYPING, false)
            if (wanted != store.isHideTyping()) {
                store.setHideTyping(wanted)
                changed.add(KEY_HIDE_TYPING)
            }
        }
        }
        return changed
    }
}
