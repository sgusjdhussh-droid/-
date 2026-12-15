package com.wesal.chat

import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The chat lock: a door of its own, with a key of its own.
 *
 * The app lock and the chat lock are two different things:
 *  - the app lock asks for a number code before the app opens;
 *  - the chat lock asks for a number code OR a pattern before ONE
 *    conversation opens, and that key is its own — changing the app
 *    lock never touches it, and the other way round.
 *
 * A locked conversation shows nothing: not in the recents, not in the
 * notification, not in the search. Only the name of the person stays.
 */
object ChatLockManager {

    /** The dialog that asks: number code or pattern? */
    fun askKind(
        activity: Activity,
        title: String = "🔐 قفل المحادثات",
        onPin: () -> Unit,
        onPattern: () -> Unit
    ) {
        val items = arrayOf(
            "🔢 رقم سري (4 أرقام)",
            "🔳 رسمة (نمط)"
        )
        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setItems(items) { _, which ->
                if (which == 0) onPin() else onPattern()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Asks for a new number code (twice) and saves it. */
    fun askNewPin(
        activity: Activity,
        store: LocalStore,
        title: String = "رقم سري لقفل المحادثات",
        onSaved: () -> Unit
    ) {
        val pinInput = EditText(activity).apply {
            hint = "رقم جديد (4-8 أرقام)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val confirmInput = EditText(activity).apply {
            hint = "أعد كتابة الرقم"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4))
            addView(pinInput)
            addView(confirmInput)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                val pin = pinInput.text?.toString()?.trim().orEmpty()
                val confirm = confirmInput.text?.toString()?.trim().orEmpty()
                when {
                    pin.length !in 4..8 || !pin.all { it.isDigit() } ->
                        Toast.makeText(activity, "الرقم لازم يكون 4-8 أرقام", Toast.LENGTH_SHORT).show()
                    pin != confirm ->
                        Toast.makeText(activity, "الرقمين مش متطابقين", Toast.LENGTH_SHORT).show()
                    else -> {
                        store.setChatLockPin(pin)
                        Toast.makeText(activity, "تم حفظ رقم قفل المحادثات ✓", Toast.LENGTH_SHORT).show()
                        onSaved()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Asks for the pattern twice and saves it. */
    fun askNewPattern(
        activity: AppCompatActivity,
        store: LocalStore,
        title: String = "رسمة قفل المحادثات",
        onSaved: () -> Unit
    ) {
        val pad = PatternLockView(activity)
        val hint = TextView(activity).apply {
            text = "ارسم نمطك (4 نقاط على الأقل) — دوس «تم» بعد ما تخلص"
            textSize = 13.5f
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 4))
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 4))
            addView(hint)
            addView(pad, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(activity, 240)
            ))
        }
        var first: String? = null
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("تم", null)
            .setNegativeButton("إلغاء", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val current = pad.pattern
                if (current.isBlank()) {
                    hint.text = "ارسم نمطك الأول 👆"
                    return@setOnClickListener
                }
                if (first == null) {
                    first = current
                    hint.text = "ارسم نفس النمط تاني للتأكيد"
                    pad.reset()
                } else if (first == current) {
                    store.setChatLockPattern(current)
                    Toast.makeText(activity, "تم حفظ رسمة قفل المحادثات ✓", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onSaved()
                } else {
                    hint.text = "النمطين مختلفين — ارسمه تاني"
                    first = null
                    pad.reset()
                }
            }
        }
        dialog.show()
    }

    /**
     * Asks for the key of the chat lock (number code or pattern, as it
     * was set) and calls [onOk] when it is right.
     */
    fun askKey(
        activity: AppCompatActivity,
        store: LocalStore,
        title: String = "🔒 محادثة مقفلة",
        message: String = "دخل المفتاح بتاعك عشان تفتح المحادثة دي.",
        onOk: () -> Unit,
        onFail: () -> Unit = {}
    ) {
        val biometricAvailable = runCatching {
            BiometricManager.from(activity).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }.getOrDefault(false)
        if (biometricAvailable) {
            MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setMessage("افتح ببصمة/وجه الجهاز أو أدخل مفتاح المحادثات المعتاد.")
                .setPositiveButton("بصمة أو وجه 🔐") { _, _ ->
                    authenticateBiometric(activity, onOk, onFail) {
                        askStoredKey(activity, store, title, message, onOk, onFail)
                    }
                }
                .setNeutralButton("استخدام المفتاح") { _, _ ->
                    askStoredKey(activity, store, title, message, onOk, onFail)
                }
                .setNegativeButton("رجوع") { _, _ -> onFail() }
                .show()
        } else {
            askStoredKey(activity, store, title, message, onOk, onFail)
        }
    }

    private fun askStoredKey(
        activity: AppCompatActivity,
        store: LocalStore,
        title: String,
        message: String,
        onOk: () -> Unit,
        onFail: () -> Unit
    ) {
        when (store.getChatLockKind()) {
            "pattern" -> askPatternKey(activity, store, title, message, onOk, onFail)
            else -> askPinKey(activity, store, title, message, onOk, onFail)
        }
    }

    private fun authenticateBiometric(
        activity: AppCompatActivity,
        onOk: () -> Unit,
        onFail: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onOk()

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT ||
                        errorCode == BiometricPrompt.ERROR_HW_UNAVAILABLE ||
                        errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS
                    ) onUnavailable() else onFail()
                }
            }
        )
        try {
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle("فتح محادثة مقفولة")
                .setSubtitle("أكّد هويتك بالبصمة أو الوجه")
                .setNegativeButtonText("إلغاء")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .build()
            prompt.authenticate(info)
        } catch (_: Throwable) {
            onUnavailable()
        }
    }

    private fun askPinKey(
        activity: AppCompatActivity,
        store: LocalStore,
        title: String,
        message: String,
        onOk: () -> Unit,
        onFail: () -> Unit
    ) {
        val input = EditText(activity).apply {
            hint = "الرقم السري"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 20), dp(activity, 8), dp(activity, 20), dp(activity, 4))
            addView(input)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage(message)
            .setView(container)
            .setCancelable(false)
            .setPositiveButton("فتح") { _, _ ->
                if (store.verifyChatLock(input.text?.toString()?.trim().orEmpty())) {
                    onOk()
                } else {
                    Toast.makeText(activity, "الرقم غلط ❌", Toast.LENGTH_SHORT).show()
                    onFail()
                }
            }
            .setNegativeButton("رجوع") { _, _ -> onFail() }
            .show()
    }

    private fun askPatternKey(
        activity: AppCompatActivity,
        store: LocalStore,
        title: String,
        message: String,
        onOk: () -> Unit,
        onFail: () -> Unit
    ) {
        val pad = PatternLockView(activity)
        val hint = TextView(activity).apply {
            text = message
            textSize = 13.5f
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 4))
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 4))
            addView(hint)
            addView(pad, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(activity, 240)
            ))
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setView(container)
            .setCancelable(false)
            .setPositiveButton("فتح", null)
            .setNegativeButton("رجوع", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (store.verifyChatLock(pad.pattern)) {
                    dialog.dismiss()
                    onOk()
                } else {
                    hint.text = "الرسمة غلط — ارسمها تاني"
                    pad.reset()
                }
            }
        }
        dialog.show()
    }

    /**
     * Locks a conversation. The key is asked for first when there is
     * none yet.
     */
    fun lockChat(
        activity: AppCompatActivity,
        store: LocalStore,
        roomHash: String,
        onLocked: () -> Unit = {}
    ) {
        if (!store.isChatLockCredentialSet()) {
            askKind(
                activity = activity,
                title = "🔐 اختار مفتاح قفل المحادثات",
                onPin = {
                    askNewPin(activity, store, "رقم قفل المحادثات") {
                        applyLock(store, roomHash)
                        onLocked()
                    }
                },
                onPattern = {
                    askNewPattern(activity, store) {
                        applyLock(store, roomHash)
                        onLocked()
                    }
                }
            )
            return
        }
        applyLock(store, roomHash)
        onLocked()
    }

    /** Unlocks a conversation — the key is always asked for. */
    fun unlockChat(
        activity: AppCompatActivity,
        store: LocalStore,
        roomHash: String,
        onUnlocked: () -> Unit = {},
        onFail: () -> Unit = {}
    ) {
        askKey(
            activity,
            store = store,
            title = "🔓 فك قفل المحادثة",
            message = "المحادثة دي مقفلة. ارسم نمطك أو اكتب رقمك السري عشان تفتحها.",
            onOk = {
                store.unlockedSessionChats.add(roomHash)
                onUnlocked()
            },
            onFail = onFail
        )
    }

    /** Locks a conversation and hides its content everywhere. */
    fun applyLock(store: LocalStore, roomHash: String) {
        store.setChatLocked(roomHash, true)
        store.unlockedSessionChats.remove(roomHash)
        // The content of the chat is not shown anywhere any more.
        store.updateRoom(roomHash) { it.copy(lastPreview = store.lockedChatPreview(), unreadCount = 0) }
    }

    private fun dp(activity: Activity, v: Int): Int =
        (v * activity.resources.displayMetrics.density).toInt()
}
