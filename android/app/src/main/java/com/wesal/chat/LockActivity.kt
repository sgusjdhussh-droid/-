package com.wesal.chat

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.wesal.chat.databinding.ActivityLockBinding

/** App-lock screen: local PIN (hashed on-device) or the device credential (fingerprint/pattern). */
class LockActivity : AppCompatActivity() {

    private lateinit var b: ActivityLockBinding
    private lateinit var store: LocalStore

    private val deviceUnlockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) unlock()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        store = LocalStore(this)
        if (!store.isAppLockEnabled()) {
            finish()
            return
        }
        b = ActivityLockBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)

        val keyguard = getSystemService(KeyguardManager::class.java)
        val deviceSecure = try { keyguard?.isDeviceSecure == true } catch (_: Throwable) { false }
        b.btnDeviceUnlock.visibility = if (deviceSecure) View.VISIBLE else View.GONE
        b.btnDeviceUnlock.setOnClickListener {
            try {
                @Suppress("DEPRECATION")
                val intent = keyguard?.createConfirmDeviceCredentialIntent("فتح وصال", "أكّد هويتك للمتابعة")
                if (intent != null) deviceUnlockLauncher.launch(intent)
            } catch (_: Throwable) {
            }
        }

        b.btnUnlock.setOnClickListener { tryPin() }
        b.etLockPin.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                tryPin()
                true
            } else false
        }
    }

    private fun tryPin() {
        val pin = b.etLockPin.text?.toString()?.trim().orEmpty()
        if (store.verifyAppLockPin(pin)) {
            unlock()
        } else {
            b.tvLockError.text = "رمز غير صحيح — حاول تاني"
            b.tvLockError.visibility = View.VISIBLE
            b.etLockPin.text?.clear()
            if (UiKit.animationsEnabled(this)) {
                b.etLockPin.animate().translationX(10f).setDuration(50L).withEndAction {
                    b.etLockPin.animate().translationX(0f).setDuration(120L).start()
                }.start()
            }
        }
    }

    private fun unlock() {
        WesalApp.appLocked = false
        finish()
        overridePendingTransition(R.anim.activity_close_enter, R.anim.activity_close_exit)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        moveTaskToBack(true)
    }
}
