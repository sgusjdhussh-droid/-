package com.wesal.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityMainBinding
import com.wesal.chat.databinding.DialogShareCodeBinding
import com.wesal.chat.databinding.DialogWelcomeBinding
import com.wesal.chat.databinding.SheetCreateRoomBinding
import com.wesal.chat.databinding.SheetJoinRoomBinding
import com.wesal.chat.databinding.SheetSettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var store: LocalStore
    private lateinit var adapter: RoomsAdapter
    private var homePollJob: Job? = null

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        WesalApp.syncBackgroundServiceState(this)
        updateHeaderMeta()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalStore(this)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !store.isDarkMode()
            isAppearanceLightNavigationBars = !store.isDarkMode()
        }

        ViewCompat.setOnApplyWindowInsetsListener(b.rootLayout) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            b.topBar.setPadding(dp(16), sys.top + dp(10), dp(16), dp(10))
            b.rvRooms.setPadding(dp(12), dp(6), dp(12), sys.bottom + dp(24))
            insets
        }

        adapter = RoomsAdapter(
            onClick = { room -> openChat(room.roomHash) },
            onLongClick = { room -> showRoomOptionsDialog(room) }
        )
        b.rvRooms.layoutManager = LinearLayoutManager(this)
        b.rvRooms.adapter = adapter

        b.btnCreateRoom.setOnClickListener {
            ensureNameThen { showCreateRoomSheet() }
        }
        b.btnJoinRoom.setOnClickListener {
            ensureNameThen { showJoinRoomSheet() }
        }
        b.btnTheme.setOnClickListener {
            val next = !store.isDarkMode()
            store.setDarkMode(next)
            WesalApp.applySavedTheme(next)
            recreate()
        }
        b.btnSettings.setOnClickListener { showSettingsSheet() }
        b.tvBgStatus.setOnClickListener { showSettingsSheet() }

        if (store.getDisplayName().isBlank()) {
            showWelcomeDialog()
        } else {
            requestNotifPermissionIfNeeded()
        }

        refreshRoomList()
    }

    override fun onResume() {
        super.onResume()
        WesalApp.activeRoomHash = null
        refreshRoomList()
        updateHeaderMeta()
        WesalApp.syncBackgroundServiceState(this)
        startHomePolling()
    }

    override fun onPause() {
        homePollJob?.cancel()
        super.onPause()
    }

    private fun startHomePolling() {
        homePollJob?.cancel()
        homePollJob = lifecycleScope.launch {
            while (isActive) {
                if (store.getRooms().isNotEmpty()) {
                    try {
                        NotificationHelper.pollUnreadAndNotify(this@MainActivity, store)
                        refreshRoomList()
                    } catch (_: Throwable) {
                    }
                }
                delay(AppConfig.HOME_SYNC_MS)
            }
        }
    }

    private fun refreshRoomList() {
        val rooms = store.getRooms()
        adapter.submitList(rooms)
        if (rooms.isEmpty()) {
            b.rvRooms.visibility = View.GONE
            b.emptyState.visibility = View.VISIBLE
        } else {
            b.rvRooms.visibility = View.VISIBLE
            b.emptyState.visibility = View.GONE
        }
        updateHeaderMeta()
    }

    private fun updateHeaderMeta() {
        val name = store.getDisplayName()
        b.tvGreeting.text = if (name.isNotBlank()) "أهلاً، $name" else "اضغط الإعدادات لكتابة اسمك"
        val liveOn = store.isLiveBgEnabled()
        b.tvBgStatus.text = if (liveOn) "🔔 الإشعارات الفورية: مفعّلة" else "🔕 الإشعارات الفورية: متوقفة"
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun ensureNameThen(action: () -> Unit) {
        if (store.getDisplayName().isNotBlank()) {
            action()
        } else {
            showWelcomeDialog(onSaved = action)
        }
    }

    private fun showWelcomeDialog(onSaved: (() -> Unit)? = null) {
        val vb = DialogWelcomeBinding.inflate(layoutInflater)
        vb.etName.setText(store.getDisplayName())
        val dlg = MaterialAlertDialogBuilder(this)
            .setView(vb.root)
            .setCancelable(store.getDisplayName().isNotBlank())
            .create()

        vb.btnStart.setOnClickListener {
            val name = vb.etName.text?.toString()?.trim().orEmpty()
            if (name.length < 2) {
                vb.etName.error = "اكتب اسم من حرفين على الأقل"
                return@setOnClickListener
            }
            store.setDisplayName(name)
            updateHeaderMeta()
            dlg.dismiss()
            requestNotifPermissionIfNeeded()
            onSaved?.invoke()
        }
        dlg.show()
    }

    private fun showCreateRoomSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetCreateRoomBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        var currentAutoCode = CryptoManager.generatePairingCode()
        sb.tvGeneratedCode.text = currentAutoCode

        sb.btnRegenerate.setOnClickListener {
            currentAutoCode = CryptoManager.generatePairingCode()
            sb.tvGeneratedCode.text = currentAutoCode
        }

        sb.toggleMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val isAuto = checkedId == sb.btnModeAuto.id
            sb.autoCodeContainer.visibility = if (isAuto) View.VISIBLE else View.GONE
            sb.customCodeContainer.visibility = if (isAuto) View.GONE else View.VISIBLE
            sb.tvError.visibility = View.GONE
        }

        sb.btnConfirmCreate.setOnClickListener {
            val isAuto = sb.toggleMode.checkedButtonId == sb.btnModeAuto.id
            val displayCode: String
            val pin: String
            if (isAuto) {
                displayCode = currentAutoCode
                pin = ""
            } else {
                displayCode = sb.etCustomCode.text?.toString()?.trim().orEmpty()
                pin = CryptoManager.normalizeDigits(sb.etCustomPin.text?.toString()?.trim().orEmpty())
                if (displayCode.length < 6) {
                    showSheetError(sb.tvError, "اكتب كود مخصص من 6 حروف أو أرقام على الأقل لحماية المحادثة")
                    return@setOnClickListener
                }
            }

            val label = sb.etRoomLabel.text?.toString()?.trim().orEmpty()
            val secret = CryptoManager.normalizeSecret(displayCode, pin)
            sb.tvError.visibility = View.GONE
            sb.btnConfirmCreate.isEnabled = false
            sb.progress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val (roomHash, nameEnc, labelEnc) = withContext(Dispatchers.Default) {
                    val hash = CryptoManager.deriveRoomHash(secret)
                    val key = CryptoManager.deriveAesKey(secret, hash)
                    val myName = store.getDisplayName().ifBlank { "مستخدم" }
                    val nEnc = CryptoManager.encryptString(myName, key)
                    val lEnc = if (label.isNotEmpty()) CryptoManager.encryptString(label, key) else null
                    Triple(hash, nEnc, lEnc)
                }

                when (val res = SupabaseApi.createRoom(roomHash, store.getOrCreateDeviceId(), nameEnc, labelEnc)) {
                    is ApiResult.Success -> {
                        val saved = SavedRoom(
                            roomHash = roomHash,
                            displayCode = displayCode,
                            pin = pin,
                            normalizedSecret = secret,
                            customLabel = label,
                            createdAt = System.currentTimeMillis()
                        )
                        store.upsertRoom(saved)
                        refreshRoomList()
                        WesalApp.syncBackgroundServiceState(this@MainActivity)
                        dialog.dismiss()
                        showShareCodeDialog(saved, openChatOnConfirm = true)
                    }
                    is ApiResult.Error -> {
                        sb.btnConfirmCreate.isEnabled = true
                        sb.progress.visibility = View.GONE
                        showSheetError(sb.tvError, res.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showJoinRoomSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetJoinRoomBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        sb.btnPaste.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
            if (clipText.isBlank()) {
                Toast.makeText(this, "الحافظة فارغة", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val extractedCode = CryptoManager.extractCodeFromText(clipText)
            sb.etJoinCode.setText(extractedCode)
            // Also extract optional PIN line if present in invite message
            val pinLine = clipText.lines().firstOrNull {
                it.contains("PIN", ignoreCase = true) && it.contains(":")
            }
            if (pinLine != null) {
                val p = pinLine.substringAfter(':').trim()
                if (p.isNotEmpty()) sb.etJoinPin.setText(p)
            }
            sb.tvError.visibility = View.GONE
        }

        sb.btnConfirmJoin.setOnClickListener {
            val rawInput = sb.etJoinCode.text?.toString()?.trim().orEmpty()
            val pin = CryptoManager.normalizeDigits(sb.etJoinPin.text?.toString()?.trim().orEmpty())
            val extracted = CryptoManager.extractCodeFromText(rawInput)
            if (extracted.length < 4) {
                showSheetError(sb.tvError, "من فضلك اكتب أو الصق كود المحادثة")
                return@setOnClickListener
            }

            val secret = CryptoManager.normalizeSecret(extracted, pin)
            sb.tvError.visibility = View.GONE
            sb.btnConfirmJoin.isEnabled = false
            sb.progress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val (roomHash, nameEnc, aesKey) = withContext(Dispatchers.Default) {
                    val hash = CryptoManager.deriveRoomHash(secret)
                    val key = CryptoManager.deriveAesKey(secret, hash)
                    val myName = store.getDisplayName().ifBlank { "مستخدم" }
                    Triple(hash, CryptoManager.encryptString(myName, key), key)
                }

                when (val res = SupabaseApi.joinRoom(roomHash, store.getOrCreateDeviceId(), nameEnc)) {
                    is ApiResult.Success -> {
                        val jr = res.data
                        val partnerName = jr.partner?.displayNameEnc
                            ?.let { CryptoManager.decryptString(it, aesKey) }
                            .orEmpty()
                        val label = jr.roomLabelEnc
                            ?.let { CryptoManager.decryptString(it, aesKey) }
                            .orEmpty()
                        val existing = store.getRoom(roomHash)
                        val saved = (existing ?: SavedRoom(
                            roomHash = roomHash,
                            displayCode = extracted,
                            pin = pin,
                            normalizedSecret = secret
                        )).copy(
                            partnerName = partnerName.ifBlank { existing?.partnerName.orEmpty() },
                            customLabel = label.ifBlank { existing?.customLabel.orEmpty() },
                            partnerOnline = jr.partner?.isOnline ?: false
                        )
                        store.upsertRoom(saved)
                        refreshRoomList()
                        WesalApp.syncBackgroundServiceState(this@MainActivity)
                        dialog.dismiss()
                        openChat(roomHash)
                    }
                    is ApiResult.Error -> {
                        sb.btnConfirmJoin.isEnabled = true
                        sb.progress.visibility = View.GONE
                        showSheetError(sb.tvError, res.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showShareCodeDialog(room: SavedRoom, openChatOnConfirm: Boolean) {
        val db = DialogShareCodeBinding.inflate(layoutInflater)
        db.tvCode.text = room.displayCode
        if (room.pin.isNotEmpty()) {
            db.tvPinHint.visibility = View.VISIBLE
            db.tvPinHint.text = "الرقم السري (PIN): ${room.pin}"
        }
        db.btnOpenChat.visibility = if (openChatOnConfirm) View.VISIBLE else View.GONE

        val dlg = MaterialAlertDialogBuilder(this)
            .setView(db.root)
            .create()

        db.btnCopyCode.setOnClickListener {
            val copyText = if (room.pin.isNotEmpty()) {
                "${room.displayCode}\nPIN: ${room.pin}"
            } else {
                room.displayCode
            }
            copyToClipboard(copyText, "تم نسخ الكود ✓")
        }
        db.btnShareInvite.setOnClickListener {
            shareInvite(room)
        }
        db.btnOpenChat.setOnClickListener {
            dlg.dismiss()
            openChat(room.roomHash)
        }
        dlg.show()
    }

    private fun showRoomOptionsDialog(room: SavedRoom) {
        val items = arrayOf(
            "عرض / نسخ كود المحادثة",
            "مشاركة الدعوة",
            "مغادرة وحذف المحادثة"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(room.effectiveTitle())
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showShareCodeDialog(room, openChatOnConfirm = false)
                    1 -> shareInvite(room)
                    2 -> confirmLeaveRoom(room)
                }
            }
            .show()
    }

    private fun confirmLeaveRoom(room: SavedRoom) {
        MaterialAlertDialogBuilder(this)
            .setTitle("مغادرة المحادثة؟")
            .setMessage("سيتم حذف المحادثة من جهازك وفك ربطك بالغرفة (ولو الطرف الآخر غادر أيضاً تُحذف جميع الرسائل من السيرفر نهائياً).")
            .setPositiveButton("مغادرة وحذف") { _, _ ->
                lifecycleScope.launch {
                    SupabaseApi.leaveRoom(room.roomHash, store.getOrCreateDeviceId())
                    store.deleteRoom(room.roomHash)
                    NotificationHelper.cancelRoomNotification(this@MainActivity, room.roomHash)
                    refreshRoomList()
                    WesalApp.syncBackgroundServiceState(this@MainActivity)
                    Toast.makeText(this@MainActivity, "تمت المغادرة بنجاح", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        sb.etDisplayName.setText(store.getDisplayName())
        sb.swLiveBg.isChecked = store.isLiveBgEnabled()
        sb.swDarkMode.isChecked = store.isDarkMode()
        val devShort = store.getOrCreateDeviceId().takeLast(8)
        sb.tvDeviceInfo.text =
            "وصال الإصدار ${BuildConfig.VERSION_NAME}\nتشفير طرف لطرف: AES-256-GCM + PBKDF2-SHA256\nمعرّف الجهاز: ...$devShort"

        sb.btnSaveSettings.setOnClickListener {
            val newName = sb.etDisplayName.text?.toString()?.trim().orEmpty()
            if (newName.length < 2) {
                sb.etDisplayName.error = "اكتب اسم من حرفين على الأقل"
                return@setOnClickListener
            }
            val oldDark = store.isDarkMode()
            val newDark = sb.swDarkMode.isChecked
            val newBg = sb.swLiveBg.isChecked

            store.setDisplayName(newName)
            store.setLiveBgEnabled(newBg)
            store.setDarkMode(newDark)

            if (newBg) requestNotifPermissionIfNeeded()
            WesalApp.syncBackgroundServiceState(this)
            updateHeaderMeta()
            dialog.dismiss()
            Toast.makeText(this, "تم حفظ الإعدادات ✓", Toast.LENGTH_SHORT).show()

            if (oldDark != newDark) {
                WesalApp.applySavedTheme(newDark)
                recreate()
            }
        }
        dialog.show()
    }

    private fun openChat(roomHash: String) {
        startActivity(
            Intent(this, ChatActivity::class.java).putExtra(ChatActivity.EXTRA_ROOM_HASH, roomHash)
        )
    }

    private fun copyToClipboard(text: String, toast: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Wesal Code", text))
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
    }

    private fun shareInvite(room: SavedRoom) {
        val invite = CryptoManager.buildInviteMessage(room.displayCode, room.pin)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, invite)
        }
        startActivity(Intent.createChooser(intent, "مشاركة دعوة وصال"))
    }

    private fun showSheetError(view: android.widget.TextView, message: String) {
        view.text = message
        view.visibility = View.VISIBLE
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
