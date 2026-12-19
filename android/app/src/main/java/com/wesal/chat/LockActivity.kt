package com.wesal.chat

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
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
        val biometricAvailable = try {
            BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (_: Throwable) {
            false
        }
        b.btnDeviceUnlock.visibility = if (biometricAvailable) View.VISIBLE else View.GONE
        b.btnDeviceUnlock.setOnClickListener { showBiometricPrompt() }

        // Keep the device PIN/pattern/password as an explicit fallback even
        // when biometrics exist; this is independent of Wesal's local PIN.
        b.btnSystemCredentialUnlock.visibility = if (deviceSecure) View.VISIBLE else View.GONE
        b.btnSystemCredentialUnlock.setOnClickListener {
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

    private fun showBiometricPrompt() {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlock()
                }

                override fun onAuthenticationFailed() {
                    b.tvLockError.text = "تعذر التحقق — حاول مرة تانية"
                    b.tvLockError.visibility = View.VISIBLE
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        b.tvLockError.text = errString
                        b.tvLockError.visibility = View.VISIBLE
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("فتح وصال")
            .setSubtitle("أكّد هويتك بالبصمة أو الوجه")
            .setNegativeButtonText("إلغاء")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        prompt.authenticate(info)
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
