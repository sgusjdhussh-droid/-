package com.wesal.chat

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import java.util.Locale
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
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
import com.wesal.chat.databinding.SheetCreateGroupBinding
import com.wesal.chat.databinding.SheetJoinRoomBinding
import com.wesal.chat.databinding.SheetSettingsBinding
import com.wesal.chat.databinding.SheetShortPinBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var store: LocalStore
    private lateinit var adapter: RoomsAdapter
    private var allRooms: List<SavedRoom> = emptyList()
    private var roomQuery: String = ""
    private var statusOwners: List<OwnerStatuses> = emptyList()

    private val statusCameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(CameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            showStatusPhotoOptions(android.net.Uri.fromFile(java.io.File(path)))
        }
    }

    private val statusPhotoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) showStatusPhotoOptions(uri)
    }

    /** Standalone photo editor: pick an image -> draw/text -> gallery. */
    private val photoEditorPickLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            startActivity(
                Intent(this, PhotoEditorActivity::class.java)
                    .putExtra(PhotoEditorActivity.EXTRA_URI, uri.toString())
                    .putExtra(PhotoEditorActivity.EXTRA_STANDALONE, true)
            )
        }
    }

    private var settingsAvatarViews: Pair<android.widget.ImageView, android.widget.TextView>? = null

    private val profilePhotoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO) { saveProfilePhotoFromUri(uri) }
                if (saved) {
                    store.bumpProfilePhotoVersion()
                    welcomeAvatarImg?.let { img ->
                        runCatching {
                            img.setImageBitmap(android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath))
                            img.visibility = View.VISIBLE
                        }
                    }
                    refreshSettingsAvatar()
                    renderStatusRow()
                    uploadPublicAvatar()
                    Toast.makeText(this@MainActivity, "تم تعيين صورتك الشخصية ✓", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@MainActivity, "تعذر حفظ الصورة — جرّب صورة تانية", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** Pushes the (already downscaled) profile photo to the server so everyone can see it. */
    private fun uploadPublicAvatar() {
        val myHash = store.getMyPhoneHash()
        val authHash = store.getAuthTokenHash()
        if (myHash.isBlank() || authHash.isBlank()) return
        lifecycleScope.launch {
            val b64 = withContext(Dispatchers.IO) {
                runCatching {
                    android.util.Base64.encodeToString(store.profilePhotoFile().readBytes(), android.util.Base64.NO_WRAP)
                }.getOrNull().orEmpty()
            }
            if (b64.isBlank() || b64.length > 130_000) return@launch
            when (val res = SupabaseApi.setAvatar(myHash, authHash, b64)) {
                is ApiResult.Success -> store.putAvatarEntry(myHash, res.data, b64)
                is ApiResult.Error -> Unit // keep local photo; next change retries
            }
        }
    }

    /** Downscales the picked image to a 512px JPEG in filesDir (also the public avatar payload). */
    private fun saveProfilePhotoFromUri(uri: android.net.Uri): Boolean = try {
        val original = contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
            ?: return false
        val maxSide = 512
        val scale = minOf(1f, maxSide.toFloat() / maxOf(original.width, original.height).coerceAtLeast(1))
        val bmp = if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(
                original,
                (original.width * scale).toInt().coerceAtLeast(1),
                (original.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else original
        // center-crop to square for a clean circle
        val side = minOf(bmp.width, bmp.height)
        val square = android.graphics.Bitmap.createBitmap(
            bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side
        )
        store.profilePhotoFile().outputStream().use { out ->
            square.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
        }
        store.profilePhotoFile().length() > 0
    } catch (_: Throwable) {
        false
    }

    private fun refreshSettingsAvatar() {
        val views = settingsAvatarViews ?: return
        val (img, letter) = views
        if (store.hasProfilePhoto()) {
            val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath) }.getOrNull()
            if (bmp != null) {
                img.setImageBitmap(bmp)
                img.visibility = View.VISIBLE
                letter.visibility = View.GONE
                return
            }
        }
        img.visibility = View.GONE
        letter.visibility = View.VISIBLE
    }

    private fun launchProfilePhotoPicker() {
        runCatching {
            profilePhotoPicker.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        }.onFailure {
            Toast.makeText(this, "تعذر فتح منتقي الصور", Toast.LENGTH_SHORT).show()
        }
    }

    private val statusVideoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            Toast.makeText(this, "جاري تجهيز الفيديو... 🎬", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val picked = withContext(Dispatchers.IO) {
                    MediaHelper.readUriBytes(this@MainActivity, uri, MediaHelper.MAX_STATUS_VIDEO_BYTES)
                }
                val mime = picked?.second.orEmpty()
                if (picked == null || !mime.startsWith("video/")) {
                    Toast.makeText(this@MainActivity, "اختار فيديو قصير وخفيف (لحد ~2.5MB)", Toast.LENGTH_LONG).show()
                } else {
                    askStatusCaption(
                        StatusContent(
                            kind = "video",
                            mediaBase64 = android.util.Base64.encodeToString(picked.first, android.util.Base64.NO_WRAP),
                            mediaMime = mime
                        )
                    )
                }
            }
        }
    }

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

    // Encrypted backup (v1.61): export writes via the system file picker,
    // import reads the picked file back. Bytes wait in memory between the
    // password dialog and the picker result.
    private var pendingBackupBytes: ByteArray? = null
    private val backupExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val bytes = pendingBackupBytes
        pendingBackupBytes = null
        if (uri == null || bytes == null) return@registerForActivityResult
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    true
                } catch (_: Throwable) {
                    false
                }
            }
            Toast.makeText(
                this@MainActivity,
                if (ok) "اتحفظت النسخة المشفرة 💾🔒 احتفظ بيها وبكلمة السر في مكان آمن"
                else "تعذر حفظ ملف النسخة الاحتياطية",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    private val backupImportLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                } catch (_: Throwable) {
                    null
                }
            }
            if (bytes == null) {
                Toast.makeText(this@MainActivity, "تعذرت قراءة ملف النسخة", Toast.LENGTH_LONG).show()
            } else {
                promptBackupPasswordImport(bytes)
            }
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        WesalApp.syncBackgroundServiceState(this)
        updateHeaderMeta()
    }

    // ---------------- 🔐 Grant-all permissions hub ----------------

    /** Runtime permissions Wesal actually needs, with why each is needed. */
    private data class PermSpec(val permission: String, val label: String, val minSdk: Int = 1)

    private val requiredPermissions = listOf(
        PermSpec(Manifest.permission.POST_NOTIFICATIONS, "🔔 الإشعارات — تنبيهات الرسائل والمكالمات", 33),
        PermSpec(Manifest.permission.READ_CONTACTS, "📇 جهات الاتصال — نلاقي صحابك اللي على وصال", 23),
        PermSpec(Manifest.permission.RECORD_AUDIO, "🎤 الميكروفون — الريفويس نوتس والمكالمات الصوتية", 23),
        PermSpec(Manifest.permission.CAMERA, "📷 الكاميرا — تصوير الصور داخل وصال", 23),
        PermSpec(Manifest.permission.ACCESS_FINE_LOCATION, "📍 الموقع — مشاركة موقعك في المحادثات", 23)
    )

    private fun permGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private val allPermsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        for ((perm, _) in results) store.markPermissionAsked(perm)
        val grantedCount = results.values.count { it }
        Toast.makeText(
            this,
            if (grantedCount == results.size) "تمام — كل الأذونات اتمنحت ✅"
            else "اتمنح $grantedCount من ${results.size} — الباقي ممكن تفعّله من إعدادات التطبيق",
            Toast.LENGTH_LONG
        ).show()
        WesalApp.syncBackgroundServiceState(this)
    }

    /** One place to see and grant every permission Wesal needs. */
    private fun showPermissionsDialog() {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(4))
        }
        root.addView(TextView(this).apply {
            text = "كل إذن وليه محتاجينه — دوس على أي سطر لمنحه لوحده، أو امنح الكل من الزرار اللي تحت."
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
        })
        val missing = mutableListOf<String>()
        for (spec in requiredPermissions) {
            if (Build.VERSION.SDK_INT < spec.minSdk) continue
            val granted = permGranted(spec.permission)
            if (!granted) missing.add(spec.permission)
            val needsSettings = !granted && store.wasPermissionAsked(spec.permission) &&
                !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(this, spec.permission)
            root.addView(TextView(this).apply {
                text = (if (granted) "✅ " else "⬜ ") + spec.label +
                    if (needsSettings) " — من إعدادات التطبيق" else ""
                textSize = 13.5f
                setPadding(dp(4), dp(10), dp(4), dp(10))
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (granted) R.color.text_secondary else R.color.text_primary
                    )
                )
                if (!granted) {
                    setOnClickListener {
                        if (needsSettings) openAppSettings()
                        else allPermsLauncher.launch(arrayOf(spec.permission))
                    }
                }
            })
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("🔐 أذونات التطبيق")
            .setView(root)
            .setNegativeButton("إغلاق", null)
        if (missing.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "كل الأذونات المطلوبة ممنوحة 🎉"
                textSize = 13.5f
                setPadding(dp(4), dp(10), dp(4), dp(6))
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
            })
        } else {
            builder.setPositiveButton("🛡️ منح جميع الأذونات (${missing.size})") { _, _ ->
                allPermsLauncher.launch(missing.toTypedArray())
            }
            builder.setNeutralButton("إعدادات التطبيق") { _, _ -> openAppSettings() }
        }
        val dlg = builder.show()
        dlg.window?.decorView?.let { Motion.pressAll(it) }
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:$packageName")
                )
            )
        } catch (_: Throwable) {
        }
    }

    // ---------------- 🎨 Photo editor inside the status flow ----------------

    private var pendingStatusPhotoUri: android.net.Uri? = null

    private val statusEditorLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val path = res.data?.getStringExtra(PhotoEditorActivity.EXTRA_RESULT_PATH)
        if (res.resultCode == RESULT_OK && !path.isNullOrBlank()) {
            proceedStatusPhoto(android.net.Uri.fromFile(java.io.File(path)))
        } else {
            Toast.makeText(this, "اتلغى التعديل — الصورة زي ما هي", Toast.LENGTH_SHORT).show()
            pendingStatusPhotoUri?.let { showStatusPhotoOptions(it) }
        }
    }

    /** Before a photo becomes a status: preview + edit-or-continue. */
    private fun showStatusPhotoOptions(uri: android.net.Uri) {
        pendingStatusPhotoUri = uri
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(6))
        }
        val preview = android.widget.ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260))
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bg_surface_elevated))
            setImageURI(uri)
        }
        root.addView(preview)
        var dialogRef: androidx.appcompat.app.AlertDialog? = null
        val btnEdit = MaterialButton(this).apply {
            text = "🎨 تعديل الصورة — رسم ونص وفلاتر"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                dialogRef?.dismiss()
                // Cache file, not the picker URI (read grants get lost
                // between activities and the editor then cannot open it).
                lifecycleScope.launch {
                    val file = withContext(Dispatchers.IO) {
                        MediaHelper.copyUriToCacheFile(this@MainActivity, uri, "wesal_status_src")
                    }
                    if (file == null) {
                        Toast.makeText(this@MainActivity, "تعذر تجهيز الصورة للتعديل", Toast.LENGTH_SHORT).show()
                    } else {
                        statusEditorLauncher.launch(
                            Intent(this@MainActivity, PhotoEditorActivity::class.java)
                                .putExtra(PhotoEditorActivity.EXTRA_URI, android.net.Uri.fromFile(file).toString())
                        )
                    }
                }
            }
        }
        root.addView(btnEdit)
        val btnContinue = MaterialButton(this).apply {
            text = "➡️ متابعة من غير تعديل"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                dialogRef?.dismiss()
                proceedStatusPhoto(uri)
            }
        }
        root.addView(btnContinue)
        dialogRef = MaterialAlertDialogBuilder(this)
            .setTitle("📸 صورتك قبل ما تبقى حالة")
            .setView(root)
            .setNegativeButton("إلغاء", null)
            .show()
        dialogRef?.window?.decorView?.let { Motion.pressAll(it) }
    }

    private fun proceedStatusPhoto(uri: android.net.Uri) {
        lifecycleScope.launch {
            val img = withContext(Dispatchers.IO) { MediaHelper.compressImageUri(this@MainActivity, uri) }
            if (img == null) {
                Toast.makeText(this@MainActivity, "تعذر تجهيز الصورة", Toast.LENGTH_SHORT).show()
            } else {
                askStatusCaption(StatusContent(kind = "photo", mediaBase64 = img.base64, mediaMime = img.mime))
            }
        }
    }


    private var contactsSyncInProgress: Boolean = false
    private var pendingContactsAction: String = "sheet"
    private var pendingFriendSheet: SheetAddFriendBinding? = null
    private var pendingFriendDialog: BottomSheetDialog? = null

    private val pickContactLauncher = registerForActivityResult(
        ActivityResultContracts.PickContact()
    ) { uri ->
        if (uri != null) handlePickedContact(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        store = LocalStore(this)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        measureColdStart()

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
        if (intent.getBooleanExtra(EXTRA_OPEN_CREATE_GROUP, false)) {
            intent.removeExtra(EXTRA_OPEN_CREATE_GROUP)
            b.root.post { if (store.isPhoneRegistered()) showCreateGroupSheet() }
        }
    }

    /**
     * Real cold-start number: from the process starting to the first frame
     * being drawn, measured on this device only. Shown in the settings sheet
     * so the user can see (and verify) the real number — no invented claims.
     */
    private fun measureColdStart() {
        try {
            val vto = b.root.viewTreeObserver
            vto.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    try {
                        b.root.viewTreeObserver.removeOnPreDrawListener(this)
                    } catch (_: Throwable) {
                    }
                    val elapsed = android.os.SystemClock.elapsedRealtime() -
                        android.os.Process.getStartElapsedRealtime()
                    // Only a genuine cold start (not a warm resume of an old
                    // process) is worth recording.
                    if (elapsed in 1..8_000L) store.setLastStartMs(elapsed)
                    return true
                }
            })
        } catch (_: Throwable) {
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_CREATE_GROUP, false)) {
            intent.removeExtra(EXTRA_OPEN_CREATE_GROUP)
            if (::b.isInitialized && store.isPhoneRegistered()) showCreateGroupSheet()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_DID_AUTO_OPEN, didAutoOpenChat)
        outState.putBoolean(STATE_IN_PAIR_MODE, isInPairMode)
        outState.putString(STATE_HOST_PIN, activeHostPin)
    }

    /**
     * Instant delivery: a ping for any room means the home list may be
     * out of date, so it is refreshed right away instead of waiting for
     * the next poll.
     */
    private val instantPingListener: (String) -> Unit = { _ ->
        lifecycleScope.launch {
            try {
                NotificationHelper.pollUnreadAndNotify(this@MainActivity, store)
                refreshRoomsUi()
            } catch (_: Throwable) {
            }
        }
    }

    override fun onResume() {
        super.onResume()
        RealtimeSignal.addListener(instantPingListener)
        InstantDelivery.refresh(this)
        WesalApp.guardWithLock(this)
        lifecycleScope.launch { SupabaseApi.awayBackServer(store.getOrCreateDeviceId()) }
        handleUpdateIntent()
        val pu = pendingUpdate
        if (pu != null && AppUpdater.canInstall(this)) {
            pendingUpdate = null
            beginUpdate(pu)
        }
        checkForAppUpdate()
        applyGhostModeIfNeeded()
        flushDueScheduledGlobal()
        refreshStatuses()
        updateBellBadge()
        WesalApp.activeRoomHash = null
        updateActiveView()
        WesalApp.syncBackgroundServiceState(this)
        PaperInk.apply(this, store, b.root)
    }

    override fun onPause() {
        RealtimeSignal.removeListener(instantPingListener)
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
        b.btnBell.setOnClickListener {
            startActivity(Intent(this, NotificationsActivity::class.java))
        }
        Motion.pressable(b.btnBell)
        Motion.pressable(b.btnSettings)
        Motion.pressable(b.btnTheme)
        Motion.pressable(b.btnAi)
        // Subtle scale feedback on the home actions + bottom nav
        // (pressable never consumes the click).
        Motion.pressable(b.navChats)
        Motion.pressable(b.navFriends)
        Motion.pressable(b.navGroups)
        Motion.pressable(b.navDiscover)
        Motion.pressable(b.btnNavNewChat)
        b.btnAddFriend.setOnClickListener { showAddFriendSheet() }
        b.btnContacts.setOnClickListener {
            startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_CONTACTS))
        }
    }

    private fun setupOnboarding() {
        detectCountryDialIfNeeded()
        updateOnboardCountryButton()
        if (b.etOnboardPhone.text.isNullOrBlank()) {
            val saved = store.getLastPhoneInput()
            if (saved.isNotBlank()) b.etOnboardPhone.setText(saved)
        }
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
        b.btnOnboardPaste.setOnClickListener {
            val e164 = clipboardPhoneCandidate(store.getDefaultCountryDial())
            if (e164 == null) {
                Toast.makeText(this, "مفيش رقم هاتف في الحافظة — انسخ الرقم الأول", Toast.LENGTH_SHORT).show()
            } else {
                b.etOnboardPhone.setText(CryptoManager.formatPhonePretty(e164))
                b.etOnboardPhone.setSelection(b.etOnboardPhone.text?.length ?: 0)
                updateOnboardingPreview()
            }
        }
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateOnboardingPreview() }
        }
        b.etOnboardPhone.addTextChangedListener(watcher)
        b.etOnboardName.addTextChangedListener(watcher)
        updateOnboardingPreview()
    }

    private fun updateOnboardCountryButton() {
        val dial = store.getDefaultCountryDial()
        b.btnOnboardCountry.text = "${CryptoManager.countryFlag(dial)} +$dial"
    }

    private fun detectCountryDialIfNeeded() {
        if (store.isCountryCustomized() || store.isPhoneRegistered()) return
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val isos = listOf(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
            for (iso in isos) {
                val dial = CryptoManager.dialForCountryIso(iso)
                if (dial != null) {
                    store.setDefaultCountryDial(dial)
                    return
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun updateOnboardingPreview() {
        if (!::b.isInitialized) return
        val phoneRaw = b.etOnboardPhone.text?.toString()?.trim().orEmpty()
        val name = b.etOnboardName.text?.toString()?.trim().orEmpty()
        val dial = store.getDefaultCountryDial()
        when {
            phoneRaw.isBlank() -> {
                b.tvPhonePreview.text = "مثال: 01012345678 — وهنحوّله لرقم دولي تلقائياً ✓"
                b.tvPhonePreview.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                b.btnOnboardStart.isEnabled = false
            }
            else -> {
                val e164 = CryptoManager.normalizePhoneE164(phoneRaw, dial)
                if (e164 == null) {
                    b.tvPhonePreview.text = "⚠️ لسه الرقم مش كامل — كمّل كتابته (مثال: 01012345678)"
                    b.tvPhonePreview.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
                    b.btnOnboardStart.isEnabled = false
                } else {
                    b.tvPhonePreview.text = "✓ تمام! هيتسجل برقم: ${CryptoManager.formatPhonePretty(e164)}"
                    b.tvPhonePreview.setTextColor(ContextCompat.getColor(this, R.color.status_online))
                    b.btnOnboardStart.isEnabled = name.length >= 2
                    if (name.length < 2) {
                        b.tvPhonePreview.text = "✓ الرقم جاهز: ${CryptoManager.formatPhonePretty(e164)} — اكتب اسمك فوق 👇"
                    }
                }
            }
        }
    }

    private fun clipboardPhoneCandidate(dial: String): String? {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = cm.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val text = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty()
            CryptoManager.extractPhoneCandidate(text, dial)
        } catch (_: Throwable) {
            null
        }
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

        store.setLastPhoneInput(phoneRaw)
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
                phoneDisplay = e164,
                displayName = name,
                accountId = accountId,
                authTokenHash = authTokenHash,
                identityPubSpki = ecdhPair.publicSpkiB64,
                pinVerifierHash = pinVerifierHash,
                privBackupEnc = privBackupEnc
            )

            withContext(Dispatchers.Main) {
                b.pbOnboard.visibility = View.GONE
                updateOnboardingPreview()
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
                        offerContactsDiscovery()
                        showWelcomeSetup()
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

    private var welcomeAvatarImg: com.google.android.material.imageview.ShapeableImageView? = null
    private var welcomeRingAnimator: android.animation.ObjectAnimator? = null

    /** Right after registering: animated circular photo + people (top-apps style). */
    private fun showWelcomeSetup() {
        if (isFinishing) return
        val dialog = BottomSheetDialog(this)
        val wb = com.wesal.chat.databinding.SheetWelcomeSetupBinding.inflate(layoutInflater)
        dialog.setContentView(wb.root)
        Motion.pressAll(wb.root)
        welcomeAvatarImg = wb.imgWelcomeAvatar
        // gentle pulsing ring around the circular photo (respects reduced motion)
        if (UiKit.animationsEnabled(this)) {
            val pulse = android.animation.ObjectAnimator.ofPropertyValuesHolder(
                wb.welcomeRing,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.1f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.1f),
                android.animation.PropertyValuesHolder.ofFloat(View.ALPHA, 0.9f, 0.35f)
            ).apply {
                duration = 950L
                repeatCount = android.animation.ValueAnimator.INFINITE
                repeatMode = android.animation.ValueAnimator.REVERSE
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            }
            welcomeRingAnimator = pulse
            pulse.start()
        }
        val pickPhoto = View.OnClickListener {
            profilePhotoPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        wb.btnWelcomePhoto.setOnClickListener(pickPhoto)
        wb.imgWelcomeAvatar.setOnClickListener(pickPhoto)
        wb.tvWelcomeAvatarLetter.setOnClickListener(pickPhoto)
        wb.btnWelcomePeople.setOnClickListener {
            dialog.dismiss()
            startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_DISCOVER))
        }
        wb.btnWelcomeSkip.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            welcomeRingAnimator?.cancel()
            welcomeRingAnimator = null
            welcomeAvatarImg = null
        }
        dialog.show()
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
                store.setCountryCustomized(true)
                updateOnboardCountryButton()
                updateOnboardingPreview()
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
                            partnerPubSpki = dm.partnerPubSpki,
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
        adapter.avatarProvider = { room ->
            when {
                room.isGroup -> store.avatarBitmap("g:" + room.roomHash)
                room.partnerPhoneHash.isNotBlank() -> store.avatarBitmap(room.partnerPhoneHash)
                else -> null
            }
        }
        b.rvRooms.layoutManager = LinearLayoutManager(this)
        b.rvRooms.adapter = adapter

        b.btnAi.setOnClickListener {
            startActivity(Intent(this, AiChatActivity::class.java))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        // Bottom navigation order: chats (current) | friends | new chat | groups | discover.
        b.navChats.setOnClickListener {
            b.rvRooms.scrollToPosition(0)
        }
        b.navFriends.setOnClickListener {
            startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_FRIENDS))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        b.navGroups.setOnClickListener {
            startActivity(Intent(this, GroupsActivity::class.java))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        b.navDiscover.setOnClickListener {
            startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_DISCOVER))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        b.navNewChat.setOnClickListener { showAddFriendSheet() }
        b.btnNavNewChat.setOnClickListener { showAddFriendSheet() }
        b.etRoomSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                roomQuery = s?.toString().orEmpty()
                applyRoomFilter()
            }
        })
        b.btnArchivedEntry.setOnClickListener {
            showingArchivedRooms = !showingArchivedRooms
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
        }
        // «ملخص اللي فاتك امبارح» — the local daily summary.
        b.btnDigestEntry.setOnClickListener {
            startActivity(Intent(this, DigestActivity::class.java))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        // Home search opens the global (rooms + messages) search screen.
        b.etRoomSearch.keyListener = null
        b.etRoomSearch.isCursorVisible = false
        b.etRoomSearch.setOnClickListener {
            startActivity(Intent(this, GlobalSearchActivity::class.java))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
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
        b.btnEmptyContacts.setOnClickListener {
            startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_CONTACTS))
        }
        b.tvMyPhoneCard.setOnClickListener {
            val phone = store.getMyPhoneE164()
            if (phone.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("My phone", phone))
                Toast.makeText(this, "تم نسخ رقمك ✓ — ابعته لأي صديق", Toast.LENGTH_SHORT).show()
            }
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
        maybeAutoSyncContacts()
    }

    private var lastRoomsUiSnapshot: List<SavedRoom>? = null
    private var showingArchivedRooms = false

    private fun refreshRoomsUi() {
        val rooms = store.getRooms()
        val archivedCount = rooms.count { it.archived }
        if (archivedCount > 0 || showingArchivedRooms) {
            b.btnArchivedEntry.visibility = View.VISIBLE
            b.btnArchivedEntry.text = if (showingArchivedRooms) {
                "← الرجوع إلى كل المحادثات"
            } else {
                "📥 المحادثات المؤرشفة ($archivedCount)"
            }
        } else {
            b.btnArchivedEntry.visibility = View.GONE
        }
        // The daily summary appears once it is switched on (or once a
        // summary was already produced) — never as empty noise.
        val digestReady = store.isDailyDigestEnabled() || store.getLastDigestDayKey().isNotBlank()
        b.btnDigestEntry.visibility = if (digestReady) View.VISIBLE else View.GONE
        // The 8s home poll re-parsed and re-diffed the whole rooms list
        // even when nothing had changed — skip the UI work entirely then.
        if (rooms == lastRoomsUiSnapshot && ::adapter.isInitialized) {
            b.emptyChatsBox.visibility = if (rooms.isEmpty()) View.VISIBLE else View.GONE
            b.rvRooms.visibility = if (rooms.isEmpty()) View.GONE else View.VISIBLE
            return
        }
        lastRoomsUiSnapshot = rooms
        // keep the home-screen widget in sync with what the user sees here
        // (off the main thread: the widget binder call is not free)
        lifecycleScope.launch(Dispatchers.IO) {
            WesalWidgetProvider.refresh(this@MainActivity)
        }
        // pull any group photos I don't have yet (tiny, cached by room)
        val groupHashes = rooms.filter { it.isGroup }.map { it.roomHash }
            .filter { store.getAvatarEntry("g:" + it) == null }
        if (groupHashes.isNotEmpty() && store.isPhoneRegistered()) {
            lifecycleScope.launch {
                val res = SupabaseApi.getGroupAvatars(
                    store.getMyPhoneHash(), store.getAuthTokenHash(),
                    store.getOrCreateDeviceId(), groupHashes
                )
                if (res is ApiResult.Success) {
                    for (info in res.data) store.putAvatarEntry("g:" + info.roomHash, info.avatarVer, info.avatarB64)
                    if (res.data.isNotEmpty()) applyRoomFilter()
                }
            }
        }
        if (::adapter.isInitialized) {
            allRooms = rooms
            applyRoomFilter()
        }
        b.emptyChatsBox.visibility = if (rooms.isEmpty()) View.VISIBLE else View.GONE
        b.rvRooms.visibility = if (rooms.isEmpty()) View.GONE else View.VISIBLE
        if (store.isPhoneRegistered()) {
            b.tvMyPhoneCard.text = CryptoManager.formatPhonePretty(store.getMyPhoneE164())
        }
        renderFriendSuggestions(store.getFriendSuggestions())
    }

    private fun updateToolbarButtons() {
        // Reference design: top bar stays clean (logo + AI + theme + settings).
        // Add-friend/contacts actions are in the bottom navigation instead.
        b.btnAddFriend.visibility = View.GONE
        b.btnContacts.visibility = View.GONE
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
                UiKit.avatarGradient(b.tvKnockAvatar, hb.guestDeviceId.ifEmpty { hb.guestName })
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
                Motion.pressable(this)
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
        Motion.pressAll(sb.root)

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
        Motion.pressAll(sb.root)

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
                    refreshStatuses()
                    // Away replies are inserted by the server itself now.
                } catch (_: Throwable) {
                }
                // Data saver also slows the home poll down.
                delay(
                    if (store.isDataSaver()) AppConfig.HOME_SYNC_MS_DATA_SAVER
                    else AppConfig.HOME_SYNC_MS
                )
            }
        }
    }

    /** Last fold-out time: rapid successive archives skip the animation. */
    private var lastFoldMs: Long = 0L

    /** Only one archive Snackbar at a time — a new one replaces the old. */
    private var archiveSnackbar: com.google.android.material.snackbar.Snackbar? = null

    private fun toggleArchiveRoom(room: SavedRoom) {
        val nowArchived = !room.archived
        val applyChange = {
            store.updateRoom(room.roomHash) { it.copy(archived = nowArchived) }
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
            if (nowArchived) {
                // Archiving always offers an immediate way back; a new
                // archive Snackbar dismisses the previous one (no pile-up).
                archiveSnackbar?.dismiss()
                archiveSnackbar = com.google.android.material.snackbar.Snackbar.make(
                    b.rvRooms,
                    "اتأرشفت «${room.effectiveTitle()}» 📥",
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                ).setAction("تراجع") {
                    store.updateRoom(room.roomHash) { it.copy(archived = false) }
                    lastRoomsUiSnapshot = null
                    refreshRoomsUi()
                }
                archiveSnackbar?.show()
            } else {
                Toast.makeText(this, "رجعت لقائمة المحادثات 📤", Toast.LENGTH_SHORT).show()
            }
        }
        // Archiving folds the paper away first («الطي» fold-lite);
        // unarchiving stays instant. Bursts (<500 ms apart) skip the
        // fold so successive archives don't shake the list.
        if (nowArchived && ::adapter.isInitialized) {
            val nowMs = System.currentTimeMillis()
            val pos = adapter.currentList.indexOfFirst { it.roomHash == room.roomHash }
            val rowView = if (pos >= 0) {
                b.rvRooms.findViewHolderForAdapterPosition(pos)?.itemView
            } else {
                null
            }
            if (rowView != null && nowMs - lastFoldMs >= 500L) {
                lastFoldMs = nowMs
                adapter.playFoldOut(rowView) { applyChange() }
                return
            }
        }
        applyChange()
    }

    private fun showRoomOptionsDialog(room: SavedRoom) {
        if (!room.isGroup && room.partnerPhoneHash.isNotBlank()) {
            val custom = store.getCustomName(room.partnerPhoneHash)
            MaterialAlertDialogBuilder(this)
                .setTitle(room.effectiveTitle())
                .setItems(arrayOf("✏️ تسمية الصديق باسم من عندي", "🙈 إخفاء المحادثة والصديق", if (store.isChatLocked(room.roomHash)) "🔓 فك قفل المحادثة" else "🔒 قفل المحادثة برمز سري", "🔐 معلومات التشفير", if (room.archived) "📤 إلغاء أرشفة المحادثة" else "📥 أرشفة المحادثة", "🚪 مغادرة وحذف المحادثة")) { _, which ->
                    when (which) {
                        0 -> promptRenameFriend(room, custom)
                        1 -> {
                            store.setHiddenContact(room.partnerPhoneHash, true)
                            applyRoomFilter()
                            Toast.makeText(this, "اتخفت 🙈 — هتلاقيها في الأصدقاء ← المخفيين (برمزك السري)", Toast.LENGTH_LONG).show()
                        }
                        2 -> {
                            val nowLocked = !store.isChatLocked(room.roomHash)
                            store.setChatLocked(room.roomHash, nowLocked)
                            if (nowLocked) store.unlockedSessionChats.remove(room.roomHash)
                            Toast.makeText(this, if (nowLocked) "المحادثة بقت مقفلة 🔒" else "اتفتح القفل 🔓", Toast.LENGTH_SHORT).show()
                        }
                        3 -> showAutoPairedInfoDialog(room)
                        4 -> toggleArchiveRoom(room)
                        5 -> confirmLeaveRoom(room)
                    }
                }
                .show()
        } else if (room.isAutoPaired()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(room.effectiveTitle())
                .setItems(arrayOf("🔒 معلومات التشفير", if (room.archived) "📤 إلغاء أرشفة المحادثة" else "📥 أرشفة المحادثة", "🚪 مغادرة وحذف المحادثة")) { _, which ->
                    when (which) {
                        0 -> showAutoPairedInfoDialog(room)
                        1 -> toggleArchiveRoom(room)
                        else -> confirmLeaveRoom(room)
                    }
                }
                .show()
        } else {
            MaterialAlertDialogBuilder(this)
                .setTitle(room.effectiveTitle())
                .setItems(arrayOf("عرض / نسخ كود المحادثة", "مشاركة الدعوة", if (room.archived) "📤 إلغاء أرشفة المحادثة" else "📥 أرشفة المحادثة", "مغادرة وحذف المحادثة")) { _, which ->
                    when (which) {
                        0 -> showLegacyShareDialog(room)
                        1 -> shareInvite(room)
                        2 -> toggleArchiveRoom(room)
                        3 -> confirmLeaveRoom(room)
                    }
                }
                .show()
        }
    }

    private fun promptRenameFriend(room: SavedRoom, current: String) {
        val input = android.widget.EditText(this).apply {
            hint = "الاسم اللي يظهر عندك بس"
            setText(current.ifBlank { room.partnerName })
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
            addView(TextView(this@MainActivity).apply {
                text = "الاسم ده بيظهر عندك انت بس على جهازك، وصاحبك مش هيعرف."
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
                setPadding(0, dp(8), 0, 0)
            })
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("✏️ تسمية «${room.effectiveTitle()}»")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                store.setCustomName(room.partnerPhoneHash, input.text?.toString()?.trim().orEmpty())
                applyRoomFilter()
                Toast.makeText(this, "تمام ✓", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("رجوع للاسم الأصلي") { _, _ ->
                store.setCustomName(room.partnerPhoneHash, "")
                applyRoomFilter()
            }
            .setNegativeButton("إلغاء", null)
            .show()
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
        Motion.adorn(dlg)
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

    /** After registration: offer one-tap friend discovery from the phonebook. */
    private fun offerContactsDiscovery() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            maybeAutoSyncContacts(force = true, showToast = true)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("لاقي أصدقاءك فوراً ✨")
            .setMessage("هنطابق أرقام جهات اتصالك (بعد تشفيرها SHA-256 على جهازك) ونظهرلك مين من صحابك على وصال — من غير ما تبحث عن حد يدوياً.")
            .setPositiveButton("إظهار أصدقائي") { _, _ ->
                pendingContactsAction = "discover"
                requestContactsPermission.launch(Manifest.permission.READ_CONTACTS)
            }
            .setNegativeButton("بعدين", null)
            .show()
    }

    /**
     * Silently matches the phonebook against Wesal (throttled to once per
     * 5 minutes unless [force]) and shows registered friends on the home screen.
     */
    private fun maybeAutoSyncContacts(force: Boolean = false, showToast: Boolean = false) {
        if (!store.isPhoneRegistered() || contactsSyncInProgress) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return
        val now = System.currentTimeMillis()
        if (!force && now - store.getLastContactsSyncMs() < 5 * 60_000L) return
        contactsSyncInProgress = true
        lifecycleScope.launch {
            try {
                val myPhoneHash = store.getMyPhoneHash()
                val authTokenHash = store.getAuthTokenHash()
                val contacts = ContactsHelper.loadHashedContacts(
                    this@MainActivity, store.getDefaultCountryDial(), myPhoneHash
                )
                if (contacts.hashToName.isEmpty()) return@launch
                val res = SupabaseApi.syncContacts(myPhoneHash, authTokenHash, contacts.hashToName.keys.toList())
                if (res is ApiResult.Success) {
                    val contactMatches = res.data.map { user ->
                        ContactMatch(user = user, localContactName = contacts.hashToName[user.phoneHash].orEmpty())
                    }
                    store.saveContactNames(contactMatches.associate { it.user.phoneHash to it.localContactName })
                    store.saveFriendSuggestions(contactMatches)
                    store.setLastContactsSyncMs(System.currentTimeMillis())
                    withContext(Dispatchers.Main) {
                        renderFriendSuggestions(contactMatches)
                        if (showToast) {
                            val fresh = contactMatches.count { m ->
                                store.getRooms().none { it.partnerPhoneHash == m.user.phoneHash }
                            }
                            Toast.makeText(
                                this@MainActivity,
                                if (fresh > 0) "لقينا $fresh من أصدقائك على وصال ✨" else "لسه مفيش أصدقاء جدد من جهات اتصالك",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            } catch (_: Throwable) {
            } finally {
                contactsSyncInProgress = false
            }
        }
    }

    private var lastSuggestionsSnapshot: List<ContactMatch>? = null

    private fun renderFriendSuggestions(matches: List<ContactMatch>) {
        if (!::b.isInitialized) return
        val existing = store.getRooms().map { it.partnerPhoneHash }.toSet()
        val fresh = matches.filter {
            it.user.phoneHash !in existing && !it.user.blockedMe && it.user.identityPubSpki.isNotBlank()
        }
        if (fresh.isEmpty()) {
            b.friendsSuggestionsBox.visibility = View.GONE
            lastSuggestionsSnapshot = emptyList()
            return
        }
        b.friendsSuggestionsBox.visibility = View.VISIBLE
        // The home poll runs every 8s — re-inflating the same rows each time
        // is wasted work on the main thread.
        if (fresh == lastSuggestionsSnapshot) return
        lastSuggestionsSnapshot = fresh
        b.suggestionsList.removeAllViews()
        for (match in fresh) {
            val view = layoutInflater.inflate(R.layout.item_contact_match, b.suggestionsList, false)
            view.findViewById<TextView>(R.id.tvContactName).text =
                match.localContactName.ifBlank { match.user.displayName }
            bindContactAvatar(view, match.localContactName.ifBlank { match.user.displayName }, match.user.phoneHash)
            view.findViewById<TextView>(R.id.tvContactPhone).text =
                CryptoManager.formatPhonePretty(match.user.phoneDisplay)
            view.findViewById<TextView>(R.id.tvContactStatus).text =
                if (match.user.isOnline) "متصل الآن" else "على وصال ✓"
            view.setOnClickListener { openPhoneDmAndChat(match.user, match.localContactName) }
            b.suggestionsList.addView(view)
        }
    }

    private fun bindContactAvatar(view: View, name: String, seed: String) {
        val tv = view.findViewById<TextView>(R.id.tvContactAvatar) ?: return
        tv.text = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
        UiKit.avatarGradient(tv, seed)
    }

    private fun groupCandidates(): List<PhoneUser> {
        val map = LinkedHashMap<String, PhoneUser>()
        for (m in store.getFriendSuggestions()) {
            if (m.user.identityPubSpki.isNotBlank()) {
                val u = if (m.localContactName.isNotBlank()) m.user.copy(displayName = m.localContactName) else m.user
                map[u.phoneHash] = u
            }
        }
        for (room in store.getRooms()) {
            if (room.isPhoneDm() && room.partnerPubSpki.isNotBlank() && room.partnerPhoneHash !in map) {
                map[room.partnerPhoneHash] = PhoneUser(
                    phoneHash = room.partnerPhoneHash,
                    phoneDisplay = room.partnerPhoneDisplay,
                    displayName = room.effectiveTitle(),
                    about = room.partnerAbout,
                    identityPubSpki = room.partnerPubSpki,
                    isOnline = room.partnerOnline,
                    roomHash = room.roomHash,
                    iBlocked = room.iBlocked,
                    blockedMe = room.blockedMe
                )
            }
        }
        return map.values.filter { !it.blockedMe }
    }

    // ---------- Statuses (stories) ----------

    private var lastStatusRefreshMs = 0L

    private fun refreshStatuses(force: Boolean = false) {
        val nowMs = System.currentTimeMillis()
        if (!force && nowMs - lastStatusRefreshMs < if (store.isDataSaver()) 300_000L else 30_000L) return
        lastStatusRefreshMs = nowMs
        if (!store.isPhoneRegistered()) {
            renderStatusRow()
            return
        }
        lifecycleScope.launch {
            val res = SupabaseApi.listStatuses(store.getMyPhoneHash(), store.getAuthTokenHash())
            if (res is ApiResult.Success) {
                // Cache any changed status-owner avatars (versioned, tiny)
                val staleOwners = res.data.filter { post ->
                    post.ownerAvatarVer > 0L &&
                        post.ownerAvatarVer > (store.getAvatarEntry(post.ownerHash)?.first ?: 0L)
                }.map { it.ownerHash }.distinct()
                if (staleOwners.isNotEmpty()) {
                    val av = SupabaseApi.getAvatars(store.getMyPhoneHash(), store.getAuthTokenHash(), staleOwners)
                    if (av is ApiResult.Success) {
                        for (info in av.data) store.putAvatarEntry(info.phoneHash, info.avatarVer, info.avatarB64)
                    }
                }
                val grouped = LinkedHashMap<String, MutableList<StatusBundle>>()
                val names = HashMap<String, String>()
                val nowMs = System.currentTimeMillis()
                for (post in res.data) {
                    if (post.expiresAtMs in 1..nowMs) continue
                    val content = decryptStatus(post) ?: continue
                    grouped.getOrPut(post.ownerHash) { ArrayList() }.add(StatusBundle(post, content))
                    names[post.ownerHash] = post.ownerName
                }
                val myHash = store.getMyPhoneHash()
                val owners = grouped.entries.map { (hash, items) ->
                    OwnerStatuses(
                        ownerHash = hash,
                        ownerName = names[hash].orEmpty().ifBlank { "صديق" },
                        mine = hash == myHash,
                        items = items.sortedBy { it.post.createdAtMs }
                    )
                }.sortedWith(compareByDescending<OwnerStatuses> { it.mine }.thenByDescending { it.items.maxOfOrNull { b -> b.post.createdAtMs } ?: 0L })
                statusOwners = owners
                StatusRepository.owners = owners
            }
            renderStatusRow()
        }
    }

    private fun decryptStatus(post: StatusPost): StatusContent? = try {
        val identity = store.getOrCreateIdentityEcdhPair()
        val myHash = store.getMyPhoneHash()
        val dmRoom = CryptoManager.deriveDmRoomHash(myHash, post.ownerHash)
        val ownerPub = post.ownerPubSpki.ifBlank { identity.publicSpkiB64 }
        val pairSecret = CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, ownerPub, dmRoom)
        val secret = CryptoManager.decryptString(post.wrappedKeyEnc, CryptoManager.deriveAesKey(pairSecret, dmRoom))
        if (secret == null) {
            null
        } else {
            val plain = CryptoManager.decryptString(post.payloadEnc, CryptoManager.deriveAesKey(secret, post.keySalt))
            if (plain == null) null else StatusContent.fromJson(org.json.JSONObject(plain))
        }
    } catch (_: Throwable) {
        null
    }

    private fun renderStatusRow() {
        if (!::b.isInitialized) return
        b.statusList.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        // My status circle (always first)
        val myItems = statusOwners.firstOrNull { it.mine }
        val myCircle = buildStatusCircle(
            label = "حالتك",
            seed = store.getMyPhoneHash().ifBlank { "me" },
            letter = store.getDisplayName().trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و",
            hasStatus = myItems != null,
            isMine = true
        ) {
            if (myItems != null) openStatusViewer(myItems.ownerHash) else showPostStatusSheet()
        }
        myCircle.setOnLongClickListener {
            showStatusArchive()
            true
        }
        b.statusList.addView(myCircle)

        // Unseen stories first (bright ring), watched ones after (grey ring)
        val others = statusOwners.filter { !it.mine }
            .sortedBy { if (store.isStatusOwnerSeen(it.ownerHash)) 1 else 0 }
        for (owner in others) {
            val circle = buildStatusCircle(
                label = owner.ownerName,
                seed = owner.ownerHash,
                letter = owner.ownerName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و",
                hasStatus = true,
                isMine = false,
                seen = store.isStatusOwnerSeen(owner.ownerHash)
            ) { openStatusViewer(owner.ownerHash) }
            b.statusList.addView(circle)
        }
    }

    private fun buildStatusCircle(
        label: String,
        seed: String,
        letter: String,
        hasStatus: Boolean,
        isMine: Boolean,
        seen: Boolean = false,
        onClick: () -> Unit
    ): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(dp(72), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
            Motion.pressable(this)
            setOnClickListener { onClick() }
        }
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(62), dp(62))
        }
        if (hasStatus) {
            frame.addView(View(this).apply {
                layoutParams = FrameLayout.LayoutParams(dp(62), dp(62))
                // WhatsApp-style: bright ring = unseen, grey ring = already watched
                setBackgroundResource(if (seen) R.drawable.bg_status_ring_seen else R.drawable.bg_status_ring)
            })
        }
        val avatar = TextView(this).apply {
            text = letter
            textSize = 22f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundResource(R.drawable.bg_avatar_circle)
            layoutParams = FrameLayout.LayoutParams(dp(54), dp(54), android.view.Gravity.CENTER)
        }
        UiKit.avatarGradient(avatar, seed)
        frame.addView(avatar)
        val circlePhoto = when {
            isMine && store.hasProfilePhoto() ->
                runCatching { android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath) }.getOrNull()
            else -> store.avatarBitmap(seed)
        }
        if (circlePhoto != null) {
            val bmp = circlePhoto
            run {
                val photo = com.google.android.material.imageview.ShapeableImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    shapeAppearanceModel = shapeAppearanceModel.toBuilder()
                        .setAllCorners(
                            com.google.android.material.shape.CornerFamily.ROUNDED,
                            dp(27).toFloat()
                        )
                        .build()
                    layoutParams = FrameLayout.LayoutParams(dp(54), dp(54), android.view.Gravity.CENTER)
                }
                frame.addView(photo)
            }
        }
        if (isMine) {
            frame.addView(TextView(this).apply {
                text = "+"
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = android.view.Gravity.CENTER
                setTextColor(android.graphics.Color.WHITE)
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(ContextCompat.getColor(this@MainActivity, R.color.accent_pink))
                    setStroke(dp(2), android.graphics.Color.WHITE)
                }
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), android.view.Gravity.BOTTOM or android.view.Gravity.END)
                setOnClickListener { showPostStatusSheet() }
            })
        }
        container.addView(frame)
        container.addView(TextView(this).apply {
            text = label
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = android.view.Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(dp(68), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
        })
        return container
    }

    private fun openStatusViewer(ownerHash: String) {
        startActivity(
            Intent(this, StatusViewerActivity::class.java)
                .putExtra(StatusViewerActivity.EXTRA_OWNER_HASH, ownerHash)
        )
        overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
    }

    private fun showPostStatusSheet() {
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل برقم الهاتف أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("إضافة حالة ✨")
            .setItems(arrayOf("✍️ حالة نصية", "🖼️ صورة من المعرض", "📸 صورة بالكاميرا", "🎬 فيديو قصير", "🎵 أغنية برابط", "🎞️ GIF مضحك")) { _, which ->
                when (which) {
                    0 -> showTextStatusDialog()
                    5 -> GifPicker.show(this) { bytes ->
                        askStatusCaption(
                            StatusContent(
                                kind = "photo",
                                mediaBase64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                                mediaMime = "image/gif"
                            )
                        )
                    }
                    2 -> statusCameraLauncher.launch(Intent(this, CameraActivity::class.java))
                    1 -> try {
                        statusPhotoPicker.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.ImageOnly
                            )
                        )
                    } catch (_: Throwable) {
                        Toast.makeText(this, "تعذر فتح المعرض", Toast.LENGTH_SHORT).show()
                    }
                    3 -> try {
                        statusVideoPicker.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                ActivityResultContracts.PickVisualMedia.VideoOnly
                            )
                        )
                    } catch (_: Throwable) {
                        Toast.makeText(this, "تعذر فتح المعرض", Toast.LENGTH_SHORT).show()
                    }
                    else -> showMusicStatusDialog()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showTextStatusDialog() {
        val input = EditText(this).apply {
            hint = "اكتب حالتك... ✍️"
            minLines = 2
            maxLines = 5
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("حالة نصية ✍️")
            .setView(container)
            .setPositiveButton("التالي") { _, _ ->
                val text = input.text?.toString()?.trim().orEmpty()
                if (text.isBlank()) {
                    Toast.makeText(this, "اكتب حاجة الأول", Toast.LENGTH_SHORT).show()
                } else {
                    askStatusAudience(StatusContent(kind = "text", text = text))
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showMusicStatusDialog() {
        // No pasted links anymore: pick a real song from the in-app
        // search; its official preview is what plays inside statuses.
        var chosenUrl = ""
        val captionInput = EditText(this).apply {
            hint = "اكتب حاجة مع الأغنية (اختياري) 🎧"
            setSingleLine(false)
            maxLines = 2
        }
        val pickedLabel = TextView(this).apply {
            text = "لسه مخترتش أغنية"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            setPadding(0, dp(8), 0, 0)
        }
        val appSearchBtn = com.google.android.material.button.MaterialButton(this).apply {
            text = "🎧 اختار أغنية من البحث"
            setOnClickListener {
                MusicPicker.show(this@MainActivity) { track ->
                    chosenUrl = track.previewUrl
                    captionInput.setText("🎵 ${track.name} — ${track.artist}")
                    pickedLabel.text = "✅ ${track.name} — ${track.artist}"
                }
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(appSearchBtn)
            addView(pickedLabel)
            addView(captionInput)
        }
        Motion.pressAll(container)
        MaterialAlertDialogBuilder(this)
            .setTitle("حالة موسيقية 🎵")
            .setView(container)
            .setPositiveButton("التالي") { _, _ ->
                if (chosenUrl.isBlank()) {
                    Toast.makeText(this, "اختار أغنية من البحث الأول 🎧", Toast.LENGTH_SHORT).show()
                } else {
                    askStatusAudience(
                        StatusContent(
                            kind = "music",
                            text = captionInput.text?.toString()?.trim().orEmpty(),
                            musicUrl = chosenUrl
                        )
                    )
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Optional caption written on top of a photo/video status. */
    private fun askStatusCaption(content: StatusContent) {
        val input = EditText(this).apply {
            hint = "اكتب كلام على الحالة (اختياري) ✍️"
            setSingleLine(false)
            maxLines = 3
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("✍️ كلام على الحالة؟")
            .setView(container)
            .setPositiveButton("متابعة") { _, _ ->
                val caption = input.text?.toString()?.trim().orEmpty()
                askStatusAudience(if (caption.isBlank()) content else content.copy(text = caption))
            }
            .setNegativeButton("من غير كلام") { _, _ -> askStatusAudience(content) }
            .show()
    }

    /** Who can see this status? Keys are only wrapped for the chosen audience. */
    private fun askStatusAudience(content: StatusContent) {
        val (mode, _) = store.getStatusAudience()
        val items = arrayOf(
            "🌍 كل أصدقائي" + if (mode == "all") " ✓" else "",
            "👥 ناس معينة بس..." + if (mode == "only") " ✓" else "",
            "🚫 الكل إلا ناس معينة..." + if (mode == "except") " ✓" else ""
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("👁 مين يشوف الحالة؟")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        store.setStatusAudience("all", emptySet())
                        askStatusDuration(content)
                    }
                    1 -> pickStatusAudiencePeople(content, "only")
                    2 -> pickStatusAudiencePeople(content, "except")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun pickStatusAudiencePeople(content: StatusContent, mode: String) {
        // candidate friends: my DM partners (hash -> display name)
        val people = LinkedHashMap<String, String>()
        for (room in store.getRooms()) {
            if (room.isPhoneDm() && room.partnerPubSpki.isNotBlank() && !room.blockedMe) {
                people[room.partnerPhoneHash] = store.getCustomName(room.partnerPhoneHash).ifBlank { room.effectiveTitle() }
            }
        }
        if (people.isEmpty()) {
            Toast.makeText(this, "مفيش أصدقاء لسه تختار منهم", Toast.LENGTH_SHORT).show()
            store.setStatusAudience("all", emptySet())
            askStatusDuration(content)
            return
        }
        val hashes = people.keys.toList()
        val names = people.values.toTypedArray()
        val (_, current) = store.getStatusAudience()
        val checked = BooleanArray(hashes.size) { current.contains(hashes[it]) }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (mode == "only") "👥 مين يشوف؟" else "🚫 مين مييشوفش؟")
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("تمام") { _, _ ->
                val selected = hashes.filterIndexed { i, _ -> checked[i] }.toSet()
                store.setStatusAudience(mode, selected)
                askStatusDuration(content)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun askStatusDuration(content: StatusContent) {
        val labels = arrayOf("12 ساعة ⏳", "24 ساعة ⏳", "48 ساعة ⏳")
        val hours = intArrayOf(12, 24, 48)
        MaterialAlertDialogBuilder(this)
            .setTitle("الحالة هتفضل قد إيه؟")
            .setItems(labels) { _, which -> uploadStatus(content, hours[which]) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun uploadStatus(content: StatusContent, hours: Int) {
        val myHash = store.getMyPhoneHash()
        Toast.makeText(this, "جاري نشر الحالة... ✨", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val identity = store.getOrCreateIdentityEcdhPair()
                val secret = CryptoManager.generateGroupSecret()
                val keySalt = "wesal:status:" + UUID.randomUUID().toString()
                val payloadEnc = withContext(Dispatchers.Default) {
                    CryptoManager.encryptString(content.toJson(), CryptoManager.deriveAesKey(secret, keySalt))
                }

                val friends = LinkedHashMap<String, String>()
                for (room in store.getRooms()) {
                    if (room.isPhoneDm() && room.partnerPubSpki.isNotBlank() && !room.blockedMe) {
                        friends[room.partnerPhoneHash] = room.partnerPubSpki
                    }
                }
                for (m in store.getFriendSuggestions()) {
                    if (m.user.identityPubSpki.isNotBlank()) {
                        friends[m.user.phoneHash] = m.user.identityPubSpki
                    }
                }
                // status privacy: keys are wrapped ONLY for the chosen audience
                val (audMode, audSet) = store.getStatusAudience()
                if (audMode == "only") {
                    friends.keys.retainAll(audSet)
                } else if (audMode == "except") {
                    friends.keys.removeAll(audSet)
                }

                val keys = ArrayList<StatusKeyInput>()
                suspend fun wrapFor(viewerHash: String, pubSpki: String): StatusKeyInput? =
                    withContext(Dispatchers.Default) {
                        try {
                            val dmRoom = CryptoManager.deriveDmRoomHash(myHash, viewerHash)
                            val pairSecret = CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, pubSpki, dmRoom)
                            StatusKeyInput(viewerHash, CryptoManager.encryptString(secret, CryptoManager.deriveAesKey(pairSecret, dmRoom)))
                        } catch (_: Throwable) {
                            null
                        }
                    }
                wrapFor(myHash, identity.publicSpkiB64)?.let { keys.add(it) }
                for ((hash, pub) in friends) {
                    if (hash == myHash) continue
                    wrapFor(hash, pub)?.let { keys.add(it) }
                }

                val res = SupabaseApi.postStatus(myHash, store.getAuthTokenHash(), payloadEnc, keySalt, hours, keys)
                withContext(Dispatchers.Main) {
                    if (res is ApiResult.Success) {
                        store.addStatusArchive(content.kind, content.text, System.currentTimeMillis())
                        Toast.makeText(this@MainActivity, "تم نشر حالتك ✓ هتختفي بعد $hours ساعة", Toast.LENGTH_SHORT).show()
                        refreshStatuses(force = true)
                    } else {
                        Toast.makeText(this@MainActivity, "تعذر نشر الحالة", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Throwable) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "تعذر نشر الحالة: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    /** My past statuses (kept locally after they expire from the server). */
    private fun showStatusArchive() {
        val entries = store.getStatusArchive()
        if (entries.isEmpty()) {
            Toast.makeText(this, "أرشيف حالاتك فاضي — أي حالة تنشرها هتتحفظ هنا بعد ما تخلص 🗂", Toast.LENGTH_LONG).show()
            return
        }
        val labels = entries.map { (kind, text, at) ->
            val icon = when (kind) {
                "photo" -> "📷"
                "video" -> "🎬"
                "music" -> "🎵"
                else -> "✍️"
            }
            val body = text.replace("\n", " ").take(50).ifBlank { "حالة" }
            val whenText = if (at > 0) TimeFormatter.formatRoomListTime(at) else ""
            "$icon $body  ·  $whenText"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("🗂 أرشيف حالاتي (${entries.size})")
            .setItems(labels) { _, which ->
                val (kind, text, _) = entries[which]
                MaterialAlertDialogBuilder(this)
                    .setTitle("حالة سابقة")
                    .setMessage(
                        when (kind) {
                            "photo" -> "📷 صورة" + if (text.isNotBlank()) "\n\n$text" else ""
                            "video" -> "🎬 فيديو" + if (text.isNotBlank()) "\n\n$text" else ""
                            "music" -> "🎵 أغنية\n$text"
                            else -> text.ifBlank { "✍️ حالة نصية" }
                        }
                    )
                    .setPositiveButton("تمام", null)
                    .show()
            }
            .setNeutralButton("🗑 مسح الأرشيف") { _, _ ->
                store.clearStatusArchive()
                Toast.makeText(this, "اتمسح الأرشيف", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun showCreateGroupSheet() {
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل برقم الهاتف أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val candidates = groupCandidates()
        if (candidates.size < 2) {
            MaterialAlertDialogBuilder(this)
                .setTitle("محتاج أصدقاء الأول 👥")
                .setMessage("لازم يكون عندك صديقين على الأقل على وصال (من جهات الاتصال أو محادثاتك) عشان تعمل مجموعة. افتح جهات الاتصال وحدّث القائمة الأول.")
                .setPositiveButton("فتح جهات الاتصال") { _, _ -> startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_CONTACTS)) }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val sb = SheetCreateGroupBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)
        Motion.pressAll(sb.root)
        val selected = LinkedHashSet<String>()
        val byHash = candidates.associateBy { it.phoneHash }
        for (user in candidates) {
            val view = layoutInflater.inflate(R.layout.item_group_member, sb.groupMembersList, false)
            val cb = view.findViewById<CheckBox>(R.id.cbMember)
            val name = user.displayName.ifBlank { CryptoManager.formatPhonePretty(user.phoneDisplay) }
            view.findViewById<TextView>(R.id.tvMemberName).text = name
            view.findViewById<TextView>(R.id.tvMemberPhone).text = CryptoManager.formatPhonePretty(user.phoneDisplay)
            val avatar = view.findViewById<TextView>(R.id.tvMemberAvatar)
            avatar.text = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
            UiKit.avatarGradient(avatar, user.phoneHash)
            view.setOnClickListener {
                cb.isChecked = !cb.isChecked
                if (cb.isChecked) selected.add(user.phoneHash) else selected.remove(user.phoneHash)
            }
            cb.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(user.phoneHash) else selected.remove(user.phoneHash)
            }
            sb.groupMembersList.addView(view)
        }
        sb.btnCreateGroup.setOnClickListener {
            val groupName = sb.etGroupName.text?.toString()?.trim().orEmpty()
            if (groupName.length < 2) {
                sb.etGroupName.error = "اكتب اسم المجموعة"
                return@setOnClickListener
            }
            if (selected.size < 2) {
                sb.tvGroupError.text = "اختار صديقين على الأقل من القائمة 👥"
                sb.tvGroupError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            sb.tvGroupError.visibility = View.GONE
            sb.pbGroup.visibility = View.VISIBLE
            sb.btnCreateGroup.isEnabled = false
            lifecycleScope.launch {
                try {
                    val myHash = store.getMyPhoneHash()
                    val identity = store.getOrCreateIdentityEcdhPair()
                    val groupHash = CryptoManager.sha256Hex("wesal:v3:group:" + UUID.randomUUID().toString())
                    val groupSecret = CryptoManager.generateGroupSecret()
                    val groupKey = CryptoManager.deriveAesKey(groupSecret, groupHash)
                    val groupNameEnc = CryptoManager.encryptString(groupName, groupKey)
                    val myNameEnc = CryptoManager.encryptString(store.getDisplayName().ifBlank { "مستخدم" }, groupKey)
                    val selfSecret = CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, identity.publicSpkiB64, groupHash)
                    val selfWrapped = CryptoManager.encryptString(groupSecret, CryptoManager.deriveAesKey(selfSecret, groupHash))
                    val inputs = selected.mapNotNull { hash ->
                        val user = byHash[hash] ?: return@mapNotNull null
                        val dmRoom = CryptoManager.deriveDmRoomHash(myHash, hash)
                        val pairSecret = CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, user.identityPubSpki, dmRoom)
                        GroupMemberInput(
                            phoneHash = hash,
                            nameEnc = CryptoManager.encryptString(user.displayName.ifBlank { "صديق" }, groupKey),
                            wrappedKeyEnc = CryptoManager.encryptString(groupSecret, CryptoManager.deriveAesKey(pairSecret, dmRoom))
                        )
                    }
                    val res = SupabaseApi.createGroup(
                        myHash, store.getAuthTokenHash(), groupHash, groupNameEnc, myNameEnc, selfWrapped, inputs
                    )
                    withContext(Dispatchers.Main) {
                        sb.pbGroup.visibility = View.GONE
                        sb.btnCreateGroup.isEnabled = true
                        when (res) {
                            is ApiResult.Success -> {
                                val room = SavedRoom(
                                    roomHash = groupHash,
                                    displayCode = "",
                                    normalizedSecret = groupSecret,
                                    customLabel = groupName,
                                    partnerName = groupName,
                                    isGroup = true,
                                    groupName = groupName,
                                    groupCreatorHash = myHash,
                                    groupMemberCount = res.data
                                )
                                store.upsertRoom(room)
                                dialog.dismiss()
                                openChat(groupHash)
                            }
                            is ApiResult.Error -> {
                                sb.tvGroupError.text = res.message
                                sb.tvGroupError.visibility = View.VISIBLE
                            }
                        }
                    }
                } catch (e: Throwable) {
                    withContext(Dispatchers.Main) {
                        sb.pbGroup.visibility = View.GONE
                        sb.btnCreateGroup.isEnabled = true
                        sb.tvGroupError.text = "تعذر إنشاء المجموعة: ${e.message}"
                        sb.tvGroupError.visibility = View.VISIBLE
                    }
                }
            }
        }
        dialog.show()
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
                        partnerPubSpki = partner.identityPubSpki,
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
        Motion.pressAll(sb.root)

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
                    store.setCountryCustomized(true)
                    sb.btnFriendCountry.text = "${selected.flag} +${selected.dial}"
                    updateFriendPreview(sb)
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
        sb.etFriendPhone.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateFriendPreview(sb) }
        })
        sb.btnFriendPaste.setOnClickListener {
            val e164 = clipboardPhoneCandidate(store.getDefaultCountryDial())
            if (e164 == null) {
                Toast.makeText(this, "مفيش رقم هاتف في الحافظة", Toast.LENGTH_SHORT).show()
            } else {
                sb.etFriendPhone.setText(CryptoManager.formatPhonePretty(e164))
                sb.etFriendPhone.setSelection(sb.etFriendPhone.text?.length ?: 0)
                updateFriendPreview(sb)
            }
        }
        sb.btnFriendPickContact.setOnClickListener {
            pendingFriendSheet = sb
            pendingFriendDialog = dialog
            pickContactLauncher.launch(null)
        }

        sb.btnStartDm.setOnClickListener { lookupAndStartDm(sb, dialog) }
        updateFriendPreview(sb)

        dialog.show()
    }

    private fun updateFriendPreview(sb: SheetAddFriendBinding) {
        val raw = sb.etFriendPhone.text?.toString()?.trim().orEmpty()
        val dial = store.getDefaultCountryDial()
        when {
            raw.isBlank() -> {
                sb.tvFriendPreview.text = "اكتب الرقم أو اختاره من جهات الاتصال — من غير ما تكتب كود الدولة"
                sb.tvFriendPreview.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
                sb.btnStartDm.isEnabled = false
            }
            else -> {
                val e164 = CryptoManager.normalizePhoneE164(raw, dial)
                if (e164 == null) {
                    sb.tvFriendPreview.text = "⚠️ لسه الرقم مش كامل — كمّل كتابته"
                    sb.tvFriendPreview.setTextColor(ContextCompat.getColor(this, R.color.status_warn))
                    sb.btnStartDm.isEnabled = false
                } else {
                    sb.tvFriendPreview.text = "✓ الرقم جاهز: ${CryptoManager.formatPhonePretty(e164)}"
                    sb.tvFriendPreview.setTextColor(ContextCompat.getColor(this, R.color.status_online))
                    sb.btnStartDm.isEnabled = true
                }
            }
        }
    }

    private fun handlePickedContact(uri: Uri) {
        val sb = pendingFriendSheet ?: return
        val dialog = pendingFriendDialog ?: return
        try {
            var contactId = ""
            var displayName = ""
            contentResolver.query(
                uri,
                arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME),
                null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    contactId = c.getString(0).orEmpty()
                    displayName = c.getString(1).orEmpty()
                }
            }
            if (contactId.isBlank()) {
                Toast.makeText(this, "تعذر قراءة جهة الاتصال", Toast.LENGTH_SHORT).show()
                return
            }
            val numbers = ArrayList<String>()
            contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID + " = ?",
                arrayOf(contactId),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0)?.trim().orEmpty()
                    if (n.isNotBlank() && n !in numbers) numbers.add(n)
                }
            }
            when {
                numbers.isEmpty() ->
                    Toast.makeText(this, "جهة الاتصال دي مفيهاش رقم هاتف", Toast.LENGTH_SHORT).show()
                numbers.size == 1 -> applyPickedContact(sb, dialog, displayName, numbers[0])
                else -> MaterialAlertDialogBuilder(this)
                    .setTitle("اختار رقم ${displayName.ifBlank { "جهة الاتصال" }}")
                    .setItems(numbers.toTypedArray()) { _, which ->
                        applyPickedContact(sb, dialog, displayName, numbers[which])
                    }
                    .show()
            }
        } catch (_: SecurityException) {
            Toast.makeText(this, "محتاج صلاحية جهات الاتصال أو اكتب الرقم يدوياً", Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر قراءة جهة الاتصال", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyPickedContact(sb: SheetAddFriendBinding, dialog: BottomSheetDialog, name: String, number: String) {
        sb.etFriendPhone.setText(number)
        if (name.isNotBlank()) sb.etFriendAlias.setText(name)
        updateFriendPreview(sb)
        if (CryptoManager.normalizePhoneE164(number, store.getDefaultCountryDial()) != null) {
            lookupAndStartDm(sb, dialog)
        }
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
                            sb.btnInviteSms.setOnClickListener {
                                val invite = CryptoManager.buildAppInviteMessage(store.getDisplayName(), myPhoneE164)
                                try {
                                    startActivity(
                                        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$e164"))
                                            .putExtra("sms_body", invite)
                                    )
                                } catch (_: Throwable) {
                                    Toast.makeText(this@MainActivity, "مفيش تطبيق رسائل SMS على الجهاز", Toast.LENGTH_SHORT).show()
                                }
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
        Motion.pressAll(sb.root)

        val myPhoneE164 = store.getMyPhoneE164()

        sb.btnRefreshContacts.setOnClickListener {
            sb.pbContacts.visibility = View.VISIBLE
            sb.emptyContacts.root.visibility = View.GONE
            sb.contactsList.removeAllViews()
            syncContacts(sb, dialog, myPhoneE164)
        }

        UiKit.bindEmptyState(
            sb.emptyContacts,
            R.drawable.ic_contacts,
            "مفيش حد من جهات اتصالك على وصال",
            "ابعتلهم التطبيق ورقمك — أول ما يسجلوا هيظهروا عند بعض تلقائياً.",
            "دعوة صديق"
        ) {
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
            pendingContactsAction = "sheet"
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
                    sb.emptyContacts.root.visibility = View.VISIBLE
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
                            sb.emptyContacts.root.visibility = View.VISIBLE
                        }
                        return@launch
                    }

                    val contactMatches = matches.map { user ->
                        ContactMatch(user = user, localContactName = contacts.hashToName[user.phoneHash].orEmpty())
                    }
                    store.saveContactNames(
                        contactMatches.associate { it.user.phoneHash to it.localContactName }
                    )
                    store.saveFriendSuggestions(contactMatches)
                    store.setLastContactsSyncMs(System.currentTimeMillis())

                    withContext(Dispatchers.Main) {
                        sb.contactsList.removeAllViews()
                        for (match in contactMatches) {
                            val view = layoutInflater.inflate(R.layout.item_contact_match, sb.contactsList, false)
                            view.findViewById<TextView>(R.id.tvContactName).text = match.localContactName.ifBlank { match.user.displayName }
                            bindContactAvatar(view, match.localContactName.ifBlank { match.user.displayName }, match.user.phoneHash)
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
            if (pendingContactsAction == "discover") {
                maybeAutoSyncContacts(force = true, showToast = true)
            } else {
                showContactsSheet()
            }
        } else {
            Toast.makeText(this, "لم يتم منح صلاحية قراءة جهات الاتصال", Toast.LENGTH_SHORT).show()
        }
    }

    /** App-lock management: enable (set PIN), change PIN, or disable (current PIN required). */
    /** Export: ask for a fresh backup password (typed twice), encrypt, then let the user pick where to save. */
    private fun promptBackupPasswordExport() {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val pass = EditText(this).apply {
            hint = "كلمة سر النسخة الاحتياطية (٦ حروف على الأقل)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val confirm = EditText(this).apply {
            hint = "اكتب كلمة السر تاني للتأكيد"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(pass)
            addView(confirm)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("💾 نسخة احتياطية مشفرة")
            .setMessage("هنعمل ملف فيه محادثاتك وإعداداتك مشفر بكلمة السر دي. من غيرها محدش — ولا حتى احنا — يقدر يفتحه. لو نسيتها النسخة مش هتتفتح.")
            .setView(box)
            .setPositiveButton("تصدير 💾") { _, _ ->
                val p1 = pass.text?.toString().orEmpty()
                val p2 = confirm.text?.toString().orEmpty()
                when {
                    p1.length < 6 -> Toast.makeText(this, "كلمة السر قصيرة — ٦ حروف على الأقل", Toast.LENGTH_LONG).show()
                    p1 != p2 -> Toast.makeText(this, "كلمتين السر مش زي بعض", Toast.LENGTH_LONG).show()
                    else -> {
                        Toast.makeText(this, "جاري تشفير النسخة… 🔒", Toast.LENGTH_SHORT).show()
                        lifecycleScope.launch {
                            val bytes = withContext(Dispatchers.IO) { BackupManager.buildBackup(store, p1) }
                            if (bytes == null) {
                                Toast.makeText(this@MainActivity, "تعذر عمل النسخة الاحتياطية", Toast.LENGTH_LONG).show()
                            } else {
                                pendingBackupBytes = bytes
                                val stamp = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                                    .format(java.util.Date())
                                backupExportLauncher.launch("wesal-backup-$stamp.json")
                            }
                        }
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Import: the file is already read; ask for its password and restore. */
    private fun promptBackupPasswordImport(bytes: ByteArray) {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val pass = EditText(this).apply {
            hint = "كلمة سر النسخة الاحتياطية"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(pass)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("📥 استعادة نسخة احتياطية")
            .setMessage("المحادثات اللي في النسخة هتندمج مع اللي عندك (النسخة تكسب عند التعارض)، والباقي زي ما هو.")
            .setView(box)
            .setPositiveButton("استعادة 📥") { _, _ ->
                val pw = pass.text?.toString().orEmpty()
                if (pw.isBlank()) return@setPositiveButton
                Toast.makeText(this, "جاري فك التشفير والاستعادة… 🔓", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { BackupManager.restoreBackup(store, bytes, pw) }
                    if (result == null) {
                        Toast.makeText(
                            this@MainActivity,
                            "الاستعادة فشلت — كلمة السر غلط أو الملف مش نسخة وصال سليمة",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        lastRoomsUiSnapshot = null
                        refreshRoomsUi()
                        updateHeaderMeta()
                        Toast.makeText(
                            this@MainActivity,
                            "تمت الاستعادة ✅ ${result.rooms} محادثة و${result.caches} كاش رسائل",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showAppLockDialog(onChanged: () -> Unit) {
        if (!store.isAppLockEnabled()) {
            promptNewAppLockPin("تفعيل قفل التطبيق 🔒", onChanged)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("قفل التطبيق 🔒")
            .setItems(arrayOf("تغيير رمز القفل", "إيقاف قفل التطبيق")) { _, which ->
                promptCurrentAppLockPin {
                    if (which == 0) {
                        promptNewAppLockPin("رمز قفل جديد", onChanged)
                    } else {
                        store.clearAppLock()
                        WesalApp.appLocked = false
                        onChanged()
                        Toast.makeText(this, "تم إيقاف قفل التطبيق", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun promptCurrentAppLockPin(onOk: () -> Unit) {
        val input = EditText(this).apply {
            hint = "رمز القفل الحالي"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("أكّد رمز القفل الحالي")
            .setView(container)
            .setPositiveButton("تأكيد") { _, _ ->
                if (store.verifyAppLockPin(input.text?.toString()?.trim().orEmpty())) onOk()
                else Toast.makeText(this, "رمز غير صحيح", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun promptNewAppLockPin(title: String, onChanged: () -> Unit) {
        val pinInput = EditText(this).apply {
            hint = "رمز جديد (4-8 أرقام)"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val confirmInput = EditText(this).apply {
            hint = "أعد كتابة الرمز"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(pinInput)
            addView(confirmInput)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                val pin = pinInput.text?.toString()?.trim().orEmpty()
                val confirm = confirmInput.text?.toString()?.trim().orEmpty()
                when {
                    pin.length !in 4..8 || !pin.all { it.isDigit() } ->
                        Toast.makeText(this, "الرمز لازم يكون 4-8 أرقام", Toast.LENGTH_SHORT).show()
                    pin != confirm ->
                        Toast.makeText(this, "الرمزين مش متطابقين", Toast.LENGTH_SHORT).show()
                    else -> {
                        store.setAppLockPin(pin)
                        WesalApp.appLocked = false
                        onChanged()
                        Toast.makeText(this, "تم تفعيل قفل التطبيق 🔒 هيتقفل بعد 45 ثانية بره التطبيق", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Bell badge = pending incoming friend requests. */
    private fun updateBellBadge() {
        if (!::b.isInitialized) return
        val myHash = store.getMyPhoneHash()
        val auth = store.getAuthTokenHash()
        if (myHash.isBlank() || auth.isBlank()) {
            b.tvBellBadge.visibility = View.GONE
            return
        }
        lifecycleScope.launch {
            val count = when (val r = SupabaseApi.listFriendRequests(myHash, auth)) {
                is ApiResult.Success -> r.data.size
                is ApiResult.Error -> 0
            }
            if (!::b.isInitialized) return@launch
            if (count > 0) {
                b.tvBellBadge.text = count.toString()
                b.tvBellBadge.visibility = View.VISIBLE
                Motion.pop(b.tvBellBadge)
            } else {
                b.tvBellBadge.visibility = View.GONE
            }
        }
    }

    /** File-sending settings: size cap, Wi-Fi-only uploads, storage info. */
    private fun showFileSettingsDialog() {
        val ctx = this
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 24, 56, 8)
        }
        val info = android.widget.TextView(ctx).apply {
            text = "📎 ملفاتك بتتشفّر على موبايلك قبل الرفع وبتتخزن على تخزين وصال (Supabase) — مش Google Drive. اللي بيستلم بينزّل الملف ويفك تشفيره ويفتحه عنده."
            textSize = 13.5f
        }
        root.addView(info)
        val label = android.widget.TextView(ctx).apply {
            text = "\nأقصى حجم لملف واحد:"
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.addView(label)
        val group = android.widget.RadioGroup(ctx)
        val options = listOf(10, 25, 50)
        var selectedMb = store.getFileMaxMb()
        for (mb in options) {
            val rb = android.widget.RadioButton(ctx).apply {
                text = "$mb MB"
                tag = mb
                isChecked = selectedMb == mb
                setOnClickListener { selectedMb = mb }
            }
            group.addView(rb)
        }
        root.addView(group)
        val wifi = com.google.android.material.materialswitch.MaterialSwitch(ctx).apply {
            text = "الرفع على Wi-Fi فقط 📶"
            isChecked = store.isFileWifiOnly()
        }
        root.addView(wifi)
        Motion.pressAll(root)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("📎 إعدادات الملفات")
            .setView(root)
            .setPositiveButton("حفظ") { _, _ ->
                store.setFileMaxMb(selectedMb)
                store.setFileWifiOnly(wifi.isChecked)
                Toast.makeText(ctx, "تم حفظ إعدادات الملفات ✓ (الحد: $selectedMb MB)", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)
        Motion.pressAll(sb.root)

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

        sb.btnChangeAvatar.backgroundTintList = null
        sb.btnChangeAvatar.setBackgroundResource(R.drawable.bg_btn_3d)
        sb.btnChangeAvatar.setTextColor(android.graphics.Color.WHITE)
        settingsAvatarViews = sb.imgSettingsAvatar to sb.tvSettingsAvatarLetter
        sb.tvSettingsAvatarLetter.text =
            store.getDisplayName().trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
        UiKit.avatarGradient(sb.tvSettingsAvatarLetter, store.getMyPhoneHash().ifBlank { "me" })
        refreshSettingsAvatar()
        sb.btnChangeAvatar.setOnClickListener { launchProfilePhotoPicker() }
        sb.imgSettingsAvatar.setOnClickListener {
            if (store.hasProfilePhoto()) {
                startActivity(
                    Intent(this, ProfilePhotoActivity::class.java)
                        .putExtra(ProfilePhotoActivity.EXTRA_PATH, store.profilePhotoFile().absolutePath)
                        .putExtra(ProfilePhotoActivity.EXTRA_NAME, store.getDisplayName().ifBlank { "صورتك الشخصية" })
                        .putExtra(ProfilePhotoActivity.EXTRA_SUB, "صورتك الشخصية — محمية من لقطات الشاشة 🔒")
                        .putExtra(ProfilePhotoActivity.EXTRA_MINE, true)
                )
            } else {
                launchProfilePhotoPicker()
            }
        }

        sb.etDisplayName.setText(store.getDisplayName())
        sb.swLiveBg.isChecked = store.isLiveBgEnabled()
        sb.swDarkMode.isChecked = store.isDarkMode()

        // Privacy controls apply immediately (not only on Save)
        sb.swHideLastSeen.isChecked = store.isHideLastSeen()
        sb.swHideTyping.isChecked = store.isHideTyping()
        sb.swHideTyping.setOnCheckedChangeListener { _, checked ->
            store.setHideTyping(checked)
            Toast.makeText(this, if (checked) "تم إخفاء «بيكتب الآن» 👻" else "تم إظهار «بيكتب الآن»", Toast.LENGTH_SHORT).show()
        }
        // Screen capture protection applies immediately (not only on Save).
        sb.swBlockScreenCapture.isChecked = store.isScreenCaptureBlocked()
        sb.swBlockScreenCapture.setOnCheckedChangeListener { _, checked ->
            store.setScreenCaptureBlocked(checked)
            Toast.makeText(
                this,
                if (checked) "المحادثات محمية من اللقطات 🛡️" else "إمكانية تصوير المحادثات رجعت",
                Toast.LENGTH_SHORT
            ).show()
        }
        sb.swHideLastSeen.setOnCheckedChangeListener { _, checked ->
            store.setHideLastSeen(checked)
            if (store.isPhoneRegistered()) {
                lifecycleScope.launch {
                    val res = SupabaseApi.setPrivacy(store.getMyPhoneHash(), store.getAuthTokenHash(), checked)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            this@MainActivity,
                            when {
                                res is ApiResult.Success && checked -> "تم إخفاء آخر ظهورك ومتصل الآن 👻"
                                res is ApiResult.Success -> "تم إظهار آخر ظهورك"
                                else -> "اتحفظ على الجهاز وهيتطبق مع أول اتصال"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } else {
                Toast.makeText(this, if (checked) "تم إخفاء آخر ظهورك 👻" else "تم إظهار آخر ظهورك", Toast.LENGTH_SHORT).show()
            }
        }
        sb.swPrivateAccount.isChecked = store.isAccountPrivate()
        sb.swPrivateAccount.setOnCheckedChangeListener { _, checked ->
            store.setAccountPrivate(checked)
            if (store.isPhoneRegistered()) {
                lifecycleScope.launch {
                    SupabaseApi.setAccountPrivacy(store.getMyPhoneHash(), store.getAuthTokenHash(), checked)
                }
            }
            Toast.makeText(
                this,
                if (checked) "🔒 حسابك بقى خاص — الجداد لازم طلب صداقة مقبول قبل المراسلة"
                else "🌍 حسابك بقى عام — أي حد يقدر يراسلك",
                Toast.LENGTH_LONG
            ).show()
        }
        sb.swGhostMode.isChecked = store.isGhostMode()
        sb.swGhostMode.setOnCheckedChangeListener { _, checked ->
            store.setGhostMode(checked)
            if (store.isPhoneRegistered()) {
                lifecycleScope.launch {
                    SupabaseApi.setHiddenMode(store.getMyPhoneHash(), store.getAuthTokenHash(), checked)
                }
            }
            Toast.makeText(
                this,
                if (checked) "👻 وضع الشبح اتفعّل — محدش هيشوفك غير أصدقائك الحاليين"
                else "🌍 بقيت ظاهر للكل تاني",
                Toast.LENGTH_LONG
            ).show()
        }
        // Accent picker: colourful dots, original violet first
        run {
            val density = resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()
            sb.accentRow.removeAllViews()
            for (acc in WesalTheme.ACCENTS) {
                val selected = store.getAccentKey() == acc.key
                val dot = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) }
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(acc.primaryInt)
                    }
                    if (selected) {
                        scaleX = 1.22f
                        scaleY = 1.22f
                        elevation = dp(3).toFloat()
                    }
                    setOnClickListener {
                        store.setAccentKey(acc.key)
                        Toast.makeText(this@MainActivity, "بقى لونك ${acc.label} ${acc.emoji}", Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        recreate()
                    }
                }
                sb.accentRow.addView(dot)
            }
        }
        sb.swSendSound.isChecked = store.isSendSoundEnabled()
        sb.swSendSound.setOnCheckedChangeListener { _, checked ->
            store.setSendSoundEnabled(checked)
            if (checked) SoundHelper.playSend(this)
        }
        sb.swThreadBadges.isChecked = store.isThreadBadgesEnabled()
        sb.swThreadBadges.setOnCheckedChangeListener { _, checked ->
            store.setThreadBadgesEnabled(checked)
        }
        sb.swMood.isChecked = store.isMoodEnabled()
        sb.swMood.setOnCheckedChangeListener { _, checked ->
            store.setMoodEnabled(checked)
            // Opting out erases every stored mood bucket, as promised.
            if (!checked) store.clearMoodData()
        }
        sb.swReducedMotion.isChecked = store.isReducedMotion()
        sb.swReducedMotion.setOnCheckedChangeListener { _, checked ->
            store.setReducedMotion(checked)
            Toast.makeText(
                this,
                if (checked) "اتفعّل تقليل الحركة 🐢" else "الحركة رجعت كاملة ✨",
                Toast.LENGTH_SHORT
            ).show()
        }
        sb.swPressHaptics.isChecked = store.isPressHapticsEnabled()
        sb.swPressHaptics.setOnCheckedChangeListener { _, checked ->
            store.setPressHapticsEnabled(checked)
        }
        sb.btnClearMood.setOnClickListener {
            store.clearMoodData()
            Toast.makeText(this, "اتمسح تاريخ المزاج من الجهاز 🗑️", Toast.LENGTH_SHORT).show()
        }
        // «ملخص اللي فاتك امبارح» — the local daily summary.
        sb.swDailyDigest.isChecked = store.isDailyDigestEnabled()
        sb.swDailyDigest.setOnCheckedChangeListener { _, checked ->
            store.setDailyDigestEnabled(checked)
            WesalApp.scheduleDailyDigest(this@MainActivity)
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
            Toast.makeText(
                this,
                if (checked) "📋 هيوصلك ملخص كل يوم في الوقت اللي تختاره"
                else "تم إيقاف الملخص اليومي",
                Toast.LENGTH_SHORT
            ).show()
        }
        fun refreshDigestHourButton() {
            val h = store.getDigestHour()
            val label = when {
                h == 0 || h == 12 -> "12:00 ظهرًا"
                h in 1..11 -> "$h:00 صباحًا"
                h in 13..23 -> "${h - 12}:00 مساءً"
                else -> "$h:00"
            }
            sb.btnDigestHour.text = "🕘 وقت الملخص: $label"
        }
        refreshDigestHourButton()
        sb.btnDigestHour.setOnClickListener {
            val labels = arrayOf("🌅 7:00 صباحًا", "🌤️ 9:00 صباحًا", "🌞 12:00 ظهرًا", "🌇 6:00 مساءً", "🌙 9:00 مساءً")
            val hours = intArrayOf(7, 9, 12, 18, 21)
            val picked = hours.indexOfFirst { it == store.getDigestHour() }
            MaterialAlertDialogBuilder(this)
                .setTitle("🕘 وقت الملخص")
                .setMessage("الملخص بيغطي اليوم اللي فات من نص الليل لحد نص الليل بتوقيت موبايلك.")
                .setSingleChoiceItems(labels, if (picked >= 0) picked else 1) { dlg, which ->
                    store.setDigestHour(hours[which])
                    refreshDigestHourButton()
                    WesalApp.scheduleDailyDigest(this@MainActivity)
                    dlg.dismiss()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        // The weekly summary — the same local engine over the last seven days.
        sb.swWeeklyDigest.isChecked = store.isWeeklyDigestEnabled()
        sb.swWeeklyDigest.setOnCheckedChangeListener { _, checked ->
            store.setWeeklyDigestEnabled(checked)
            WesalApp.scheduleWeeklyDigest(this@MainActivity)
            Toast.makeText(
                this,
                if (checked) "🗓️ هيوصلك ملخص آخر ٧ أيام كل أسبوع"
                else "تم إيقاف الملخص الأسبوعي",
                Toast.LENGTH_SHORT
            ).show()
        }
        fun refreshDigestWeekdayButton() {
            val labels = listOf(
                "الأحد" to 1, "الاثنين" to 2, "الثلاثاء" to 3, "الأربعاء" to 4,
                "الخميس" to 5, "الجمعة" to 6, "السبت" to 7
            )
            val current = store.getDigestWeekday()
            val name = labels.firstOrNull { it.second == current }?.first ?: "الاثنين"
            sb.btnDigestWeekday.text = "🗓️ يوم الملخص الأسبوعي: $name"
        }
        refreshDigestWeekdayButton()
        sb.btnDigestWeekday.setOnClickListener {
            val labels = arrayOf(
                "الأحد", "الاثنين", "الثلاثاء", "الأربعاء",
                "الخميس", "الجمعة", "السبت"
            )
            val days = intArrayOf(1, 2, 3, 4, 5, 6, 7)
            val picked = days.indexOfFirst { it == store.getDigestWeekday() }
            MaterialAlertDialogBuilder(this)
                .setTitle("🗓️ يوم الملخص الأسبوعي")
                .setMessage("الملخص الأسبوعي بيغطي آخر ٧ أيام كاملة (من نص الليل لحد نص الليل بتوقيت موبايلك).")
                .setSingleChoiceItems(labels, if (picked >= 0) picked else 1) { dlg, which ->
                    store.setDigestWeekday(days[which])
                    refreshDigestWeekdayButton()
                    WesalApp.scheduleWeeklyDigest(this@MainActivity)
                    dlg.dismiss()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        sb.btnClearDigest.setOnClickListener {
            store.clearDigestData()
            NotificationHelper.cancelDigest(this)
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
            Toast.makeText(this, "اتمسح الملخص المحفوظ من جهازك 🗑️", Toast.LENGTH_SHORT).show()
        }
        sb.swAwayMode.isChecked = store.isAwayMode()
        sb.swAwayMode.setOnCheckedChangeListener { _, checked ->
            store.setAwayMode(checked)
            if (!checked) store.clearAllAwayReplied()
            syncAwayToServer(checked)
            Toast.makeText(
                this,
                if (checked) "🌙 وضع الغياب شغال على السيرفر — اللي هيبعتلك وانت قافل هيوصله «قافل دلوقتي» مرة واحدة، حتى لو موبايلك مقفول" else "وضع الغياب اتقفل",
                Toast.LENGTH_LONG
            ).show()
        }
        sb.swDataSaver.isChecked = store.isDataSaver()
        sb.swDataSaver.setOnCheckedChangeListener { _, checked ->
            store.setDataSaver(checked)
            Toast.makeText(
                this,
                if (checked) "📉 توفير البيانات شغال — نت أقل وصور أخف" else "توفير البيانات اتقفل",
                Toast.LENGTH_SHORT
            ).show()
        }
        sb.btnFileSettings.setOnClickListener { showFileSettingsDialog() }
        fun refreshAppLockButton() {
            sb.btnAppLock.text = if (store.isAppLockEnabled()) "🔒 قفل التطبيق: مفعّل — اضغط للإدارة" else "🔓 قفل التطبيق: غير مفعّل — اضغط للتفعيل"
        }
        refreshAppLockButton()
        sb.btnAppLock.setOnClickListener { showAppLockDialog { refreshAppLockButton() } }
        sb.btnPermissions.setOnClickListener { showPermissionsDialog() }
        fun refreshDayCycleButton() {
            sb.btnDayCycle.text = if (store.getDayCycleMode() == 1) {
                "🌗 إيقاع الورق: نهار دائم — اضغط للتغيير"
            } else {
                "🌗 إيقاع الورق: تلقائي (${PaperInk.partLabel(PaperInk.currentPart(store))}) — اضغط للتغيير"
            }
        }
        refreshDayCycleButton()
        sb.btnDayCycle.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("🌗 إيقاع الورق")
                .setMessage("ورق وصال بيتنفس مع اليوم: فجر كريمي، نهار دافئ، عصر نحاسي، وليل حبري. اختر الإيقاع التلقائي أو ثبّته على نهار دائم. (الوضع الليلي من مفتاح «الوضع الليلي» فوق.)")
                .setPositiveButton("🌅 تلقائي حسب الوقت") { _, _ ->
                    store.setDayCycleMode(0)
                    refreshDayCycleButton()
                    PaperInk.apply(this, store, b.root)
                }
                .setNegativeButton("☀️ نهار دائم") { _, _ ->
                    store.setDayCycleMode(1)
                    refreshDayCycleButton()
                    PaperInk.apply(this, store, b.root)
                }
                .setNeutralButton("إغلاق", null)
                .show()
        }
        fun groupPulseLabel(mode: Int): String = when (mode) {
            1 -> "🌿 النبض الجماعي في الجروبات: جهات اتصالي — اضغط للتغيير"
            2 -> "🌿 النبض الجماعي في الجروبات: لا أحد — اضغط للتغيير"
            else -> "🌿 النبض الجماعي في الجروبات: الكل — اضغط للتغيير"
        }
        fun refreshGroupPulseButton() {
            sb.btnGroupPulse.text = groupPulseLabel(store.getGroupPulseMode())
        }
        refreshGroupPulseButton()
        sb.btnGroupPulse.setOnClickListener {
            val labels = arrayOf(
                "🌍 الكل — أي عضو في الجروب يشوف الإحصائية",
                "👥 جهات اتصالي — بس اللي بيني وبينهم صداقة مقبولة",
                "🚫 لا أحد — متبادل: مش هشوف حضور حد، ومحدش هيشوفني"
            )
            MaterialAlertDialogBuilder(this)
                .setTitle("🌿 النبض الجماعي")
                .setMessage("في الجروبات (٥–١٠ أعضاء) بيظهر عدد المتاحين واللي بيكتبوا — أرقام بس، من غير أسماء أبدًا. الإعداد ده متبادل وبيتحدث كل ٣٠ ثانية والشات مفتوح بس. عدد مرات الطلب: طلب واحد صغير كل ٣٠ ثانية — تأثيره على البطارية لا يُذكر.")
                .setSingleChoiceItems(labels, store.getGroupPulseMode()) { dlg, which ->
                    store.setGroupPulseMode(which)
                    refreshGroupPulseButton()
                    dlg.dismiss()
                    lifecycleScope.launch {
                        SupabaseApi.setGroupPulseMode(
                            store.getMyPhoneHash(), store.getAuthTokenHash(), which
                        )
                    }
                }
                .setNegativeButton("إغلاق", null)
                .show()
        }
        sb.btnBackupExport.setOnClickListener {
            dialog.dismiss()
            promptBackupPasswordExport()
        }
        sb.btnBackupImport.setOnClickListener {
            dialog.dismiss()
            backupImportLauncher.launch(arrayOf("*/*"))
        }
        val devShort = store.getOrCreateDeviceId().takeLast(8)
        // The cold-start number is measured on THIS device (process start ->
        // first frame) — never a made-up number.
        val startMs = store.getLastStartMs()
        val startText = if (startMs > 0L) {
            String.format(java.util.Locale.US, "%.2f", startMs / 1000f) + " ثانية"
        } else {
            "لسه مااتحسبش (افتح التطبيق مرة تانية)"
        }
        sb.tvDeviceInfo.text =
            "وصال الإصدار ${BuildConfig.VERSION_NAME}\nربط تلقائي ECDH P-256 + تشفير AES-256-GCM\n" +
                "زمن فتح التطبيق آخر مرة: $startText\nمعرّف الجهاز: ...$devShort\n" +
                DeliveryHealth.summary()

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

    private var ghostAppliedThisLaunch = false

    /**
     * Re-applies ghost mode once per launch when it's on locally — covers
     * enabling it before registering, and any server-side flag loss.
     */
    private fun applyGhostModeIfNeeded() {
        if (ghostAppliedThisLaunch) return
        if (!store.isGhostMode() || !store.isPhoneRegistered()) return
        ghostAppliedThisLaunch = true
        lifecycleScope.launch {
            SupabaseApi.setHiddenMode(store.getMyPhoneHash(), store.getAuthTokenHash(), true)
        }
    }

    /** Tells the user (dialog + system notification) when a newer Wesal exists. */
    private fun checkForAppUpdate() {
        // Was hitting the GitHub API on every single onResume — throttle
        // the foreground check; the background notifier covers the rest.
        val nowMs = System.currentTimeMillis()
        if (nowMs - store.getLastUpdateCheckAt() < 30 * 60_000L) return
        store.setLastUpdateCheckAt(nowMs)
        val current = try {
            packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        if (current.isBlank()) return
        lifecycleScope.launch {
            val info = UpdateChecker.check(current) ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            // The notification (with its direct download action) is posted
            // every time; the dialog also re-appears on every launch until
            // the update is installed — a single «لاحقًا» must not bury the
            // update for 24 hours (it made updates feel fake/broken).
            notifyUpdateAvailable(info)
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("🎉 في تحديث جديد لوصال v${info.version}")
                .setMessage("نزل إصدار أجمد وأسرع! دوس «تحميل التحديث» ووصال هيتحقق الأول من سلامة الملف وتوافقه مع النسخة المثبتة قبل ما يفتح المثبّت.")
                .setPositiveButton("⬇️ حدّث دلوقتي") { _, _ -> beginUpdate(info) }
                .setNegativeButton("لاحقًا", null)
                .show()
        }
    }

    private var pendingUpdate: UpdateChecker.UpdateInfo? = null
    private var updateDownloading = false

    /**
     * Downloads the new APK inside the app and installs it over this build:
     * no uninstall, no data loss. Android only asks the user to tap the
     * system's own "Install" button (silent installs are not allowed).
     */
    /**
     * The simple path everyone understands: one tap and the update downloads
     * in the background (progress lives in the notifications); the app only
     * opens itself for the one-time install-permission step.
     */
    private fun beginUpdate(info: UpdateChecker.UpdateInfo) {
        if (UpdateDownloadService.running) {
            Toast.makeText(this, "التحديث بينزّل بالفعل في الخلفية ⬇️ شوف الإشعارات", Toast.LENGTH_LONG).show()
            return
        }
        if (!AppUpdater.canInstall(this)) {
            // Permission dialog + settings trip (first time only).
            startInAppUpdate(info)
            return
        }
        UpdateDownloadService.start(this, info)
        try {
            NotificationManagerCompat.from(this).cancel(UpdateNotifier.NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
        Toast.makeText(
            this,
            "بدأ تحميل تحديث وصال v${info.version} في الخلفية ⬇️ كمّل عادي، واما يجهز دوس «تثبيت» من الإشعار",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun startInAppUpdate(info: UpdateChecker.UpdateInfo) {
        if (updateDownloading) return
        if (!AppUpdater.canInstall(this)) {
            pendingUpdate = info
            MaterialAlertDialogBuilder(this)
                .setTitle("🔐 إذن تثبيت التحديث (مرة واحدة)")
                .setMessage("عشان وصال يحدّث نفسه من جوه، فعّل «السماح بتثبيت التطبيقات» لوصال من الشاشة اللي هتفتح. بعدها ارجع هنا وهيكمّل التحميل والتثبيت لوحده فوق النسخة الحالية — من غير ما يمسح أي حاجة.")
                .setPositiveButton("فتح الإعدادات") { _, _ -> AppUpdater.openInstallPermissionSettings(this) }
                .setNegativeButton("لاحقًا") { _, _ -> pendingUpdate = null }
                .show()
            return
        }
        pendingUpdate = null
        updateDownloading = true
        val bar = android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(56, 32, 56, 16)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("⬇️ بيحدّث وصال v${info.version}...")
            .setMessage("بينزّل التحديث جوّه التطبيق وبيتحقق من بصمته وتوقيعه — أما يخلص ويكون متوافقًا هيفتح لك التثبيت.")
            .setView(bar)
            .setCancelable(false)
            .create()
        dialog.show()
        lifecycleScope.launch {
            when (val result = AppUpdater.download(this@MainActivity, info) { pct -> bar.progress = pct }) {
                is AppUpdater.DownloadResult.Success -> {
                    updateDownloading = false
                    dialog.dismiss()
                    when (val installResult = AppUpdater.install(this@MainActivity, result.file)) {
                        is AppUpdater.InstallResult.Started -> {
                            Toast.makeText(this@MainActivity, "نزّل التحديث وتم التحقق منه ✓ دوس «تثبيت» وخلاص", Toast.LENGTH_LONG).show()
                        }
                        is AppUpdater.InstallResult.Failure -> {
                            MaterialAlertDialogBuilder(this@MainActivity)
                                .setTitle("⚠️ تعذر بدء تثبيت التحديث")
                                .setMessage(installResult.message)
                                .setPositiveButton("فتح صفحة التحميل") { _, _ ->
                                    try {
                                        startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(info.downloadUrl)))
                                    } catch (_: Throwable) {
                                    }
                                }
                                .setNegativeButton("تمام", null)
                                .show()
                        }
                    }
                }
                is AppUpdater.DownloadResult.Failure -> {
                    updateDownloading = false
                    dialog.dismiss()
                    val title = when (result.kind) {
                        AppUpdater.FailureKind.SIGNATURE_MISMATCH -> "⚠️ التحديث مش متوافق مع النسخة المثبتة"
                        AppUpdater.FailureKind.VERSION_NOT_NEWER -> "ℹ️ مفيش نسخة أحدث للتثبيت"
                        AppUpdater.FailureKind.INVALID_APK -> "⚠️ ملف التحديث مش سليم"
                        AppUpdater.FailureKind.NETWORK -> "⚠️ التحميل مكمّلش"
                        AppUpdater.FailureKind.INSTALLER -> "⚠️ تعذر بدء التثبيت"
                    }
                    val builder = MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle(title)
                        .setMessage(result.message)
                        .setNegativeButton("تمام", null)
                    if (result.kind != AppUpdater.FailureKind.SIGNATURE_MISMATCH &&
                        result.kind != AppUpdater.FailureKind.VERSION_NOT_NEWER
                    ) {
                        builder.setPositiveButton("إعادة المحاولة") { _, _ ->
                            pendingUpdate = null
                            startInAppUpdate(info)
                        }
                    }
                    builder.show()
                }
            }
        }
    }

    private fun handleUpdateIntent() {
        if (intent?.getBooleanExtra("wesal_open_update", false) != true) return
        val url = intent.getStringExtra("wesal_update_url").orEmpty()
        val ver = intent.getStringExtra("wesal_update_ver").orEmpty()
        intent.removeExtra("wesal_open_update")
        intent.removeExtra("wesal_update_url")
        intent.removeExtra("wesal_update_ver")
        if (url.isBlank()) return
        // Re-fetch the full release info (size + SHA-256 digest) so the
        // download is verified against GitHub's published fingerprint.
        lifecycleScope.launch {
            val current = try {
                packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            val full = if (current.isNotBlank()) UpdateChecker.check(current) else null
            beginUpdate(full ?: UpdateChecker.UpdateInfo(ver, url, ""))
        }
    }

    private fun notifyUpdateAvailable(info: UpdateChecker.UpdateInfo) {
        UpdateNotifier.notify(this, info)
    }

    /** Uploads the pre-encrypted away text for every 1-1 chat so the SERVER
     *  can answer once per chat while this phone is off or has no internet. */
    private fun syncAwayToServer(enabled: Boolean) {
        val myId = store.getOrCreateDeviceId()
        lifecycleScope.launch {
            if (!enabled) {
                SupabaseApi.awayOffServer(myId)
                return@launch
            }
            for (room in store.getRooms().filter { !it.isGroup && !it.iBlocked && !it.blockedMe }) {
                val msg = ChatMessage(
                    id = 0L, rev = 0L,
                    clientMsgId = java.util.UUID.randomUUID().toString(),
                    senderDeviceId = myId,
                    msgType = "text",
                    text = store.getAwayText(),
                    createdAtMs = System.currentTimeMillis()
                )
                val cipher = withContext(Dispatchers.Default) {
                    val key = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
                    CryptoManager.encryptString(msg.toPayloadJson(), key)
                }
                SupabaseApi.setAwayServer(myId, room.roomHash, cipher)
            }
        }
    }

    /** Sends due scheduled messages for rooms that are not currently open. */
    private fun flushDueScheduledGlobal() {
        val now = System.currentTimeMillis()
        val due = store.getScheduledMessages().filter { it.sendAtMs <= now }
        if (due.isEmpty()) return
        val deviceId = store.getOrCreateDeviceId()
        lifecycleScope.launch {
            for (s in due) {
                val room = store.getRoom(s.roomHash)
                if (room == null) {
                    store.removeScheduledMessage(s.clientMsgId)
                    continue
                }
                try {
                    val msg = ChatMessage(
                        id = 0L, rev = 0L,
                        clientMsgId = s.clientMsgId,
                        senderDeviceId = deviceId,
                        msgType = "text",
                        text = s.text,
                        createdAtMs = System.currentTimeMillis(),
                        sendState = SendState.SENDING
                    )
                    val enc = withContext(Dispatchers.Default) {
                        val key = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
                        CryptoManager.encryptString(msg.toPayloadJson(), key)
                    }
                    val res = SupabaseApi.sendMessage(room.roomHash, deviceId, s.clientMsgId, "text", enc)
                    if (res is ApiResult.Success) store.removeScheduledMessage(s.clientMsgId)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** Home room search: filters the already-loaded local list (no backend involved). */
    private fun applyRoomFilter() {
        if (!::adapter.isInitialized) return
        val q = roomQuery.trim()
        // hidden friends stay out of the list (behind the secret PIN), and my
        // own nicknames for friends win over their profile names.
        val visible = allRooms
            .filter { it.archived == showingArchivedRooms }
            .filter { it.isGroup || it.partnerPhoneHash.isBlank() || !store.isHiddenContact(it.partnerPhoneHash) }
            .map { room ->
                val custom = if (!room.isGroup) store.getCustomName(room.partnerPhoneHash) else ""
                if (custom.isNotBlank()) room.copy(partnerName = custom) else room
            }
        val filtered = if (q.isBlank()) visible else visible.filter {
            it.effectiveTitle().contains(q, ignoreCase = true) ||
                it.lastPreview.contains(q, ignoreCase = true) ||
                it.partnerPhoneDisplay.contains(q)
        }
        adapter.submitList(filtered)
    }

    private fun openChat(roomHash: String) {
        startActivity(
            Intent(this, ChatActivity::class.java).putExtra(ChatActivity.EXTRA_ROOM_HASH, roomHash)
        )
        overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_STAY_HOME = "extra_stay_home"
        const val EXTRA_OPEN_CREATE_GROUP = "extra_open_create_group"
        private const val STATE_DID_AUTO_OPEN = "state_did_auto_open"
        private const val STATE_IN_PAIR_MODE = "state_in_pair_mode"
        private const val STATE_HOST_PIN = "state_host_pin"
    }
}
