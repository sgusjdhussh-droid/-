package com.wesal.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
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
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityMainBinding
import com.wesal.chat.databinding.DialogShareCodeBinding
import com.wesal.chat.databinding.SheetAddFriendBinding
import com.wesal.chat.databinding.SheetContactsBinding
import com.wesal.chat.databinding.SheetJoinRoomBinding
import com.wesal.chat.databinding.SheetSettingsBinding
import com.wesal.chat.databinding.SheetShortPinBinding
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
    private var pairPollJob: Job? = null
    private var radarAnimJob: Job? = null

    private var isInPairMode: Boolean = false
    private var activeHostPin: String? = null
    private var autoKnockEnabled: Boolean = true
    private var currentIncomingPair: PairHeartbeatResult? = null
    private var lastVibratedPairId: String? = null
    private var isApproving: Boolean = false
    private var didAutoOpenChat: Boolean = false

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

        didAutoOpenChat = savedInstanceState?.getBoolean(STATE_DID_AUTO_OPEN, false) ?: false
        isInPairMode = savedInstanceState?.getBoolean(STATE_IN_PAIR_MODE, false) ?: false
        activeHostPin = savedInstanceState?.getString(STATE_HOST_PIN)

        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !store.isDarkMode()
            isAppearanceLightNavigationBars = !store.isDarkMode()
        }

        ViewCompat.setOnApplyWindowInsetsListener(b.rootLayout) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            b.topBar.setPadding(dp(16), sys.top + dp(10), dp(16), dp(10))
            val bottom = maxOf(sys.bottom, ime.bottom)
            b.onboardingView.setPadding(0, 0, 0, bottom)
            b.autoPairView.setPadding(0, 0, 0, bottom)
            b.rvRooms.setPadding(dp(12), dp(6), dp(12), sys.bottom + dp(24))
            insets
        }

        setupToolbar()
        setupOnboarding()
        setupAutoPairControls()
        setupRoomsList()

        // Fresh launch shortcut: if already paired with a partner, open straight into the chat!
        val stayHome = intent.getBooleanExtra(EXTRA_STAY_HOME, false)
        val rooms = store.getRooms()
        if (!didAutoOpenChat && !stayHome && store.isAutoOpenEnabled() && store.getDisplayName().isNotBlank() && rooms.size == 1 && !rooms.first().isPhoneDm()) {
            didAutoOpenChat = true
            openChat(rooms.first().roomHash)
            return
        }

        updateActiveView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_DID_AUTO_OPEN, didAutoOpenChat)
        outState.putBoolean(STATE_IN_PAIR_MODE, isInPairMode)
        outState.putString(STATE_HOST_PIN, activeHostPin)
    }

    override fun onResume() {
        super.onResume()
        WesalApp.activeRoomHash = null
        updateActiveView()
        WesalApp.syncBackgroundServiceState(this)
    }

    override fun onPause() {
        stopAllLoops()
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing && isInPairMode && !isApproving) {
            // Release waiting lobby slot quietly if user backs out of app
            val devId = store.getOrCreateDeviceId()
            lifecycleScope.launch(Dispatchers.IO) {
                try { SupabaseApi.pairCancel(devId) } catch (_: Throwable) {}
            }
        }
        super.onDestroy()
    }

    private fun setupToolbar() {
        b.btnTheme.setOnClickListener {
            val next = !store.isDarkMode()
            store.setDarkMode(next)
            WesalApp.applySavedTheme(next)
            recreate()
        }
        b.btnSettings.setOnClickListener { showSettingsSheet() }
        b.btnAddFriend.setOnClickListener { showAddFriendSheet() }
        b.btnContacts.setOnClickListener { showContactsSheet() }
    }

    private fun setupOnboarding() {
        b.btnOnboardStart.setOnClickListener { submitOnboardingPhone() }
        b.etOnboardName.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitOnboardingPhone()
                true
            } else false
        }
        b.etOnboardPhone.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) {
                b.etOnboardName.requestFocus()
                true
            } else false
        }
        b.btnOnboardCountry.setOnClickListener { showCountryPicker() }
    }

    private fun submitOnboardingPhone() {
        val phoneRaw = b.etOnboardPhone.text?.toString()?.trim().orEmpty()
        val name = b.etOnboardName.text?.toString()?.trim().orEmpty()
        val pinRaw = b.etOnboardPin.text?.toString()?.trim().orEmpty()
        val countryDial = store.getDefaultCountryDial()

        if (phoneRaw.isBlank()) {
            b.etOnboardPhone.error = "ادخل رقم الهاتف"
            return
        }

        val e164 = CryptoManager.normalizePhoneE164(phoneRaw, countryDial)
        if (e164 == null) {
            b.etOnboardPhone.error = "رقم هاتف غير صحيح"
            return
        }

        if (name.length < 2) {
            b.etOnboardName.error = "اكتب اسم من حرفين على الأقل"
            return
        }

        if (pinRaw.isNotBlank() && (pinRaw.length != 4 || !pinRaw.all { it.isDigit() })) {
            b.etOnboardPin.error = "يجب أن يكون 4 أرقام"
            return
        }

        b.pbOnboard.visibility = View.VISIBLE
        b.btnOnboardStart.isEnabled = false
        b.tvOnboardError.visibility = View.GONE

        lifecycleScope.launch {
            val phoneHash = CryptoManager.derivePhoneHash(e164)
            val accountId = store.getOrCreateDeviceId()
            val authToken = store.getOrCreateAuthToken()
            val authTokenHash = CryptoManager.deriveAuthTokenHash(authToken)
            val ecdhPair = store.getOrCreateIdentityEcdhPair()

            val pinVerifierHash = if (pinRaw.isNotBlank()) {
                CryptoManager.derivePinVerifierHash(phoneHash, pinRaw)
            } else null

            val privBackupEnc = if (pinRaw.isNotBlank()) {
                CryptoManager.encryptPrivBackup(ecdhPair.privatePkcs8B64, pinRaw, phoneHash)
            } else null

            val res = SupabaseApi.registerPhoneRaw(
                phoneHash = phoneHash,
                phoneDisplay = CryptoManager.formatPhonePretty(e164),
                displayName = name,
                accountId = accountId,
                authTokenHash = authTokenHash,
                identityPubSpki = ecdhPair.publicSpkiB64,
                pinVerifierHash = pinVerifierHash,
                privBackupEnc = privBackupEnc
            )

            withContext(Dispatchers.Main) {
                b.pbOnboard.visibility = View.GONE
                b.btnOnboardStart.isEnabled = true
            }

            when {
                res.first != null -> {
                    val result = res.first!!
                    // Account recovery on a new device: if the server kept the
                    // original identity key, restore its private half from the
                    // PIN-encrypted backup so old DMs stay decryptable.
                    val restoredPair = if (
                        result.privBackupEnc.isNotBlank() && pinRaw.isNotBlank() &&
                        result.identityPubSpki.isNotBlank() &&
                        result.identityPubSpki != ecdhPair.publicSpkiB64
                    ) {
                        CryptoManager.decryptPrivateKeyBackup(result.privBackupEnc, phoneHash, pinRaw)
                            ?.let { CryptoManager.EncodedEcdhPair(it, result.identityPubSpki) }
                    } else null
                    store.savePhoneAccount(
                        phoneE164 = e164,
                        phoneHash = phoneHash,
                        accountId = result.accountId,
                        displayName = result.displayName,
                        about = result.about,
                        hasPin = result.hasPin,
                        countryDial = countryDial
                    )
                    store.setIdentityEcdhPair(restoredPair ?: ecdhPair)

                    withContext(Dispatchers.Main) {
                        if (result.hasPin) {
                            b.tvRecoveryBanner.visibility = View.VISIBLE
                            b.tvRecoveryBanner.text = "✓ تم حفظ رقمك السري لاسترجاع الحساب"
                        }
                        requestNotifPermissionIfNeeded()
                        isInPairMode = false
                        updateActiveView()
                        lifecycleScope.launch {
                            pollPhoneDmsOnce()
                        }
                    }
                }
                res.second != null -> {
                    val err = res.second!!
                    withContext(Dispatchers.Main) {
                        b.tvOnboardError.text = err.message
                        b.tvOnboardError.visibility = View.VISIBLE
                        if (err.code == "wrong_pin" || err.code == "pin_locked") {
                            b.etOnboardPin.requestFocus()
                        }
                    }
                }
            }
        }
    }

    private fun showCountryPicker() {
        val countries = CryptoManager.COUNTRIES
        val currentDial = store.getDefaultCountryDial()
        val items = countries.map { "${it.flag} ${it.nameAr} (+${it.dial})" }.toTypedArray()
        var selectedIndex = countries.indexOfFirst { it.dial == currentDial }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle("اختر دولة")
            .setSingleChoiceItems(items, selectedIndex) { _, which ->
                selectedIndex = which
            }
            .setPositiveButton("موافق") { _, _ ->
                val selected = countries[selectedIndex]
                store.setDefaultCountryDial(selected.dial)
                b.btnOnboardCountry.text = "${selected.flag} +${selected.dial}"
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private suspend fun pollPhoneDmsOnce() {
        val myPhoneHash = store.getMyPhoneHash()
        val authTokenHash = store.getAuthTokenHash()
        if (myPhoneHash.isBlank()) return

        when (val res = SupabaseApi.listMyDms(myPhoneHash, authTokenHash)) {
            is ApiResult.Success -> {
                val existingHashes = store.getRooms().map { it.roomHash }.toSet()
                for (dm in res.data) {
                    if (dm.roomHash !in existingHashes) {
                        val dmSecretBytes = CryptoManager.deriveDmSecret(
                            store.getOrCreateIdentityEcdhPair().privatePkcs8B64,
                            dm.partnerPubSpki,
                            dm.roomHash
                        )
                        val dmSecretB64 = CryptoManager.encodeBase64(dmSecretBytes)
                        val normalizedSecret = CryptoManager.ECDH_PREFIX + dmSecretB64
                        val savedRoom = SavedRoom(
                            roomHash = dm.roomHash,
                            displayCode = "",
                            normalizedSecret = normalizedSecret,
                            customLabel = "",
                            partnerName = dm.partnerName,
                            partnerPhoneHash = dm.partnerPhoneHash,
                            partnerPhoneDisplay = dm.partnerPhoneDisplay,
                            partnerAbout = dm.partnerAbout,
                            iBlocked = dm.iBlocked,
                            blockedMe = dm.blockedMe,
                            lastPreview = "",
                            lastMessageAt = dm.latestCreatedAtMs,
                            lastMessageId = dm.latestMsgId,
                            lastReadId = dm.myLastReadId,
                            unreadCount = dm.unreadCount,
                            partnerOnline = dm.partnerOnline
                        )
                        store.upsertRoom(savedRoom)
                    }
                }
                withContext(Dispatchers.Main) {
                    adapter.submitList(store.getRooms())
                }
            }
            is ApiResult.Error -> {}
        }
    }

    private fun setupAutoPairControls() {
        b.btnBackToRooms.setOnClickListener {
            cancelActivePairAndShowRooms()
        }
        b.btnExitPinMode.setOnClickListener {
            activeHostPin = null
            autoKnockEnabled = true
            b.activePinBanner.visibility = View.GONE
            lifecycleScope.launch {
                SupabaseApi.pairCancel(store.getOrCreateDeviceId())
                restartPairPolling()
            }
        }
        b.btnApproveKnock.setOnClickListener {
            val knock = currentIncomingPair ?: return@setOnClickListener
            approveIncomingKnock(knock)
        }
        b.btnRejectKnock.setOnClickListener {
            val knock = currentIncomingPair ?: return@setOnClickListener
            currentIncomingPair = null
            b.incomingKnockCard.visibility = View.GONE
            b.radarCard.visibility = View.VISIBLE
            lifecycleScope.launch {
                SupabaseApi.pairReject(knock.pairId, store.getOrCreateDeviceId())
                Toast.makeText(this@MainActivity, "تم رفض الطلب", Toast.LENGTH_SHORT).show()
                restartPairPolling()
            }
        }
        b.btnShortPin.setOnClickListener { showShortPinSheet() }
    }

    private fun setupRoomsList() {
        adapter = RoomsAdapter(
            onClick = { room -> openChat(room.roomHash) },
            onLongClick = { room -> showRoomOptionsDialog(room) }
        )
        b.rvRooms.layoutManager = LinearLayoutManager(this)
        b.rvRooms.adapter = adapter

        b.btnAddByPhone.setOnClickListener { showAddFriendSheet() }
        b.btnOpenContacts.setOnClickListener { showContactsSheet() }
        b.btnEmptyInvite.setOnClickListener {
            val invite = CryptoManager.buildAppInviteMessage(store.getDisplayName(), store.getMyPhoneE164())
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, invite)
                    },
                    "دعوة صديق إلى وصال"
                )
            )
        }
        b.btnOnboardSkipToPair.setOnClickListener {
            isInPairMode = true
            activeHostPin = null
            autoKnockEnabled = true
            currentIncomingPair = null
            updateActiveView()
        }
        b.tvBgStatus.setOnClickListener { showSettingsSheet() }
    }

    private fun updateActiveView() {
        stopAllLoops()
        val name = store.getDisplayName()
        val isPhoneRegistered = store.isPhoneRegistered()
        val rooms = store.getRooms()

        if (isInPairMode) {
            b.onboardingView.visibility = View.GONE
            b.autoPairView.visibility = View.VISIBLE
            b.roomsView.visibility = View.GONE
            b.btnBackToRooms.visibility =
                if (isPhoneRegistered || rooms.isNotEmpty()) View.VISIBLE else View.GONE
            showWaitingRadarUi(activeHostPin)
            startRadarAnimation()
            restartPairPolling()
            return
        }

        if (!isPhoneRegistered) {
            b.onboardingView.visibility = View.VISIBLE
            b.autoPairView.visibility = View.GONE
            b.roomsView.visibility = View.GONE
            if (name.isNotBlank()) {
                b.etOnboardName.setText(name)
            }
            return
        }

        if (name.isBlank()) {
            store.setDisplayName("مستخدم")
        }

        // Phone-registered home: WhatsApp-style chat/friend list. With zero
        // friends yet we show the "your number is ready" empty card instead of
        // forcing the legacy nearby radar.
        b.onboardingView.visibility = View.GONE
        b.autoPairView.visibility = View.GONE
        b.roomsView.visibility = View.VISIBLE
        refreshRoomsUi()
        updateHeaderMeta()
        updateToolbarButtons()
        startHomePolling()
    }

    private fun refreshRoomsUi() {
        val rooms = store.getRooms()
        if (::adapter.isInitialized) adapter.submitList(rooms)
        b.emptyChatsBox.visibility = if (rooms.isEmpty()) View.VISIBLE else View.GONE
        b.rvRooms.visibility = if (rooms.isEmpty()) View.GONE else View.VISIBLE
        if (store.isPhoneRegistered()) {
            b.tvMyPhoneCard.text = CryptoManager.formatPhonePretty(store.getMyPhoneE164())
        }
    }

    private fun updateToolbarButtons() {
        val isPhoneReg = store.isPhoneRegistered()
        b.btnAddFriend.visibility = if (isPhoneReg) View.VISIBLE else View.GONE
        b.btnContacts.visibility = if (isPhoneReg) View.VISIBLE else View.GONE
    }

    private fun stopAllLoops() {
        homePollJob?.cancel()
        pairPollJob?.cancel()
        radarAnimJob?.cancel()
    }

    private fun updateHeaderMeta() {
        val name = store.getDisplayName()
        b.tvGreeting.text = if (name.isNotBlank()) "أهلاً، $name" else ""
        b.tvBgStatus.text = if (store.isLiveBgEnabled()) "🔔 الإشعارات: مفعّلة" else "🔕 الإشعارات: متوقفة"
    }

    // --- Pulsing radar animation ---

    private fun startRadarAnimation() {
        radarAnimJob?.cancel()
        val interp = AccelerateDecelerateInterpolator()
        radarAnimJob = lifecycleScope.launch {
            while (isActive) {
                b.radarRingOuter.animate().scaleX(1.18f).scaleY(1.18f).alpha(0.12f)
                    .setDuration(950).setInterpolator(interp).start()
                b.radarRingInner.animate().scaleX(1.12f).scaleY(1.12f).alpha(0.32f)
                    .setDuration(950).setInterpolator(interp).start()
                delay(960)
                b.radarRingOuter.animate().scaleX(0.92f).scaleY(0.92f).alpha(0.45f)
                    .setDuration(950).setInterpolator(interp).start()
                b.radarRingInner.animate().scaleX(0.95f).scaleY(0.95f).alpha(0.75f)
                    .setDuration(950).setInterpolator(interp).start()
                delay(960)
            }
        }
    }

    // --- Automatic Zero-Code Pairing Loop ---

    private fun restartPairPolling() {
        pairPollJob?.cancel()
        pairPollJob = lifecycleScope.launch {
            val ecdh = withContext(Dispatchers.Default) { store.getOrCreatePendingEcdhPair() }
            val devId = store.getOrCreateDeviceId()
            val myName = store.getDisplayName().ifBlank { "مستخدم" }

            while (isActive && isInPairMode) {
                if (isApproving) {
                    delay(400)
                    continue
                }
                val res = SupabaseApi.pairAutoHeartbeat(
                    deviceId = devId,
                    name = myName,
                    pubSpki = ecdh.publicSpkiB64,
                    autoKnock = autoKnockEnabled,
                    pinCode = activeHostPin
                )
                if (!isActive || !isInPairMode) break

                when (res) {
                    is ApiResult.Success -> handleHeartbeat(res.data, ecdh)
                    is ApiResult.Error -> {
                        if (res.code == "pin_in_use") {
                            activeHostPin = CryptoManager.generateShortPin()
                            showWaitingRadarUi(activeHostPin)
                        } else {
                            b.tvRadarTitle.text = "جاري إعادة الاتصال..."
                            b.tvRadarDesc.text = "تأكد من الاتصال بالإنترنت — سيستمر البحث تلقائياً"
                        }
                    }
                }
                delay(1_400L)
            }
        }
    }

    private suspend fun handleHeartbeat(
        hb: PairHeartbeatResult,
        myEcdh: CryptoManager.EncodedEcdhPair
    ) {
        when (hb.mode) {
            "waiting" -> {
                currentIncomingPair = null
                b.incomingKnockCard.visibility = View.GONE
                b.radarCard.visibility = View.VISIBLE
                showWaitingRadarUi(activeHostPin)
                renderNearbyHosts(hb.nearbyHosts, myEcdh)
            }

            "knocking" -> {
                currentIncomingPair = null
                b.incomingKnockCard.visibility = View.GONE
                b.radarCard.visibility = View.VISIBLE
                b.nearbyContainer.visibility = View.GONE
                b.activePinBanner.visibility = View.GONE
                b.tvRadarIcon.text = "🔗"
                b.tvRadarTitle.text = "تم العثور على ${hb.hostName}!"
                b.tvRadarDesc.text = "في انتظار ${hb.hostName} يضغط «قبول» على جهازه... هتدخلوا الشات فوراً ⚡"
                b.pbRadar.visibility = View.VISIBLE
                b.btnRadarAction.visibility = View.VISIBLE
                b.btnRadarAction.text = "إلغاء الطلب"
                b.btnRadarAction.setOnClickListener {
                    autoKnockEnabled = false
                    lifecycleScope.launch {
                        SupabaseApi.pairCancel(store.getOrCreateDeviceId())
                        showWaitingRadarUi(null)
                    }
                }
            }

            "incoming_knock" -> {
                currentIncomingPair = hb
                b.radarCard.visibility = View.GONE
                b.incomingKnockCard.visibility = View.VISIBLE
                b.tvKnockAvatar.text = hb.guestName.trim().firstOrNull()?.uppercase() ?: "ض"
                (b.tvKnockAvatar.background.mutate() as? GradientDrawable)
                    ?.setColor(LocalStore.avatarColorFor(hb.guestDeviceId.ifEmpty { hb.guestName }))
                b.tvKnockName.text = "${hb.guestName} عايز يبدأ المحادثة معاك"
                b.btnApproveKnock.isEnabled = true
                b.btnApproveKnock.text = "قبول وبدء الشات الآن ✓"
                b.btnRejectKnock.isEnabled = true
                if (lastVibratedPairId != hb.pairId) {
                    lastVibratedPairId = hb.pairId
                    vibrateGentle()
                }
            }

            "approved_guest" -> {
                if (hb.roomHash.isBlank() || hb.hostPubSpki.isBlank()) return
                pairPollJob?.cancel()
                val secret = withContext(Dispatchers.Default) {
                    CryptoManager.deriveEcdhRoomSecret(
                        myPrivatePkcs8B64 = myEcdh.privatePkcs8B64,
                        peerPublicSpkiB64 = hb.hostPubSpki,
                        roomHash = hb.roomHash
                    )
                }
                val saved = SavedRoom(
                    roomHash = hb.roomHash,
                    displayCode = "ربط تلقائي 🔒",
                    normalizedSecret = secret,
                    partnerName = hb.hostName,
                    partnerOnline = true,
                    createdAt = System.currentTimeMillis()
                )
                store.upsertRoom(saved)
                store.rotatePendingEcdhPair()
                SupabaseApi.pairConsume(hb.pairId, store.getOrCreateDeviceId())
                isInPairMode = false
                activeHostPin = null
                currentIncomingPair = null
                didAutoOpenChat = true
                vibrateGentle()
                WesalApp.syncBackgroundServiceState(this)
                Toast.makeText(this, "تم الاتصال بـ ${hb.hostName} بنجاح 🔒", Toast.LENGTH_SHORT).show()
                openChat(saved.roomHash)
            }

            "approved_host" -> {
                // Only auto-open if already saved locally (normal path happens right inside approveIncomingKnock)
                val existing = store.getRoom(hb.roomHash)
                if (existing != null) {
                    isInPairMode = false
                    activeHostPin = null
                    openChat(existing.roomHash)
                }
            }

            "rejected" -> {
                currentIncomingPair = null
                autoKnockEnabled = false
                b.incomingKnockCard.visibility = View.GONE
                b.radarCard.visibility = View.VISIBLE
                b.nearbyContainer.visibility = View.GONE
                b.pbRadar.visibility = View.GONE
                b.tvRadarIcon.text = "✋"
                b.tvRadarTitle.text = "لم يتم قبول الطلب"
                b.tvRadarDesc.text = "رفض ${hb.hostName} طلب الاتصال. اضغط بالأسفل لإعادة البحث التلقائي."
                b.btnRadarAction.visibility = View.VISIBLE
                b.btnRadarAction.text = "إعادة البحث التلقائي ↻"
                b.btnRadarAction.setOnClickListener {
                    autoKnockEnabled = true
                    showWaitingRadarUi(null)
                    restartPairPolling()
                }
            }
        }
    }

    private fun showWaitingRadarUi(pin: String?) {
        if (!pin.isNullOrBlank()) {
            b.activePinBanner.visibility = View.VISIBLE
            b.tvActivePin.text = pin
            b.tvRadarIcon.text = "🔢"
            b.tvRadarTitle.text = "في انتظار إدخال الرقم..."
            b.tvRadarDesc.text = "على الجهاز التاني اضغط «4 أرقام» واكتب $pin — وهيتوصلوا فوراً!"
        } else {
            b.activePinBanner.visibility = View.GONE
            b.tvRadarIcon.text = "⚡"
            b.tvRadarTitle.text = "جاهز للاتصال التلقائي..."
            b.tvRadarDesc.text = "افتح تطبيق «وصال» على الجهاز التاني بس — هيلاقيك تلقائياً خلال ثانية من غير أي كود!"
        }
        b.pbRadar.visibility = View.GONE
        b.btnRadarAction.visibility = View.GONE
    }

    private fun renderNearbyHosts(hosts: List<NearbyHost>, myEcdh: CryptoManager.EncodedEcdhPair) {
        if (hosts.isEmpty() || activeHostPin != null) {
            b.nearbyContainer.visibility = View.GONE
            return
        }
        b.nearbyContainer.visibility = View.VISIBLE
        b.nearbyList.removeAllViews()
        for (h in hosts) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(this@MainActivity, R.drawable.bg_date_pill)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            val tv = TextView(this).apply {
                text = "📱  ${h.hostName}"
                textSize = 15f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btn = MaterialButton(this).apply {
                text = "اتصل ⚡"
                textSize = 13f
                setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.brand_on_primary))
                cornerRadius = dp(10)
                minWidth = 0
                minimumWidth = 0
                setPadding(dp(14), dp(4), dp(14), dp(4))
                setOnClickListener {
                    isEnabled = false
                    lifecycleScope.launch {
                        val r = SupabaseApi.pairKnock(
                            pairId = h.pairId,
                            guestDeviceId = store.getOrCreateDeviceId(),
                            guestName = store.getDisplayName().ifBlank { "مستخدم" },
                            guestPubSpki = myEcdh.publicSpkiB64
                        )
                        if (r is ApiResult.Error) {
                            Toast.makeText(this@MainActivity, r.message, Toast.LENGTH_SHORT).show()
                        }
                        restartPairPolling()
                    }
                }
            }
            row.addView(tv)
            row.addView(btn)
            b.nearbyList.addView(row)
        }
    }

    private fun approveIncomingKnock(knock: PairHeartbeatResult) {
        if (isApproving) return
        isApproving = true
        b.btnApproveKnock.isEnabled = false
        b.btnRejectKnock.isEnabled = false
        b.btnApproveKnock.text = "جاري التشفير والربط 🔒..."

        lifecycleScope.launch {
            val (roomHash, secret, hostNameEnc, guestNameEnc) = withContext(Dispatchers.Default) {
                val ecdh = store.getOrCreatePendingEcdhPair()
                val rh = CryptoManager.generateRandomRoomHash()
                val sec = CryptoManager.deriveEcdhRoomSecret(
                    myPrivatePkcs8B64 = ecdh.privatePkcs8B64,
                    peerPublicSpkiB64 = knock.guestPubSpki,
                    roomHash = rh
                )
                val key = CryptoManager.deriveAesKey(sec, rh)
                val myName = store.getDisplayName().ifBlank { "مستخدم" }
                val gName = knock.guestName.ifBlank { "الطرف الآخر" }
                listOf(
                    rh,
                    sec,
                    CryptoManager.encryptString(myName, key),
                    CryptoManager.encryptString(gName, key)
                )
            }

            when (val res = SupabaseApi.pairApprove(
                pairId = knock.pairId,
                hostDeviceId = store.getOrCreateDeviceId(),
                roomHash = roomHash,
                hostNameEnc = hostNameEnc,
                guestNameEnc = guestNameEnc
            )) {
                is ApiResult.Success -> {
                    val saved = SavedRoom(
                        roomHash = roomHash,
                        displayCode = "ربط تلقائي 🔒",
                        normalizedSecret = secret,
                        partnerName = knock.guestName,
                        partnerOnline = true,
                        createdAt = System.currentTimeMillis()
                    )
                    store.upsertRoom(saved)
                    store.rotatePendingEcdhPair()
                    isApproving = false
                    isInPairMode = false
                    activeHostPin = null
                    currentIncomingPair = null
                    didAutoOpenChat = true
                    pairPollJob?.cancel()
                    WesalApp.syncBackgroundServiceState(this@MainActivity)
                    Toast.makeText(this@MainActivity, "تم الربط مع ${knock.guestName} بنجاح 🔒", Toast.LENGTH_SHORT).show()
                    openChat(saved.roomHash)
                }
                is ApiResult.Error -> {
                    isApproving = false
                    b.btnApproveKnock.isEnabled = true
                    b.btnRejectKnock.isEnabled = true
                    b.btnApproveKnock.text = "قبول وبدء الشات الآن ✓"
                    Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun cancelActivePairAndShowRooms() {
        isInPairMode = false
        activeHostPin = null
        currentIncomingPair = null
        pairPollJob?.cancel()
        lifecycleScope.launch(Dispatchers.IO) {
            try { SupabaseApi.pairCancel(store.getOrCreateDeviceId()) } catch (_: Throwable) {}
        }
        updateActiveView()
    }

    // --- Optional Short 4-Digit PIN Sheet (+ legacy code fallback) ---

    private fun showShortPinSheet() {
        val dlg = BottomSheetDialog(this)
        val sb = SheetShortPinBinding.inflate(layoutInflater)
        dlg.setContentView(sb.root)

        val generatedPin = CryptoManager.generateShortPin()
        sb.tvNewPin.text = generatedPin

        sb.togglePinTab.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val entering = checkedId == sb.btnTabEnterPin.id
            sb.enterPinBox.visibility = if (entering) View.VISIBLE else View.GONE
            sb.showPinBox.visibility = if (entering) View.GONE else View.VISIBLE
            sb.tvPinError.visibility = View.GONE
        }

        sb.btnConnectPin.setOnClickListener {
            val pin = CryptoManager.normalizeDigits(sb.etShortPin.text?.toString()?.trim().orEmpty())
            if (!pin.matches(Regex("^[0-9]{4,6}$"))) {
                sb.tvPinError.text = "اكتب 4 أرقام صحيحة"
                sb.tvPinError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            sb.btnConnectPin.isEnabled = false
            sb.tvPinError.visibility = View.GONE
            lifecycleScope.launch {
                val ecdh = withContext(Dispatchers.Default) { store.getOrCreatePendingEcdhPair() }
                val res = SupabaseApi.pairJoinPin(
                    pinCode = pin,
                    guestDeviceId = store.getOrCreateDeviceId(),
                    guestName = store.getDisplayName().ifBlank { "مستخدم" },
                    guestPubSpki = ecdh.publicSpkiB64
                )
                when (res) {
                    is ApiResult.Success -> {
                        dlg.dismiss()
                        isInPairMode = true
                        activeHostPin = null
                        autoKnockEnabled = true
                        updateActiveView()
                    }
                    is ApiResult.Error -> {
                        sb.btnConnectPin.isEnabled = true
                        sb.tvPinError.text = res.message
                        sb.tvPinError.visibility = View.VISIBLE
                    }
                }
            }
        }

        sb.btnStartHostPin.setOnClickListener {
            dlg.dismiss()
            isInPairMode = true
            activeHostPin = generatedPin
            autoKnockEnabled = false
            currentIncomingPair = null
            updateActiveView()
        }

        sb.btnLegacyCode.setOnClickListener {
            dlg.dismiss()
            showLegacyJoinCodeSheet()
        }

        dlg.show()
    }

    private fun showLegacyJoinCodeSheet() {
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
            sb.etJoinCode.setText(CryptoManager.extractCodeFromText(clipText))
            val pinLine = clipText.lines().firstOrNull { it.contains("PIN", ignoreCase = true) && it.contains(":") }
            if (pinLine != null) sb.etJoinPin.setText(pinLine.substringAfter(':').trim())
        }

        sb.btnConfirmJoin.setOnClickListener {
            val extracted = CryptoManager.extractCodeFromText(sb.etJoinCode.text?.toString().orEmpty())
            val pin = CryptoManager.normalizeDigits(sb.etJoinPin.text?.toString()?.trim().orEmpty())
            if (extracted.length < 4) {
                sb.tvError.text = "اكتب كود المحادثة"
                sb.tvError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            sb.btnConfirmJoin.isEnabled = false
            sb.progress.visibility = View.VISIBLE
            val secret = CryptoManager.normalizeSecret(extracted, pin)
            lifecycleScope.launch {
                val (roomHash, nameEnc, aesKey) = withContext(Dispatchers.Default) {
                    val hash = CryptoManager.deriveRoomHash(secret)
                    val key = CryptoManager.deriveAesKey(secret, hash)
                    Triple(hash, CryptoManager.encryptString(store.getDisplayName().ifBlank { "مستخدم" }, key), key)
                }
                when (val res = SupabaseApi.joinRoom(roomHash, store.getOrCreateDeviceId(), nameEnc)) {
                    is ApiResult.Success -> {
                        val pName = res.data.partner?.displayNameEnc?.let { CryptoManager.decryptString(it, aesKey) }.orEmpty()
                        store.upsertRoom(
                            SavedRoom(
                                roomHash = roomHash,
                                displayCode = extracted,
                                pin = pin,
                                normalizedSecret = secret,
                                partnerName = pName,
                                partnerOnline = res.data.partner?.isOnline ?: false
                            )
                        )
                        isInPairMode = false
                        dialog.dismiss()
                        WesalApp.syncBackgroundServiceState(this@MainActivity)
                        openChat(roomHash)
                    }
                    is ApiResult.Error -> {
                        sb.btnConfirmJoin.isEnabled = true
                        sb.progress.visibility = View.GONE
                        sb.tvError.text = res.message
                        sb.tvError.visibility = View.VISIBLE
                    }
                }
            }
        }
        dialog.show()
    }

    // --- Saved Rooms Polling & Options ---

    private fun startHomePolling() {
        homePollJob?.cancel()
        homePollJob = lifecycleScope.launch {
            while (isActive && !isInPairMode) {
                try {
                    // Discovers brand-new phone DMs/friends even when the list
                    // is still empty, and refreshes previews/unread counts.
                    NotificationHelper.pollUnreadAndNotify(this@MainActivity, store)
                    refreshRoomsUi()
                } catch (_: Throwable) {
                }
                delay(AppConfig.HOME_SYNC_MS)
            }
        }
    }

    private fun showRoomOptionsDialog(room: SavedRoom) {
        if (room.isAutoPaired()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(room.effectiveTitle())
                .setItems(arrayOf("🔒 معلومات التشفير", "🚪 مغادرة وحذف المحادثة")) { _, which ->
                    if (which == 0) showAutoPairedInfoDialog(room)
                    else confirmLeaveRoom(room)
                }
                .show()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle(room.effectiveTitle())
                .setItems(arrayOf("عرض / نسخ كود المحادثة", "مشاركة الدعوة", "مغادرة وحذف المحادثة")) { _, which ->
                    when (which) {
                        0 -> showLegacyShareDialog(room)
                        1 -> shareInvite(room)
                        2 -> confirmLeaveRoom(room)
                    }
                }
                .show()
        }
    }

    private fun showAutoPairedInfoDialog(room: SavedRoom) {
        MaterialAlertDialogBuilder(this)
            .setTitle("🔒 محادثة مربوطة تلقائياً")
            .setMessage(
                "هذه المحادثة مربوطة ومقفولة على جهازك وجهاز «${room.effectiveTitle()}» فقط.\n\n" +
                    "• تبادل المفاتيح: ECDH P-256 تلقائي\n" +
                    "• تشفير الرسائل والصور والصوت: AES-256-GCM\n" +
                    "• بصمة الغرفة: ${room.roomHash.take(12).uppercase()}"
            )
            .setPositiveButton("تمام", null)
            .show()
    }

    private fun showLegacyShareDialog(room: SavedRoom) {
        val db = DialogShareCodeBinding.inflate(layoutInflater)
        db.tvCode.text = room.displayCode
        if (room.pin.isNotEmpty()) {
            db.tvPinHint.visibility = View.VISIBLE
            db.tvPinHint.text = "الرقم السري (PIN): ${room.pin}"
        }
        db.btnOpenChat.visibility = View.GONE
        val dlg = MaterialAlertDialogBuilder(this).setView(db.root).create()
        db.btnCopyCode.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Wesal", room.displayCode))
            Toast.makeText(this, "تم نسخ الكود ✓", Toast.LENGTH_SHORT).show()
        }
        db.btnShareInvite.setOnClickListener { shareInvite(room) }
        dlg.show()
    }

    private fun shareInvite(room: SavedRoom) {
        val invite = CryptoManager.buildInviteMessage(room.displayCode, room.pin)
        startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, invite)
                },
                "مشاركة دعوة وصال"
            )
        )
    }

    private fun confirmLeaveRoom(room: SavedRoom) {
        MaterialAlertDialogBuilder(this)
            .setTitle("مغادرة وحذف المحادثة؟")
            .setMessage("سيتم فك الربط وحذف المحادثة من جهازك (ولو الطرف الآخر غادر أيضاً تُحذف كل الرسائل من السيرفر نهائياً).")
            .setPositiveButton("مغادرة وحذف") { _, _ ->
                lifecycleScope.launch {
                    SupabaseApi.leaveRoom(room.roomHash, store.getOrCreateDeviceId())
                    store.deleteRoom(room.roomHash)
                    NotificationHelper.cancelRoomNotification(this@MainActivity, room.roomHash)
                    WesalApp.syncBackgroundServiceState(this@MainActivity)
                    updateActiveView()
                    Toast.makeText(this@MainActivity, "تمت المغادرة بنجاح", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Creates (or reuses) the server-side DM room + friendship for [target], then opens the chat. */
    private fun openPhoneDmAndChat(target: PhoneUser, alias: String) {
        val existing = store.getRooms().firstOrNull { it.partnerPhoneHash == target.phoneHash }
        if (existing != null) {
            openChat(existing.roomHash)
            return
        }
        val myPhoneHash = store.getMyPhoneHash()
        val authTokenHash = store.getAuthTokenHash()
        lifecycleScope.launch {
            val roomHash = CryptoManager.deriveDmRoomHash(myPhoneHash, target.phoneHash)
            val secret = CryptoManager.deriveEcdhRoomSecret(
                store.getOrCreateIdentityEcdhPair().privatePkcs8B64,
                target.identityPubSpki,
                roomHash
            )
            val key = CryptoManager.deriveAesKey(secret, roomHash)
            val myNameEnc = CryptoManager.encryptString(store.getDisplayName().ifBlank { "مستخدم" }, key)
            val targetNameEnc = CryptoManager.encryptString(target.displayName.ifBlank { "صديق" }, key)
            when (val res = SupabaseApi.openDmByPhone(myPhoneHash, authTokenHash, target.phoneHash, myNameEnc, targetNameEnc)) {
                is ApiResult.Success -> {
                    val partner = res.data
                    val finalRoomHash = partner.roomHash.ifBlank { roomHash }
                    val savedRoom = SavedRoom(
                        roomHash = finalRoomHash,
                        displayCode = "",
                        normalizedSecret = secret,
                        customLabel = alias.ifBlank { partner.displayName },
                        partnerName = partner.displayName,
                        partnerPhoneHash = partner.phoneHash,
                        partnerPhoneDisplay = partner.phoneDisplay,
                        partnerAbout = partner.about,
                        iBlocked = partner.iBlocked,
                        blockedMe = partner.blockedMe,
                        partnerOnline = partner.isOnline
                    )
                    store.upsertRoom(savedRoom)
                    withContext(Dispatchers.Main) { openChat(finalRoomHash) }
                }
                is ApiResult.Error -> withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, res.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showAddFriendSheet() {
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل برقم الهاتف أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val sb = SheetAddFriendBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        val myPhoneHash = store.getMyPhoneHash()
        val myPhoneE164 = store.getMyPhoneE164()
        val myCountryDial = store.getDefaultCountryDial()
        sb.btnFriendCountry.text = "${CryptoManager.countryFlag(myCountryDial)} +$myCountryDial"

        sb.btnFriendCountry.setOnClickListener {
            val countries = CryptoManager.COUNTRIES
            val currentDial = myCountryDial
            val items = countries.map { "${it.flag} ${it.nameAr} (+${it.dial})" }.toTypedArray()
            var selectedIndex = countries.indexOfFirst { it.dial == currentDial }.coerceAtLeast(0)
            MaterialAlertDialogBuilder(this)
                .setTitle("اختر دولة")
                .setSingleChoiceItems(items, selectedIndex) { _, which ->
                    selectedIndex = which
                }
                .setPositiveButton("موافق") { _, _ ->
                    val selected = countries[selectedIndex]
                    store.setDefaultCountryDial(selected.dial)
                    sb.btnFriendCountry.text = "${selected.flag} +${selected.dial}"
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }

        sb.etFriendPhone.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                lookupAndStartDm(sb, dialog)
                true
            } else false
        }

        sb.btnStartDm.setOnClickListener { lookupAndStartDm(sb, dialog) }

        dialog.show()
    }

    private fun lookupAndStartDm(sb: SheetAddFriendBinding, dialog: BottomSheetDialog) {
        val phoneRaw = sb.etFriendPhone.text?.toString()?.trim().orEmpty()
        val alias = sb.etFriendAlias.text?.toString()?.trim().orEmpty()
        val countryDial = store.getDefaultCountryDial()

        if (phoneRaw.isBlank()) {
            sb.etFriendPhone.error = "ادخل رقم الهاتف"
            return
        }

        val e164 = CryptoManager.normalizePhoneE164(phoneRaw, countryDial)
        if (e164 == null) {
            sb.etFriendPhone.error = "رقم هاتف غير صحيح"
            return
        }

        val myPhoneHash = store.getMyPhoneHash()
        val myPhoneE164 = store.getMyPhoneE164()
        val authTokenHash = store.getAuthTokenHash()
        val targetPhoneHash = CryptoManager.derivePhoneHash(e164)

        if (myPhoneHash == targetPhoneHash) {
            sb.tvFriendError.text = "لا يمكن إضافة رقمك الخاص"
            sb.tvFriendError.visibility = View.VISIBLE
            return
        }

        sb.pbFriend.visibility = View.VISIBLE
        sb.btnStartDm.isEnabled = false
        sb.tvFriendError.visibility = View.GONE

        lifecycleScope.launch {
            val res = SupabaseApi.lookupPhone(myPhoneHash, authTokenHash, targetPhoneHash)
            withContext(Dispatchers.Main) {
                sb.pbFriend.visibility = View.GONE
                sb.btnStartDm.isEnabled = true
            }

            when (res) {
                is ApiResult.Success -> {
                    val user = res.data
                    withContext(Dispatchers.Main) {
                        dialog.dismiss()
                        openPhoneDmAndChat(user, alias)
                    }
                }
                is ApiResult.Error -> {
                    withContext(Dispatchers.Main) {
                        if (res.code == "user_not_found") {
                            sb.notRegisteredBox.visibility = View.VISIBLE
                            sb.tvNotRegMsg.text = "الرقم ${CryptoManager.formatPhonePretty(e164)} لسه مش مسجّل في وصال"
                            sb.btnInviteFriend.setOnClickListener {
                                val invite = CryptoManager.buildAppInviteMessage(store.getDisplayName(), myPhoneE164)
                                startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, invite)
                                        },
                                        "دعوة صديق"
                                    )
                                )
                            }
                        } else {
                            sb.tvFriendError.text = res.message
                            sb.tvFriendError.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
    }

    private fun showContactsSheet() {
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل برقم الهاتف أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val sb = SheetContactsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        val myPhoneE164 = store.getMyPhoneE164()

        sb.btnRefreshContacts.setOnClickListener {
            sb.pbContacts.visibility = View.VISIBLE
            sb.contactsEmpty.visibility = View.GONE
            sb.contactsList.removeAllViews()
            syncContacts(sb, dialog, myPhoneE164)
        }

        sb.btnContactsInvite.setOnClickListener {
            val invite = CryptoManager.buildAppInviteMessage(store.getDisplayName(), myPhoneE164)
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, invite)
                    },
                    "دعوة صديق"
                )
            )
        }

        syncContacts(sb, dialog, myPhoneE164)
        dialog.show()
    }

    private fun syncContacts(sb: SheetContactsBinding, dialog: BottomSheetDialog, myPhoneE164: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestContactsPermission.launch(Manifest.permission.READ_CONTACTS)
            sb.pbContacts.visibility = View.GONE
            return
        }

        lifecycleScope.launch {
            val myPhoneHash = store.getMyPhoneHash()
            val authTokenHash = store.getAuthTokenHash()
            val myCountryDial = store.getDefaultCountryDial()

            val contacts = withContext(Dispatchers.IO) {
                ContactsHelper.loadHashedContacts(this@MainActivity, myCountryDial, myPhoneHash)
            }

            if (contacts.hashToName.isEmpty()) {
                withContext(Dispatchers.Main) {
                    sb.pbContacts.visibility = View.GONE
                    sb.contactsEmpty.visibility = View.VISIBLE
                }
                return@launch
            }

            val contactHashes = contacts.hashToName.keys.toList()
            val res = SupabaseApi.syncContacts(myPhoneHash, authTokenHash, contactHashes)

            withContext(Dispatchers.Main) {
                sb.pbContacts.visibility = View.GONE
            }

            when (res) {
                is ApiResult.Success -> {
                    val matches = res.data
                    if (matches.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            sb.contactsEmpty.visibility = View.VISIBLE
                            sb.tvContactsEmptyMsg.text = "مفيش حد من جهات اتصالك سجّل على وصال لسه.\nابعتلهم التطبيق وهتظهروا عند بعض تلقائياً!"
                        }
                        return@launch
                    }

                    val contactMatches = matches.map { user ->
                        ContactMatch(user = user, localContactName = contacts.hashToName[user.phoneHash].orEmpty())
                    }
                    store.saveContactNames(
                        contactMatches.associate { it.user.phoneHash to it.localContactName }
                    )

                    withContext(Dispatchers.Main) {
                        sb.contactsList.removeAllViews()
                        for (match in contactMatches) {
                            val view = layoutInflater.inflate(R.layout.item_contact_match, sb.contactsList, false)
                            view.findViewById<TextView>(R.id.tvContactName).text = match.localContactName.ifBlank { match.user.displayName }
                            view.findViewById<TextView>(R.id.tvContactPhone).text = CryptoManager.formatPhonePretty(match.user.phoneDisplay)
                            view.findViewById<TextView>(R.id.tvContactStatus).text = if (match.user.isOnline) "متصل الآن" else "غير متصل"
                            view.setOnClickListener {
                                dialog.dismiss()
                                openPhoneDmAndChat(match.user, match.localContactName)
                            }
                            sb.contactsList.addView(view)
                        }
                    }
                }
                is ApiResult.Error -> {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "خطأ: ${res.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private val requestContactsPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showContactsSheet()
        } else {
            Toast.makeText(this, "لم يتم منح صلاحية قراءة جهات الاتصال", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)

        val isPhoneReg = store.isPhoneRegistered()
        val myPhoneE164 = store.getMyPhoneE164()
        val myPhoneDisplay = CryptoManager.formatPhonePretty(myPhoneE164)
        sb.phoneBadgeBox.visibility = if (isPhoneReg) View.VISIBLE else View.GONE
        sb.tvSettingsPhone.text = myPhoneDisplay
        sb.btnCopyMyPhone.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Phone", myPhoneE164))
            Toast.makeText(this, "تم نسخ رقم الهاتف ✓", Toast.LENGTH_SHORT).show()
        }
        sb.btnLogoutPhone.visibility = if (isPhoneReg) View.VISIBLE else View.GONE
        sb.btnLogoutPhone.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("تغيير رقم الهاتف؟")
                .setMessage("سيتم مسح حسابك الحالي ومحادثاتك المرسلة برقم الهاتف. يمكنك تسجيل رقم جديد بعد ذلك.")
                .setPositiveButton("تغيير الرقم") { _, _ ->
                    store.logoutPhoneAccount()
                    dialog.dismiss()
                    recreate()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        sb.btnSettingsNearby.setOnClickListener {
            dialog.dismiss()
            isInPairMode = true
            activeHostPin = null
            autoKnockEnabled = true
            currentIncomingPair = null
            updateActiveView()
        }

        sb.etDisplayName.setText(store.getDisplayName())
        sb.swLiveBg.isChecked = store.isLiveBgEnabled()
        sb.swDarkMode.isChecked = store.isDarkMode()
        val devShort = store.getOrCreateDeviceId().takeLast(8)
        sb.tvDeviceInfo.text =
            "وصال الإصدار ${BuildConfig.VERSION_NAME}\nربط تلقائي ECDH P-256 + تشفير AES-256-GCM\nمعرّف الجهاز: ...$devShort"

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
            } else {
                updateActiveView()
            }
        }
        dialog.show()
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun vibrateGentle() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(140)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun openChat(roomHash: String) {
        startActivity(
            Intent(this, ChatActivity::class.java).putExtra(ChatActivity.EXTRA_ROOM_HASH, roomHash)
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_STAY_HOME = "extra_stay_home"
        private const val STATE_DID_AUTO_OPEN = "state_did_auto_open"
        private const val STATE_IN_PAIR_MODE = "state_in_pair_mode"
        private const val STATE_HOST_PIN = "state_host_pin"
    }
}
