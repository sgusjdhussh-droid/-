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
        if (!didAutoOpenChat && !stayHome && store.isAutoOpenEnabled() && store.getDisplayName().isNotBlank() && rooms.size == 1) {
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
    }

    private fun setupOnboarding() {
        b.btnOnboardStart.setOnClickListener { submitOnboardingName() }
        b.etOnboardName.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitOnboardingName()
                true
            } else false
        }
    }

    private fun submitOnboardingName() {
        val name = b.etOnboardName.text?.toString()?.trim().orEmpty()
        if (name.length < 2) {
            b.etOnboardName.error = "اكتب اسم من حرفين على الأقل"
            return
        }
        store.setDisplayName(name)
        requestNotifPermissionIfNeeded()
        isInPairMode = store.getRooms().isEmpty()
        autoKnockEnabled = true
        activeHostPin = null
        updateActiveView()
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

        b.btnStartAutoPair.setOnClickListener {
            isInPairMode = true
            activeHostPin = null
            autoKnockEnabled = true
            currentIncomingPair = null
            updateActiveView()
        }
        b.btnRoomsShortPin.setOnClickListener { showShortPinSheet() }
        b.tvBgStatus.setOnClickListener { showSettingsSheet() }
    }

    private fun updateActiveView() {
        stopAllLoops()
        val name = store.getDisplayName()
        val rooms = store.getRooms()

        if (name.isBlank()) {
            b.onboardingView.visibility = View.VISIBLE
            b.autoPairView.visibility = View.GONE
            b.roomsView.visibility = View.GONE
            return
        }

        if (rooms.isEmpty() || isInPairMode) {
            isInPairMode = true
            b.onboardingView.visibility = View.GONE
            b.autoPairView.visibility = View.VISIBLE
            b.roomsView.visibility = View.GONE
            b.btnBackToRooms.visibility = if (rooms.isNotEmpty()) View.VISIBLE else View.GONE
            showWaitingRadarUi(activeHostPin)
            startRadarAnimation()
            restartPairPolling()
            return
        }

        b.onboardingView.visibility = View.GONE
        b.autoPairView.visibility = View.GONE
        b.roomsView.visibility = View.VISIBLE
        adapter.submitList(rooms)
        updateHeaderMeta()
        startHomePolling()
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
                if (store.getRooms().isNotEmpty()) {
                    try {
                        NotificationHelper.pollUnreadAndNotify(this@MainActivity, store)
                        adapter.submitList(store.getRooms())
                    } catch (_: Throwable) {
                    }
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
                    if (store.getRooms().isEmpty()) {
                        isInPairMode = true
                        autoKnockEnabled = true
                    }
                    updateActiveView()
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
        sb.swAutoOpen.isChecked = store.isAutoOpenEnabled()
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
            store.setAutoOpenEnabled(sb.swAutoOpen.isChecked)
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
