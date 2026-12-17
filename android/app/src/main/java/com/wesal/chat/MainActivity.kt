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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatDelegate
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
    private lateinit var roomsSearchHeader: RoomsSearchHeaderAdapter
    private var searchHeaderAtBottom = false
    private var allRooms: List<SavedRoom> = emptyList()
    private var roomQuery: String = ""

    /**
     * The home screen has three separate places: private chats, the
     * statuses and the groups. Each one is its own tab — nothing is
     * stacked on top of anything else.
     */
    private var filteredRoomsCount: Int = 0
    private var statusOwners: List<OwnerStatuses> = emptyList()

    /**
     * The truth about the network on the home screen: the chats stay on
     * the screen, but the user has to know that nothing new is coming
     * in until the network comes back.
     */
    private fun updateOfflineBar() {
        val online = try {
            val cm = getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as android.net.ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Throwable) {
            true
        }
        b.tvOfflineBar.visibility = if (online) View.GONE else View.VISIBLE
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
    private var profileAvatarUploadDialog: android.app.Dialog? = null
    private var requestedOwnAvatarHash: String? = null

    /** System Photo Picker exposes local photos and installed cloud providers (including Photos). */
    private val profilePhotoPicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            profilePhotoCropLauncher.launch(
                Intent(this, CropActivity::class.java)
                    .putExtra(CropActivity.EXTRA_URI, uri.toString())
                    .putExtra(CropActivity.EXTRA_ASPECT, 1f)
            )
        }
    }

    /** User previews and repositions the selected image before it is applied. */
    private val profilePhotoCropLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val path = result.data?.getStringExtra(CropActivity.EXTRA_RESULT_PATH)
        if (result.resultCode != RESULT_OK || path.isNullOrBlank()) return@registerForActivityResult
        lifecycleScope.launch {
            val source = java.io.File(path)
            val saved = withContext(Dispatchers.IO) {
                try { saveProfilePhotoFromUri(android.net.Uri.fromFile(source)) } finally { source.delete() }
            }
            if (saved) {
                store.setProfilePhotoOwner(store.getMyPhoneHash())
                store.bumpProfilePhotoVersion()
                welcomeAvatarImg?.let { img ->
                    runCatching {
                        img.setImageBitmap(android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath))
                        img.visibility = View.VISIBLE
                    }
                }
                refreshSettingsAvatar()
                uploadProfilePhoto { synced ->
                    val message = if (synced) "تم حفظ صورتك الشخصية في حسابك ✓"
                    else "الصورة محفوظة على الجهاز، لكن تعذرت مزامنتها. افحص الاتصال وحاول مرة أخرى."
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                }
            } else {
                Toast.makeText(this@MainActivity, "تعذر تجهيز الصورة — حاول اختيار صورة أخرى", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAvatarPicker() {
        profilePhotoPicker.launch(
            androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    /** Saves the compressed photo through the account-bound profile RPC. */
    private fun uploadProfilePhoto(onComplete: (Boolean) -> Unit) {
        val myHash = store.getMyPhoneHash()
        val authHash = store.getAuthTokenHash()
        if (myHash.isBlank() || authHash.isBlank()) {
            onComplete(false)
            return
        }
        val progress = android.widget.ProgressBar(this).apply {
            isIndeterminate = true
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        profileAvatarUploadDialog = MaterialAlertDialogBuilder(this)
            .setTitle("جارٍ حفظ الصورة")
            .setMessage("يتم رفع الصورة بأمان. لا تغلق التطبيق الآن.")
            .setView(progress)
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            try {
                val b64 = withContext(Dispatchers.IO) {
                    runCatching {
                        android.util.Base64.encodeToString(store.profilePhotoFile().readBytes(), android.util.Base64.NO_WRAP)
                    }.getOrNull().orEmpty()
                }
                if (b64.isBlank() || b64.length > 130_000) {
                    onComplete(false)
                    return@launch
                }
                // Use the same account-bound RPC and compact image format as group avatars;
                // retry transient failures without blocking the UI thread.
                repeat(3) { attempt ->
                    when (val result = SupabaseApi.setAvatar(myHash, authHash, b64, null)) {
                        is ApiResult.Success -> {
                            store.putAvatarEntry(myHash, result.data, b64)
                            onComplete(true)
                            return@launch
                        }
                        is ApiResult.Error -> if (attempt == 2) {
                            onComplete(false)
                            return@launch
                        }
                    }
                    delay(700L * (attempt + 1))
                }
            } finally {
                profileAvatarUploadDialog?.dismiss()
                profileAvatarUploadDialog = null
            }
        }
    }

    /** Samples large gallery images before decoding and stores a compact square JPEG avatar. */
    private fun saveProfilePhotoFromUri(uri: android.net.Uri): Boolean = try {
        val jpeg = AvatarImageEncoder.encode(contentResolver, uri) ?: return false
        store.profilePhotoFile().outputStream().use { it.write(jpeg) }
        store.profilePhotoFile().length() > 0
    } catch (_: Throwable) {
        false
    }

    private fun refreshSettingsAvatar() {
        val views = settingsAvatarViews ?: return
        val (img, letter) = views
        val bmp = if (store.hasProfilePhoto()) {
            runCatching { android.graphics.BitmapFactory.decodeFile(store.profilePhotoFile().absolutePath) }.getOrNull()
        } else {
            store.avatarBitmap(store.getMyPhoneHash())
        }
        if (bmp != null) {
            img.setImageBitmap(bmp)
            img.visibility = View.VISIBLE
            letter.visibility = View.GONE
            return
        }
        img.visibility = View.GONE
        letter.visibility = View.VISIBLE
        requestOwnAvatarIfNeeded()
    }

    private fun requestOwnAvatarIfNeeded() {
        val phoneHash = store.getMyPhoneHash()
        val token = store.getAuthTokenHash()
        if (phoneHash.isBlank() || token.isBlank() || requestedOwnAvatarHash == phoneHash) return
        requestedOwnAvatarHash = phoneHash
        lifecycleScope.launch {
            when (val result = SupabaseApi.getAvatars(phoneHash, token, listOf(phoneHash))) {
                is ApiResult.Success -> {
                    result.data.firstOrNull { it.phoneHash == phoneHash }?.let {
                        store.putAvatarEntry(it.phoneHash, it.avatarVer, it.avatarB64)
                        refreshSettingsAvatar()
                    }
                }
                is ApiResult.Error -> requestedOwnAvatarHash = null
            }
        }
    }

    private var homePollJob: Job? = null
    private var pairPollJob: Job? = null
    private var radarAnimJob: Job? = null

    private var isInPairMode: Boolean = false
    private var isSignupMode: Boolean = false
    private val authComposeLoading = mutableStateOf(false)
    private val authComposeError = mutableStateOf("")
    private val authComposeDial = mutableStateOf("")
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
                if (ok) "تم حفظ النسخة المشفرة. احتفظ بالملف وكلمة مروره في مكان آمن"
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
    ) { granted ->
        store.markPermissionAsked(Manifest.permission.POST_NOTIFICATIONS)
        if (!granted) Toast.makeText(this, "فعّل إشعارات وصال من إعدادات التطبيق عشان توصلك الرسائل", Toast.LENGTH_LONG).show()
        WesalApp.refreshDelivery(this)
        updateHeaderMeta()
    }

    // ---------------- Grant-all permissions hub ----------------

    /** Runtime permissions Wesal actually needs, with why each is needed. */
    private data class PermSpec(val permission: String, val label: String, val minSdk: Int = 1)

    private val requiredPermissions = listOf(
        PermSpec(Manifest.permission.POST_NOTIFICATIONS, "الإشعارات — تنبيهات الرسائل والمكالمات", 33),
        PermSpec(Manifest.permission.READ_CONTACTS, "جهات الاتصال — ابحث عن أصدقائك على وصال", 23),
        PermSpec(Manifest.permission.RECORD_AUDIO, "الميكروفون — الرسائل الصوتية والمكالمات", 23),
        PermSpec(Manifest.permission.CAMERA, "الكاميرا — التقاط الصور داخل وصال", 23),
        PermSpec(Manifest.permission.ACCESS_FINE_LOCATION, "الموقع — مشاركة موقعك في المحادثات", 23)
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
            if (grantedCount == results.size) "تم منح جميع الأذونات"
            else "اتمنح $grantedCount من ${results.size} — الباقي ممكن تفعّله من إعدادات التطبيق",
            Toast.LENGTH_LONG
        ).show()
        WesalApp.refreshDelivery(this)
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
                text = (if (granted) "مسموح · " else "غير مسموح · ") + spec.label +
                    if (needsSettings) " — من إعدادات التطبيق" else ""
                textSize = 13.5f
                minHeight = dp(48)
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
            .setTitle("أذونات التطبيق")
            .setView(root)
            .setNegativeButton("إغلاق", null)
        if (missing.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "كل الأذونات المطلوبة ممنوحة"
                textSize = 13.5f
                setPadding(dp(4), dp(10), dp(4), dp(6))
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.brand_primary))
            })
        } else {
            builder.setPositiveButton("منح جميع الأذونات (${missing.size})") { _, _ ->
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

    private var contactsSyncInProgress: Boolean = false
    private var pendingContactsAction: String = "sheet"
    private var pendingFriendSheet: SheetAddFriendBinding? = null
    private var pendingFriendDialog: BottomSheetDialog? = null

    private val pickContactLauncher = registerForActivityResult(
        ActivityResultContracts.PickContact()
    ) { uri ->
        if (uri != null) handlePickedContact(uri)
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        return BottomNav.handleSwipe(this, event, "chats") || super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = LocalStore(this)
        store.bindLegacyProfilePhotoToCurrentAccount()
        // The night mode of the app is the one from Settings — applied
        // BEFORE the views inflate, otherwise the light colours never
        // show up and the switch looks broken.
        delegate.localNightMode =
            if (store.isDarkMode()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setTheme(WesalTheme.themeRes(this))
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)
        applyWideScreenLayout()
        measureColdStart()

        // The preferences of the account follow the account: a change
        // here is saved in the account, and the account's preferences
        // are pulled in when the app opens.
        LocalStore.onAccountSettingChanged = { pushAccountSettings() }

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
            b.rvRooms.setPadding(dp(12), dp(6), dp(12), dp(24))
            // The bottom navigation sits ON TOP of the system bar on
            // Android 15 — it moves up with the real inset, so nothing
            // is ever hidden behind the gesture bar.
            val navView = b.bottomNav.root
            val navLp = navView.layoutParams as? android.widget.LinearLayout.LayoutParams
            if (navLp != null) {
                val wanted = sys.bottom + dp(8)
                if (navLp.bottomMargin != wanted) {
                    navLp.bottomMargin = wanted
                    navView.layoutParams = navLp
                }
            }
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
    /**
     * On a big screen (a tablet) the app must not stretch from edge to
     * edge: a conversation list that is 1000dp wide is unreadable.
     *
     * The content keeps a sane width and sits in the middle of the
     * screen. On a phone nothing changes.
     */
    private fun applyWideScreenLayout() {
        val widthDp = resources.configuration.screenWidthDp
        if (widthDp < 600) return
        val density = resources.displayMetrics.density
        val maxWidth = (560 * density).toInt()
        val params = b.rootLayout.layoutParams
        if (params is android.widget.FrameLayout.LayoutParams) {
            params.width = maxWidth
            params.gravity = android.view.Gravity.CENTER
            b.rootLayout.layoutParams = params
        }
    }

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
        // The bottom bar of the other screens asks for a new chat from
        // here: the sheet belongs to this screen.
        if (intent.getBooleanExtra(EXTRA_OPEN_NEW_CHAT, false)) {
            intent.removeExtra(EXTRA_OPEN_NEW_CHAT)
            if (::b.isInitialized && store.isPhoneRegistered()) showAddFriendSheet()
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
     * the safety net.
     *
     * The delivery itself is shared with the rest of the app: many
     * events in a row become one delivery, not one delivery each.
     */
    private val instantPingListener: (String) -> Unit = { roomHash ->
        lifecycleScope.launch {
            try {
                DeliveryCoordinator.deliverNow(this@MainActivity, store, roomHash)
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
        applyGhostModeIfNeeded()
        flushDueScheduledGlobal()
        if (store.isPhoneRegistered()) {
            PushManager.refreshRegistration(this)
            if (store.isLiveBgEnabled() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !store.wasPermissionAsked(Manifest.permission.POST_NOTIFICATIONS) &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) requestNotifPermissionIfNeeded()
        }
        refreshStatuses()
        // The badge on the «الحالة» tab is drawn from what we already
        // know — it must not wait for the network.
        updateStatusBadge()
        updateBellBadge()
        updateOfflineBar()
        // The app is open: the launcher badge goes away.
        LauncherBadge.apply(this, 0)
        WesalApp.activeRoomHash = null
        updateActiveView()
        WesalApp.refreshDelivery(this)
        PaperInk.apply(this, store, b.root)
    }

    override fun onPause() {
        RealtimeSignal.removeListener(instantPingListener)
        stopAllLoops()
        // The app is going into the background: the launcher badge shows
        // how many messages are waiting.
        updateLauncherBadge()
        super.onPause()
    }

    /** The red badge on the launcher icon: the unread message count. */
    private fun updateLauncherBadge() {
        try {
            val unread = HomeRooms.unreadBadgeCount(store.getRooms())
            LauncherBadge.apply(this, unread)
        } catch (_: Throwable) {
        }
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
        fun bindThemeToggle() {
            val dark = store.isDarkMode()
            b.btnTheme.setImageResource(if (dark) R.drawable.ic_sun_theme else R.drawable.ic_moon_theme)
            b.btnTheme.contentDescription = if (dark) "التبديل إلى وضع النهار" else "التبديل إلى الوضع الليلي"
        }
        bindThemeToggle()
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
        Motion.pressable(b.btnAiCompanion)
        b.btnAiCompanion.setOnClickListener {
            startActivity(Intent(this, AiChatActivity::class.java))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        // Subtle scale feedback on the home actions + bottom nav
        // (pressable never consumes the click).
        Motion.pressable(b.bottomNav.navFriends)
        Motion.pressable(b.bottomNav.navGroups)
        Motion.pressable(b.bottomNav.navStatus)
        Motion.pressable(b.bottomNav.navChats)
    }

    private fun setupOnboarding() {
        b.btnAuthLogin.setOnClickListener { openPhoneAuthForm(signUp = false) }
        b.btnAuthSignup.setOnClickListener { openPhoneAuthForm(signUp = true) }
        b.btnAuthBack.setOnClickListener {
            b.authForm.visibility = View.GONE
            b.authLanding.visibility = View.VISIBLE
            Motion.enterScreen(b.authLanding)
        }
        b.btnAuthShare.setOnClickListener {
            val shareText = "تواصل مع أصحابك على وصال 💜\n${AppConfig.APK_DOWNLOAD_URL}"
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            startActivity(Intent.createChooser(sendIntent, "مشاركة تطبيق وصال"))
        }
        Motion.pressable(b.btnAuthLogin)
        Motion.pressable(b.btnAuthSignup)
        Motion.pressable(b.btnAuthShare)
        Motion.pressable(b.btnAuthBack)

        detectCountryDialIfNeeded()
        updateOnboardCountryButton()
        authComposeDial.value = store.getDefaultCountryDial()
        if (b.etOnboardPhone.text.isNullOrBlank()) {
            val saved = store.getLastPhoneInput()
            if (saved.isNotBlank()) b.etOnboardPhone.setText(saved)
        }
        b.authComposeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        b.authComposeView.setContent {
            WesalAuthScreen(
                initialPhone = b.etOnboardPhone.text?.toString().orEmpty(),
                countryDial = authComposeDial.value.ifBlank { store.getDefaultCountryDial() },
                savedDisplayName = store.getDisplayName(),
                loading = authComposeLoading.value,
                errorMessage = authComposeError.value,
                animationsEnabled = authAnimationsEnabled(this@MainActivity),
                onCountryPicker = { arabic -> showCountryPicker(arabic) },
                onShare = { arabic -> shareAuthApp(arabic) },
                onSubmit = { signup, phone, name, password -> submitAuthFromCompose(signup, phone, name, password) },
                onRestoreBackup = { backupImportLauncher.launch(arrayOf("*/*")) },
                isLocalAccount = { rawPhone -> isPhoneAlreadySavedHere(rawPhone) }
            )
        }
        b.btnOnboardStart.setOnClickListener { submitOnboardingPhone() }
        b.etOnboardName.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE) {
                b.etOnboardPin.requestFocus()
                true
            } else false
        }
        b.etOnboardPhone.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT) {
                if (b.tilOnboardName.visibility == View.VISIBLE) b.etOnboardName.requestFocus()
                else b.etOnboardPin.requestFocus()
                true
            } else false
        }
        b.etOnboardPin.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitOnboardingPhone()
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
        b.etOnboardPin.addTextChangedListener(watcher)
        updateOnboardingPreview()
    }

    private fun shareAuthApp(arabic: Boolean) {
        val message = if (arabic) "تواصل مع أصحابك على وصال 💜" else "Connect with your friends on Wesal 💜"
        val title = if (arabic) "مشاركة تطبيق وصال" else "Share Wesal"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "$message\n${AppConfig.APK_DOWNLOAD_URL}")
        }
        startActivity(Intent.createChooser(sendIntent, title))
    }

    private fun submitAuthFromCompose(signUp: Boolean, phone: String, name: String, password: String) {
        if (authComposeLoading.value) return
        val e164 = CryptoManager.normalizePhoneE164(phone, store.getDefaultCountryDial())
        if (e164 == null || !PhoneAuthValidation.validPassword(password)) return
        val needsName = signUp || !isPhoneAlreadySavedHere(phone)
        if (needsName && !PhoneAuthValidation.validDisplayName(name)) return

        isSignupMode = signUp
        openPhoneAuthForm(signUp)
        b.etOnboardPhone.setText(phone)
        b.etOnboardName.setText(name)
        b.etOnboardPin.setText(password)
        authComposeError.value = ""
        authComposeLoading.value = true
        submitOnboardingPhone()
    }

    private fun openPhoneAuthForm(signUp: Boolean) {
        isSignupMode = signUp
        b.authLanding.visibility = View.GONE
        b.authForm.visibility = View.VISIBLE
        b.tvAuthFormTitle.text = if (signUp) "إنشاء حساب وصال" else "تسجيل الدخول إلى وصال"
        b.tvAuthFormTitle.contentDescription = b.tvAuthFormTitle.text
        b.btnOnboardStart.text = if (signUp) "إنشاء الحساب" else "تسجيل الدخول"
        b.tilOnboardPin.hint = "كلمة المرور (4 أحرف على الأقل)"
        b.tilOnboardName.hint = if (signUp) {
            "اسم العرض"
        } else {
            "اسم العرض الحالي لحسابك — للحفاظ عليه"
        }
        val phone = b.etOnboardPhone.text?.toString().orEmpty()
        val needsName = signUp || !isPhoneAlreadySavedHere(phone)
        b.tilOnboardName.visibility = if (needsName) View.VISIBLE else View.GONE
        if (!signUp && !needsName) b.etOnboardName.setText(store.getDisplayName())
        b.tvOnboardError.visibility = View.GONE
        updateOnboardingPreview()
        Motion.enterScreen(b.authForm)
    }

    /** The existing RPC requires a display_name on recovery; reuse the cached
     * name only when the entered number matches this installation's account. */
    private fun isPhoneAlreadySavedHere(rawPhone: String): Boolean {
        val e164 = CryptoManager.normalizePhoneE164(rawPhone, store.getDefaultCountryDial()) ?: return false
        return CryptoManager.derivePhoneHash(e164) == store.getMyPhoneHash() &&
            store.getDisplayName().isNotBlank()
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
        val password = b.etOnboardPin.text?.toString()?.trim().orEmpty()
        val e164 = CryptoManager.normalizePhoneE164(phoneRaw, store.getDefaultCountryDial())
        val localAccount = e164 != null && isPhoneAlreadySavedHere(phoneRaw)
        val needsName = isSignupMode || !localAccount
        if (b.authForm.visibility == View.VISIBLE) {
            b.tilOnboardName.visibility = if (needsName) View.VISIBLE else View.GONE
        }

        val message = when {
            phoneRaw.isBlank() -> "اكتب رقم هاتفك للمتابعة"
            e164 == null -> "رقم الهاتف غير مكتمل أو غير صحيح"
            !PhoneAuthValidation.validPassword(password) -> "اكتب كلمة مرور من 4 أحرف على الأقل"
            needsName && !PhoneAuthValidation.validDisplayName(name) -> if (isSignupMode) {
                "اكتب اسم العرض (حرفان على الأقل)"
            } else {
                "اكتب اسم العرض الحالي للحفاظ على اسم حسابك"
            }
            else -> "✓ ${CryptoManager.formatPhonePretty(e164)} — لا نرسل SMS أو رموز تحقق"
        }
        b.tvPhonePreview.text = message
        val valid = phoneRaw.isNotBlank() && e164 != null &&
            PhoneAuthValidation.validPassword(password) &&
            (!needsName || PhoneAuthValidation.validDisplayName(name))
        b.tvPhonePreview.setTextColor(
            ContextCompat.getColor(this, if (valid) R.color.status_online else R.color.text_secondary)
        )
        b.btnOnboardStart.isEnabled = valid && b.pbOnboard.visibility != View.VISIBLE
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

        // This is the existing account password/PIN verifier; it is hashed
        // locally and the raw password is never sent to Supabase.
        if (!PhoneAuthValidation.validPassword(pinRaw)) {
            b.etOnboardPin.error = "كلمة المرور لازم تكون 4 أحرف على الأقل"
            return
        }
        val sameLocalAccount = isPhoneAlreadySavedHere(phoneRaw)
        val accountDisplayName = if (!isSignupMode && sameLocalAccount) {
            store.getDisplayName()
        } else {
            name
        }
        if (!PhoneAuthValidation.validDisplayName(accountDisplayName)) {
            b.etOnboardName.error = if (isSignupMode) "اكتب اسم العرض (حرفان على الأقل)" else
                "اكتب اسم العرض الحالي لحسابك حتى لا يتغير"
            b.tilOnboardName.visibility = View.VISIBLE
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

            val pinVerifierHash = CryptoManager.derivePinVerifierHash(phoneHash, pinRaw)
            val privBackupEnc = CryptoManager.encryptPrivBackup(ecdhPair.privatePkcs8B64, pinRaw, phoneHash)

            val res = SupabaseApi.registerPhoneRaw(
                phoneHash = phoneHash,
                phoneDisplay = e164,
                // The current RPC requires a display name on registration
                // and recovery. For this device's existing account reuse the
                // saved name so authentication never overwrites it.
                displayName = accountDisplayName.trim(),
                accountId = accountId,
                authTokenHash = authTokenHash,
                identityPubSpki = ecdhPair.publicSpkiB64,
                pinVerifierHash = pinVerifierHash,
                privBackupEnc = privBackupEnc
            )

            withContext(Dispatchers.Main) {
                b.pbOnboard.visibility = View.GONE
                authComposeLoading.value = false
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
                    store.bindLegacyProfilePhotoToCurrentAccount()
                    store.setIdentityEcdhPair(restoredPair ?: ecdhPair)

                    withContext(Dispatchers.Main) {
                        if (result.hasPin) {
                            b.tvRecoveryBanner.visibility = View.VISIBLE
                            b.tvRecoveryBanner.text = "تم حفظ رقمك السري لاسترجاع الحساب"
                        }
                        requestNotifPermissionIfNeeded()
                        isInPairMode = false
                        updateActiveView()
                        // The account now exists on the server, so the
                        // signal token can be registered: from this moment
                        // the phone hears about every conversation of the
                        // account — even one it has not opened yet.
                        WesalApp.refreshDelivery(this@MainActivity)
                        lifecycleScope.launch {
                            pollPhoneDmsOnce()
                        }
                        // An account that already existed is not a new
                        // account: everything about it is already saved
                        // (the name, the picture, the friends). Asking
                        // again would be noise — the user made it clear.
                        if (result.mode == "registered") {
                            offerContactsDiscovery()
                            showWelcomeSetup()
                        } else {
                            Toast.makeText(
                                this@MainActivity,
                                "حسابك رجع زي ما هو — كل حاجة محفوظة فيه ✓",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                res.second != null -> {
                    val err = res.second!!
                    withContext(Dispatchers.Main) {
                        b.tvOnboardError.text = err.message
                        b.tvOnboardError.visibility = View.VISIBLE
                        authComposeError.value = err.message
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
        val chooseAvatar = View.OnClickListener { openAvatarPicker() }
        wb.btnWelcomePhoto.setText("اختر صورتك من الجهاز")
        wb.btnWelcomePhoto.setOnClickListener(chooseAvatar)
        wb.imgWelcomeAvatar.setOnClickListener(chooseAvatar)
        wb.tvWelcomeAvatarLetter.setOnClickListener(chooseAvatar)
        wb.btnWelcomePeople.setOnClickListener {
            dialog.dismiss()
            startActivity(PeopleActivity.intent(this, PeopleActivity.TAB_PHONE_LOOKUP))
        }
        wb.btnWelcomeSkip.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            welcomeRingAnimator?.cancel()
            welcomeRingAnimator = null
            welcomeAvatarImg = null
        }
        dialog.show()
    }

    private fun showCountryPicker(arabic: Boolean = true) {
        val countries = CryptoManager.COUNTRIES
        val currentDial = store.getDefaultCountryDial()
        val items = countries.map { "${it.flag} ${it.nameAr} (+${it.dial})" }.toTypedArray()
        var selectedIndex = countries.indexOfFirst { it.dial == currentDial }.coerceAtLeast(0)

        MaterialAlertDialogBuilder(this)
            .setTitle(if (arabic) "اختر دولة" else "Choose a country")
            .setSingleChoiceItems(items, selectedIndex) { _, which ->
                selectedIndex = which
            }
            .setPositiveButton(if (arabic) "موافق" else "OK") { _, _ ->
                val selected = countries[selectedIndex]
                store.setDefaultCountryDial(selected.dial)
                store.setCountryCustomized(true)
                authComposeDial.value = selected.dial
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
        b.tvOfflineBar.setOnClickListener {
            updateOfflineBar()
            refreshRoomsUi()
            if (b.tvOfflineBar.visibility == View.GONE) {
                Toast.makeText(this, "عاد الاتصال بالإنترنت", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "لا يوجد اتصال بعد — حاول مرة أخرى", Toast.LENGTH_SHORT).show()
            }
        }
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
        adapter.storeProvider = { store }
        b.rvRooms.layoutManager = LinearLayoutManager(this)
        searchHeaderAtBottom = store.isRoomsSearchAtBottom()
        roomsSearchHeader = RoomsSearchHeaderAdapter(
            onSearch = {
                startActivity(Intent(this, GlobalSearchActivity::class.java))
                overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
            },
            onMove = {
                searchHeaderAtBottom = !searchHeaderAtBottom
                store.setRoomsSearchAtBottom(searchHeaderAtBottom)
                attachRoomsListAdapters()
                Toast.makeText(
                    this,
                    if (searchHeaderAtBottom) "نُقل البحث لأسفل القائمة — اضغط ⠿ لإعادته للأعلى" else "عاد البحث لأعلى القائمة",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
        attachRoomsListAdapters()

        showChatsHome()
        // The shared four-section bar stays consistent across primary screens.
        BottomNav.wire(
            activity = this,
            nav = b.bottomNav,
            current = "chats"
        )
        b.bottomNav.navChats.setOnClickListener {
            b.rvRooms.scrollToPosition(0)
        }
        b.btnArchivedEntry.setOnClickListener {
            showingArchivedRooms = !showingArchivedRooms
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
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
                Toast.makeText(this, "تم نسخ رقمك — أرسله إلى أي صديق", Toast.LENGTH_SHORT).show()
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
        val authLandingVisible = !isPhoneRegistered && !isInPairMode
        b.topBar.visibility = if (authLandingVisible) View.GONE else View.VISIBLE
        if (authLandingVisible) {
            window.statusBarColor = android.graphics.Color.rgb(7, 4, 17)
            window.navigationBarColor = android.graphics.Color.rgb(7, 4, 17)
            androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
                .isAppearanceLightStatusBars = false
        } else {
            window.statusBarColor = ContextCompat.getColor(this, R.color.system_bar_bg)
            window.navigationBarColor = ContextCompat.getColor(this, R.color.bg_app)
            androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
                .isAppearanceLightStatusBars = !store.isDarkMode()
        }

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
            val onboardingEntering = b.onboardingView.visibility != View.VISIBLE
            b.onboardingView.visibility = View.VISIBLE
            if (onboardingEntering) Motion.enterScreen(b.onboardingView)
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
        startHomePolling()
        maybeAutoSyncContacts()
        // The preferences of the account come with the account.
        pullAccountSettings()
    }

    private var lastRoomsUiSnapshot: List<SavedRoom>? = null
    private var lastGroupAvatarRefreshAtMs = 0L
    private var groupAvatarRefreshInFlight = false
    private var showingArchivedRooms = false

    private fun refreshRoomsUi() {
        // The network can come and go while the app is open: the strip
        // follows it on every poll.
        updateOfflineBar()
        val rooms = store.getRooms()
        refreshGroupAvatarCache(rooms)
        // The red badge counts what is waiting — so it follows the list.
        refreshBellBadgeLocal()
        val archivedCount = rooms.count { it.archived }
        if (archivedCount > 0 || showingArchivedRooms) {
            b.btnArchivedEntry.visibility = View.VISIBLE
            b.btnArchivedEntry.text = if (showingArchivedRooms) {
                "← الرجوع إلى كل المحادثات"
            } else {
                "المحادثات المؤرشفة ($archivedCount)"
            }
        } else {
            b.btnArchivedEntry.visibility = View.GONE
        }
        // The 8s home poll re-parsed and re-diffed the whole rooms list
        // even when nothing had changed — skip the UI work entirely then.
        if (rooms == lastRoomsUiSnapshot && ::adapter.isInitialized) {
            updateRoomsVisibility()
            return
        }
        lastRoomsUiSnapshot = rooms
        // keep the home-screen widget in sync with what the user sees here
        // (off the main thread: the widget binder call is not free)
        lifecycleScope.launch(Dispatchers.IO) {
            WesalWidgetProvider.refresh(this@MainActivity)
        }
        if (::adapter.isInitialized) {
            allRooms = rooms
            applyRoomFilter()
        }
        updateRoomsVisibility()
        if (store.isPhoneRegistered()) {
            b.tvMyPhoneCard.text = CryptoManager.formatPhonePretty(store.getMyPhoneE164())
        }
        renderFriendSuggestions(store.getFriendSuggestions())
    }

    /** Refresh group-avatar versions independently of room-list diffs so a stale or
     * initially-missed image is retried and changes propagate to every room row. */
    private fun refreshGroupAvatarCache(rooms: List<SavedRoom>) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!store.isPhoneRegistered() || groupAvatarRefreshInFlight || now - lastGroupAvatarRefreshAtMs < 60_000L) return
        val hashes = rooms.asSequence().filter { it.isGroup }.map { it.roomHash }.distinct().take(50).toList()
        if (hashes.isEmpty()) return
        groupAvatarRefreshInFlight = true
        lastGroupAvatarRefreshAtMs = now
        lifecycleScope.launch {
            try {
                when (val result = SupabaseApi.getGroupAvatars(
                    store.getMyPhoneHash(), store.getAuthTokenHash(), store.getOrCreateDeviceId(), hashes
                )) {
                    is ApiResult.Success -> {
                        var changed = false
                        for (info in result.data) {
                            val key = "g:" + info.roomHash
                            val old = store.getAvatarEntry(key)
                            if (old == null || old.first != info.avatarVer) {
                                store.putAvatarEntry(key, info.avatarVer, info.avatarB64)
                                changed = true
                            }
                        }
                        if (changed && ::adapter.isInitialized) applyRoomFilter()
                    }
                    is ApiResult.Error -> lastGroupAvatarRefreshAtMs = 0L
                }
            } finally {
                groupAvatarRefreshInFlight = false
            }
        }
    }

    private fun stopAllLoops() {
        homePollJob?.cancel()
        pairPollJob?.cancel()
        radarAnimJob?.cancel()
    }

    private fun updateHeaderMeta() {
        val name = store.getDisplayName()
        b.tvGreeting.text = if (name.isNotBlank()) "أهلاً، $name" else ""
        b.tvBgStatus.text = when {
            !store.isLiveBgEnabled() -> "الإشعارات: متوقفة"
            !PushManager.isAvailable(this) -> "الإشعارات تعمل، لكن قد تتأخر عند إغلاق التطبيق — إعداد Push غير مضاف"
            else -> "الإشعارات الفورية: مفعّلة"
        }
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
                b.tvRadarIcon.text = "ربط"
                b.tvRadarTitle.text = "تم العثور على ${hb.hostName}!"
                b.tvRadarDesc.text = "في انتظار ${hb.hostName} يضغط «قبول» على جهازه لتبدأ المحادثة مباشرة"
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
                b.btnApproveKnock.text = "قبول وبدء المحادثة"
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
                    displayCode = "ربط تلقائي",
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
                WesalApp.refreshDelivery(this)
                Toast.makeText(this, "تم الاتصال بـ ${hb.hostName} بنجاح", Toast.LENGTH_SHORT).show()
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
                b.tvRadarIcon.text = "×"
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
            b.tvRadarIcon.text = "PIN"
            b.tvRadarTitle.text = "في انتظار إدخال الرقم..."
            b.tvRadarDesc.text = "على الجهاز التاني اضغط «4 أرقام» واكتب $pin — وهيتوصلوا فوراً!"
        } else {
            b.activePinBanner.visibility = View.GONE
            b.tvRadarIcon.text = "…"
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
                text = h.hostName
                textSize = 15f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btn = MaterialButton(this).apply {
                text = "انضمام"
                textSize = 13f
                minHeight = dp(48)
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
        b.btnApproveKnock.text = "جارٍ التشفير والربط..."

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
                        displayCode = "ربط تلقائي",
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
                    WesalApp.refreshDelivery(this@MainActivity)
                    Toast.makeText(this@MainActivity, "تم الربط مع ${knock.guestName} بنجاح", Toast.LENGTH_SHORT).show()
                    openChat(saved.roomHash)
                }
                is ApiResult.Error -> {
                    isApproving = false
                    b.btnApproveKnock.isEnabled = true
                    b.btnRejectKnock.isEnabled = true
                    b.btnApproveKnock.text = "قبول وبدء المحادثة"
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
                        WesalApp.refreshDelivery(this@MainActivity)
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

    /**
     * The safety net of the home screen.
     *
     * The list is normally refreshed the moment something moves (the
     * signal), so this loop only has to catch what the signal missed.
     * It is only a safety net for missed events: the normal fast-mode
     * interval is 12 seconds, while balanced and saver modes wait longer.
     * Data-saver settings extend those intervals further.
     */
    private fun startHomePolling() {
        homePollJob?.cancel()
        homePollJob = lifecycleScope.launch {
            while (isActive && !isInPairMode) {
                try {
                    // Discovers brand-new phone DMs/friends even when the list
                    // is still empty, and refreshes previews/unread counts.
                    DeliveryCoordinator.deliverNow(this@MainActivity, store)
                    syncRemovedFriends()
                    refreshRoomsUi()
                    refreshStatuses()
                    // Away replies are inserted by the server itself now.
                } catch (_: Throwable) {
                }
                // Data saver also slows the home poll down.
                delay(DeliveryPolicy.homeIntervalMs(store.isDataSaver(), store.getSyncSpeed()))
            }
        }
    }

    // --- The preferences of the account ---
    private var pushingAccountSettings = false

    /** Saves the preferences of this phone in the account. */
    private fun pushAccountSettings() {
        if (pushingAccountSettings) return
        if (!store.isPhoneRegistered()) return
        pushingAccountSettings = true
        lifecycleScope.launch {
            try {
                SupabaseApi.setAccountSettings(
                    store.getMyPhoneHash(),
                    store.getAuthTokenHash(),
                    AccountSettings.collect(store)
                )
            } catch (_: Throwable) {
                // Offline: the next change (or the next start) tries
                // again.
            } finally {
                pushingAccountSettings = false
            }
        }
    }

    /** Takes the preferences of the account and applies them here. */
    private fun pullAccountSettings() {
        if (!store.isPhoneRegistered()) return
        lifecycleScope.launch {
            when (val res = SupabaseApi.getAccountSettings(store.getMyPhoneHash(), store.getAuthTokenHash())) {
                is ApiResult.Success -> {
                    val changed = AccountSettings.apply(store, res.data)
                    // The look of the app may have changed (the dark
                    // mode), so the screen is rebuilt — but only for
                    // that, so the app never restarts itself in a loop.
                    if (changed.contains(AccountSettings.KEY_DARK_MODE)) {
                        recreate()
                    }
                }
                is ApiResult.Error -> Unit
            }
        }
    }

    /**
     * The friends that were removed on another device of mine: they
     * stay out of every list here as well.
     */
    private var lastRemovedSyncAtMs = 0L

    private fun syncRemovedFriends() {
        if (!store.isPhoneRegistered()) return
        val now = System.currentTimeMillis()
        // Once every two minutes is enough: the removal is rare, and
        // the list of the friends is not on the hot path.
        if (now - lastRemovedSyncAtMs < 120_000L) return
        lastRemovedSyncAtMs = now
        lifecycleScope.launch {
            when (val res = SupabaseApi.listRemovedFriends(store.getMyPhoneHash(), store.getAuthTokenHash())) {
                is ApiResult.Success -> {
                    var changed = false
                    for (hash in res.data) {
                        if (!store.isRemovedFriend(hash)) {
                            store.addRemovedFriend(hash)
                            changed = true
                        }
                    }
                    if (changed) refreshRoomsUi()
                }
                is ApiResult.Error -> Unit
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
                    "تمت أرشفة «${room.effectiveTitle()}»",
                    com.google.android.material.snackbar.Snackbar.LENGTH_LONG
                ).setAction("تراجع") {
                    store.updateRoom(room.roomHash) { it.copy(archived = false) }
                    lastRoomsUiSnapshot = null
                    refreshRoomsUi()
                }
                archiveSnackbar?.show()
            } else {
                Toast.makeText(this, "عادت إلى قائمة المحادثات", Toast.LENGTH_SHORT).show()
            }
        }
        // Archiving folds the paper away first («الطي» fold-lite);
        // unarchiving stays instant. Bursts (<500 ms apart) skip the
        // fold so successive archives don't shake the list.
        if (nowArchived && ::adapter.isInitialized) {
            val nowMs = System.currentTimeMillis()
            val pos = adapter.currentList.indexOfFirst { it.roomHash == room.roomHash }
            val adapterPosition = pos + if (searchHeaderAtBottom) 0 else 1
            val rowView = if (pos >= 0) {
                b.rvRooms.findViewHolderForAdapterPosition(adapterPosition)?.itemView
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

    /**
     * 📥 Arches EVERY conversation at once.
     *
     * Nothing is deleted: the conversations move to the archived list,
     * and the screen goes back to the normal (not archived) list so the
     * user is not left staring at an empty screen wondering what
     * happened.
     */
    private fun archiveAllChats(count: Int) {
        val rooms = store.getRooms().filter { !it.archived }
        if (rooms.isEmpty()) {
            Toast.makeText(this, "كل المحادثات مؤرشفة بالفعل", Toast.LENGTH_SHORT).show()
            return
        }
        for (r in rooms) {
            store.updateRoom(r.roomHash) { it.copy(archived = true) }
        }
        // The list mode goes back to the normal conversations: after a
        // bulk archive the archived view would be the only thing on
        // screen, and that is not what "archive" meant.
        showingArchivedRooms = false
        lastRoomsUiSnapshot = null
        refreshRoomsUi()
        archiveSnackbar?.dismiss()
        archiveSnackbar = com.google.android.material.snackbar.Snackbar.make(
            b.rvRooms,
            "تمت أرشفة $count محادثة",
            com.google.android.material.snackbar.Snackbar.LENGTH_LONG
        ).setAction("تراجع") {
            for (r in rooms) {
                store.updateRoom(r.roomHash) { it.copy(archived = false) }
            }
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
        }
        archiveSnackbar?.show()
    }

    private fun showRoomOptionsDialog(room: SavedRoom) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (!room.isGroup && room.partnerPhoneHash.isNotBlank()) {
            val custom = store.getCustomName(room.partnerPhoneHash)
            actions += "تسمية الصديق" to { promptRenameFriend(room, custom) }
            actions += "إخفاء المحادثة والصديق" to {
                store.setHiddenContact(room.partnerPhoneHash, true)
                applyRoomFilter()
                Toast.makeText(this, "تم إخفاؤها — ستجدها ضمن قائمة الأصدقاء المخفيين", Toast.LENGTH_LONG).show()
            }
            appendLockAndPinActions(room, actions)
            actions += "معلومات التشفير" to { showAutoPairedInfoDialog(room) }
            actions += (if (room.archived) "إلغاء أرشفة المحادثة" else "أرشفة المحادثة") to { toggleArchiveRoom(room) }
            actions += "مغادرة وحذف المحادثة" to { confirmLeaveRoom(room) }
        } else if (room.isAutoPaired()) {
            appendLockAndPinActions(room, actions)
            actions += "معلومات التشفير" to { showAutoPairedInfoDialog(room) }
            actions += (if (room.archived) "إلغاء أرشفة المحادثة" else "أرشفة المحادثة") to { toggleArchiveRoom(room) }
            actions += "مغادرة وحذف المحادثة" to { confirmLeaveRoom(room) }
        } else {
            appendLockAndPinActions(room, actions)
            actions += "عرض أو نسخ كود المحادثة" to { showLegacyShareDialog(room) }
            actions += "مشاركة الدعوة" to { shareInvite(room) }
            actions += (if (room.archived) "إلغاء أرشفة المحادثة" else "أرشفة المحادثة") to { toggleArchiveRoom(room) }
            actions += "مغادرة وحذف المحادثة" to { confirmLeaveRoom(room) }
        }
        showRoomActionSheet(room.effectiveTitle(), actions)
    }

    private fun appendLockAndPinActions(room: SavedRoom, actions: MutableList<Pair<String, () -> Unit>>) {
        actions += (if (store.isChatLocked(room.roomHash)) "فك قفل المحادثة" else "قفل المحادثة برمز سري") to {
            if (store.isChatLocked(room.roomHash)) {
                ChatLockManager.unlockChat(this, store, room.roomHash) {
                    store.setChatLocked(room.roomHash, false)
                    applyRoomFilter()
                    Toast.makeText(this, "تم فتح قفل المحادثة", Toast.LENGTH_SHORT).show()
                }
            } else {
                ChatLockManager.lockChat(this, store, room.roomHash) {
                    applyRoomFilter()
                    Toast.makeText(this, "تم قفل المحادثة", Toast.LENGTH_SHORT).show()
                }
            }
        }
        actions += (if (store.isChatPinned(room.roomHash)) "إلغاء تثبيت المحادثة" else "تثبيت المحادثة") to {
            val pinned = !store.isChatPinned(room.roomHash)
            store.setChatPinned(room.roomHash, pinned)
            applyRoomFilter()
            Toast.makeText(this, if (pinned) "تم تثبيت المحادثة" else "تم إلغاء تثبيت المحادثة", Toast.LENGTH_SHORT).show()
        }
    }

    /** Colored, separated action cards keep a long-press menu legible on every theme. */
    private fun showRoomActionSheet(title: String, actions: List<Pair<String, () -> Unit>>) {
        val dialog = BottomSheetDialog(this)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val surfaceColor = ContextCompat.getColor(this, R.color.bg_surface)
        val elevatedColor = ContextCompat.getColor(this, R.color.bg_surface_elevated)
        val dividerColor = ContextCompat.getColor(this, R.color.divider)
        val dangerColor = ContextCompat.getColor(this, R.color.status_danger)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(24))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(surfaceColor)
                cornerRadii = floatArrayOf(dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), dp(24).toFloat(), 0f, 0f, 0f, 0f)
                setStroke(dp(1), dividerColor)
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(12))
        }
        header.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        header.addView(TextView(this).apply {
            text = "اختار الإجراء المناسب للمحادثة"
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
            setPadding(0, dp(3), 0, 0)
        })
        panel.addView(header)
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        actions.forEachIndexed { index, (label, action) ->
            if (index > 0) {
                list.addView(View(this).apply {
                    setBackgroundColor(dividerColor)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        setMargins(dp(12), dp(1), dp(12), dp(7))
                    }
                })
            }
            val danger = label.startsWith("مغادرة")
            val card = com.google.android.material.card.MaterialCardView(this).apply {
                radius = dp(15).toFloat()
                cardElevation = dp(2).toFloat()
                strokeWidth = dp(1)
                strokeColor = if (danger) dangerColor else dividerColor
                setCardBackgroundColor(if (danger) surfaceColor else elevatedColor)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54)).apply {
                    setMargins(0, 0, 0, dp(5))
                }
            }
            val text = TextView(this).apply {
                this.text = label
                gravity = Gravity.CENTER_VERTICAL
                textSize = 14.5f
                setTextColor(if (danger) dangerColor else ContextCompat.getColor(this@MainActivity, R.color.text_primary))
                setPadding(dp(16), 0, dp(16), 0)
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            card.addView(text)
            Motion.pressable(card)
            card.setOnClickListener {
                dialog.dismiss()
                action()
            }
            list.addView(card)
        }
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(440)))
        dialog.setContentView(panel)
        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
            dialog.behavior.skipCollapsed = true
            dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
            Motion.enterScreen(panel)
        }
        dialog.show()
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
            .setTitle("تسمية «${room.effectiveTitle()}»")
            .setView(container)
            .setPositiveButton("حفظ") { _, _ ->
                store.setCustomName(room.partnerPhoneHash, input.text?.toString()?.trim().orEmpty())
                applyRoomFilter()
                Toast.makeText(this, "تم", Toast.LENGTH_SHORT).show()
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
            .setTitle("محادثة مربوطة تلقائياً")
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
            Toast.makeText(this, "تم نسخ الرمز", Toast.LENGTH_SHORT).show()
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
                    WesalApp.refreshDelivery(this@MainActivity)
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
        // The phonebook was already matched before (the user did this
        // already): asking again is the noise the user complained about.
        if (store.getLastContactsSyncMs() > 0L) return
        MaterialAlertDialogBuilder(this)
            .setTitle("ابحث عن أصدقائك")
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
                                if (fresh > 0) "لقينا $fresh من أصدقائك على وصال" else "لسه مفيش أصدقاء جدد من جهات اتصالك",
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
            it.user.phoneHash !in existing && !it.user.blockedMe && it.user.identityPubSpki.isNotBlank() &&
                // A friend that was removed for good is not suggested
                // any more.
                !store.isRemovedFriend(it.user.phoneHash)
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
            view.isFocusable = true
            view.contentDescription = "فتح محادثة مع ${match.localContactName.ifBlank { match.user.displayName }}, ${CryptoManager.formatPhonePretty(match.user.phoneDisplay)}"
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
            updateStatusBadge()
            return
        }
        lifecycleScope.launch {
            val refreshed = StatusRepository.refresh(store)
            // Cache any changed status-owner avatars (versioned, tiny)
            val staleOwners = refreshed.posts.filter { post ->
                post.ownerAvatarVer > 0L &&
                    post.ownerAvatarVer > (store.getAvatarEntry(post.ownerHash)?.first ?: 0L)
            }.map { it.ownerHash }.distinct()
            if (staleOwners.isNotEmpty()) {
                val av = SupabaseApi.getAvatars(store.getMyPhoneHash(), store.getAuthTokenHash(), staleOwners)
                if (av is ApiResult.Success) {
                    for (info in av.data) store.putAvatarEntry(info.phoneHash, info.avatarVer, info.avatarB64)
                }
            }
            statusOwners = refreshed.owners
            StatusRepository.owners = refreshed.owners
            updateStatusBadge()
        }
    }

    /**
     * The little red number on the «الحالة» tab: how many friends have
     * a status you have not watched yet.
     */
    private fun updateStatusBadge() {
        if (!::b.isInitialized) return
        val unseen = StatusFeed.unseenCount(
            myHash = store.getMyPhoneHash(),
            owners = statusOwners,
            isSeen = { ownerHash, newestId ->
                val seenThrough = store.statusSeenThroughId(ownerHash)
                seenThrough > 0L && newestId > 0L && newestId <= seenThrough
            }
        )
        if (unseen > 0) {
            b.bottomNav.tvStatusBadge.text = if (unseen > 99) "99+" else unseen.toString()
            b.bottomNav.tvStatusBadge.visibility = View.VISIBLE
        } else {
            b.bottomNav.tvStatusBadge.visibility = View.GONE
        }
        BottomNav.syncStatusBadgeAccessibility(b.bottomNav)
    }

    /** My past statuses (kept locally after they expire from the server). */
    private fun showCreateGroupSheet() {
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل برقم الهاتف أولاً", Toast.LENGTH_SHORT).show()
            return
        }
        val candidates = groupCandidates()
        if (candidates.isEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle("أضف صديقًا إلى وصال")
                .setMessage("اختار صديقًا واحدًا على الأقل لإنشاء مجموعة. افتح جهات الاتصال وحدّث القائمة الأول.")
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
        fun updateSelectedCount() {
            sb.tvGroupSelectedCount.text = "تم اختيار ${selected.size} من ${candidates.size}"
        }
        updateSelectedCount()
        for (user in candidates) {
            val view = layoutInflater.inflate(R.layout.item_group_member, sb.groupMembersList, false)
            val cb = view.findViewById<CheckBox>(R.id.cbMember)
            val name = user.displayName.ifBlank { CryptoManager.formatPhonePretty(user.phoneDisplay) }
            cb.contentDescription = "اختيار $name"
            view.findViewById<TextView>(R.id.tvMemberName).text = name
            view.findViewById<TextView>(R.id.tvMemberPhone).text = CryptoManager.formatPhonePretty(user.phoneDisplay)
            val avatar = view.findViewById<TextView>(R.id.tvMemberAvatar)
            avatar.text = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
            UiKit.avatarGradient(avatar, user.phoneHash)
            view.setOnClickListener {
                cb.isChecked = !cb.isChecked
                if (cb.isChecked) selected.add(user.phoneHash) else selected.remove(user.phoneHash)
                updateSelectedCount()
            }
            cb.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(user.phoneHash) else selected.remove(user.phoneHash)
                updateSelectedCount()
            }
            sb.groupMembersList.addView(view)
        }
        sb.btnCreateGroup.setOnClickListener {
            val groupName = sb.etGroupName.text?.toString()?.trim().orEmpty()
            if (groupName.length < 2) {
                sb.etGroupName.error = "اكتب اسم المجموعة"
                return@setOnClickListener
            }
            if (selected.isEmpty()) {
                sb.tvGroupError.text = "اختار صديقًا واحدًا على الأقل من القائمة"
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
        // Starting a new chat must never take the app down.
        try {
            showAddFriendSheetSafe()
        } catch (_: Throwable) {
            Toast.makeText(this, "مقدرناش نفتح شاشة المحادثة الجديدة", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddFriendSheetSafe() {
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
                    sb.tvFriendPreview.text = "لسه الرقم مش كامل — كمّل كتابته"
                    sb.tvFriendPreview.setTextColor(ContextCompat.getColor(this, R.color.status_warn_text))
                    sb.btnStartDm.isEnabled = false
                } else {
                    sb.tvFriendPreview.text = "الرقم جاهز: ${CryptoManager.formatPhonePretty(e164)}"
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

        // No loading spinner here: the button itself says what is
        // happening (the user asked for the circular bar to go).
        val startLabel = sb.btnStartDm.text?.toString().orEmpty()
        sb.btnStartDm.text = "جارٍ البحث…"
        sb.btnStartDm.isEnabled = false
        sb.tvFriendError.visibility = View.GONE

        lifecycleScope.launch {
            val res = SupabaseApi.lookupPhone(myPhoneHash, authTokenHash, targetPhoneHash)
            withContext(Dispatchers.Main) {
                sb.btnStartDm.text = startLabel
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
                            view.isFocusable = true
                            view.contentDescription = "فتح محادثة مع ${match.localContactName.ifBlank { match.user.displayName }}, ${CryptoManager.formatPhonePretty(match.user.phoneDisplay)}"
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
            .setTitle("نسخة احتياطية مشفرة")
            .setMessage("هنعمل ملف فيه محادثاتك وإعداداتك مشفر بكلمة السر دي. من غيرها محدش — ولا حتى احنا — يقدر يفتحه. لو نسيتها النسخة مش هتتفتح.")
            .setView(box)
            .setPositiveButton("تصدير") { _, _ ->
                val p1 = pass.text?.toString().orEmpty()
                val p2 = confirm.text?.toString().orEmpty()
                when {
                    p1.length < 6 -> Toast.makeText(this, "كلمة السر قصيرة — ٦ حروف على الأقل", Toast.LENGTH_LONG).show()
                    p1 != p2 -> Toast.makeText(this, "كلمتين السر مش زي بعض", Toast.LENGTH_LONG).show()
                    else -> {
                        Toast.makeText(this, "جارٍ تشفير النسخة…", Toast.LENGTH_SHORT).show()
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
        val hadRegisteredAccount = store.isPhoneRegistered()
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
            .setTitle("استعادة نسخة احتياطية")
            .setMessage("المحادثات اللي في النسخة هتندمج مع اللي عندك (النسخة تكسب عند التعارض)، والباقي زي ما هو.")
            .setView(box)
            .setPositiveButton("استعادة") { _, _ ->
                val pw = pass.text?.toString().orEmpty()
                if (pw.isBlank()) return@setPositiveButton
                Toast.makeText(this, "جارٍ فك التشفير والاستعادة…", Toast.LENGTH_SHORT).show()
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
                        if (!hadRegisteredAccount && store.isPhoneRegistered()) {
                            isInPairMode = false
                            updateActiveView()
                            WesalApp.refreshDelivery(this@MainActivity)
                            lifecycleScope.launch { pollPhoneDmsOnce() }
                        } else {
                            refreshRoomsUi()
                            updateHeaderMeta()
                        }
                        Toast.makeText(
                            this@MainActivity,
                            "تمت الاستعادة: ${result.rooms} محادثة و${result.caches} سجل رسائل محلي",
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
            promptNewAppLockPin("تفعيل قفل التطبيق", onChanged)
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("قفل التطبيق")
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

    /**
     * The chat lock: its own key, its own door. It is NOT the app lock
     * — the user asked for it to be independent of it.
     */
    private fun showChatLockDialog(onChanged: () -> Unit) {
        if (!store.isChatLockCredentialSet()) {
            ChatLockManager.askKind(
                activity = this,
                title = "قفل المحادثات",
                onPin = {
                    ChatLockManager.askNewPin(this, store, "رقم قفل المحادثات") { onChanged() }
                },
                onPattern = {
                    ChatLockManager.askNewPattern(this, store) { onChanged() }
                }
            )
            return
        }
        val lockedChats = store.getLockedChats().size
        MaterialAlertDialogBuilder(this)
            .setTitle("قفل المحادثات")
            .setItems(arrayOf("تغيير المفتاح", "فك قفل كل المحادثات", "حذف المفتاح")) { _, which ->
                when (which) {
                    0 -> ChatLockManager.askKey(
                        activity = this,
                        store = store,
                        title = "تأكيد المفتاح الحالي",
                        message = "اكتب المفتاح الحالي عشان نقدر نغيره.",
                        onOk = {
                            ChatLockManager.askKind(
                                activity = this,
                                title = "اختر المفتاح الجديد",
                                onPin = {
                                    ChatLockManager.askNewPin(this, store, "رقم قفل المحادثات الجديد") { onChanged() }
                                },
                                onPattern = {
                                    ChatLockManager.askNewPattern(this, store) { onChanged() }
                                }
                            )
                        }
                    )
                    1 -> {
                        // Every locked chat is opened with the key.
                        ChatLockManager.askKey(
                            activity = this,
                            store = store,
                            title = "فك قفل كل المحادثات",
                            message = "اكتب المفتاح بتاعك عشان نفتح كل المحادثات المقفولة.",
                            onOk = {
                                for (hash in store.getLockedChats()) {
                                    store.setChatLocked(hash, false)
                                    store.unlockedSessionChats.add(hash)
                                }
                                applyRoomFilter()
                                Toast.makeText(this, "تم فتح كل المحادثات المقفولة", Toast.LENGTH_SHORT).show()
                                onChanged()
                            }
                        )
                    }
                    2 -> {
                        ChatLockManager.askKey(
                            activity = this,
                            store = store,
                            title = "تأكيد المفتاح",
                            message = "اكتب المفتاح بتاعك عشان نحذفه.",
                            onOk = {
                                store.clearChatLockCredential()
                                for (hash in store.getLockedChats()) {
                                    store.setChatLocked(hash, false)
                                }
                                applyRoomFilter()
                                Toast.makeText(this, "اتمسح مفتاح قفل المحادثات", Toast.LENGTH_SHORT).show()
                                onChanged()
                            }
                        )
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun promptCurrentAppLockPin(onOk: () -> Unit) {
        val input = EditText(this).apply {
            hint = "كلمة مرور القفل الحالية"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            maxLines = 1
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("أكّد كلمة مرور القفل الحالية")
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
            hint = "كلمة مرور قوية (8 أحرف على الأقل)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            maxLines = 1
        }
        val confirmInput = EditText(this).apply {
            hint = "أعد كتابة كلمة المرور"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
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
                    !AppLockCredential.isStrongEnough(pin) ->
                        Toast.makeText(this, "استخدم كلمة مرور من 8 إلى 64 حرفًا/رمزًا، أو عبارة مرور من 14 حرفًا فأكثر", Toast.LENGTH_LONG).show()
                    pin != confirm ->
                        Toast.makeText(this, "كلمتا المرور غير متطابقتين", Toast.LENGTH_SHORT).show()
                    else -> {
                        store.setAppLockPin(pin)
                        WesalApp.appLocked = false
                        onChanged()
                        Toast.makeText(this, "تم تفعيل قفل التطبيق — سيُقفل بعد 45 ثانية خارج التطبيق", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** Bell badge = pending incoming friend requests. */
    /** The friend requests that are still waiting (they are part of the badge). */
    private var pendingFriendRequests = 0

    private fun updateBellBadge() {
        if (!::b.isInitialized) return
        val myHash = store.getMyPhoneHash()
        val auth = store.getAuthTokenHash()
        if (myHash.isBlank() || auth.isBlank()) {
            refreshBellBadgeLocal()
            return
        }
        lifecycleScope.launch {
            pendingFriendRequests = when (val r = SupabaseApi.listFriendRequests(myHash, auth)) {
                is ApiResult.Success -> r.data.size
                is ApiResult.Error -> pendingFriendRequests
            }
            refreshBellBadgeLocal()
        }
    }

    /**
     * The badge without touching the network: the unread messages are
     * already known locally.
     */
    private fun refreshBellBadgeLocal() {
        if (!::b.isInitialized) return
        setBellBadge(HomeRooms.inAppBadgeCount(store.getRooms(), pendingFriendRequests))
    }

    /** The small red number on the bell (or nothing at all). */
    private fun setBellBadge(count: Int) {
        if (!::b.isInitialized) return
        if (count > 0) {
            val label = if (count > 99) "99+" else count.toString()
            if (b.tvBellBadge.text.toString() != label) {
                b.tvBellBadge.text = label
                Motion.pop(b.tvBellBadge)
            }
            b.tvBellBadge.visibility = View.VISIBLE
        } else {
            b.tvBellBadge.visibility = View.GONE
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
            text = "ملفاتك تُشفّر على جهازك قبل الرفع وتُخزّن على وصال (Supabase)، لا على Google Drive. يفك المستلم تشفير الملف على جهازه."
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
                minHeight = dp(48)
                tag = mb
                isChecked = selectedMb == mb
                setOnClickListener { selectedMb = mb }
            }
            group.addView(rb)
        }
        root.addView(group)
        val wifi = com.google.android.material.materialswitch.MaterialSwitch(ctx).apply {
            text = "الرفع عبر Wi-Fi فقط"
            minHeight = dp(48)
            isChecked = store.isFileWifiOnly()
        }
        root.addView(wifi)
        Motion.pressAll(root)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("إعدادات الملفات")
            .setView(root)
            .setPositiveButton("حفظ") { _, _ ->
                store.setFileMaxMb(selectedMb)
                store.setFileWifiOnly(wifi.isChecked)
                Toast.makeText(ctx, "تم حفظ إعدادات الملفات (الحد: $selectedMb ميغابايت)", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showSettingsSheet() {
        val dialog = BottomSheetDialog(this)
        val sb = SheetSettingsBinding.inflate(layoutInflater)
        dialog.setContentView(sb.root)
        Motion.pressAll(sb.root)

        // The six sections of the sheet. They are SIBLINGS: exactly one
        // panel is open at a time, so nothing is buried in one long
        // list and nothing is nested inside anything else.
        val tabPanels = listOf(
            sb.tabAccount to sb.sectionAccount,
            sb.tabAppearance to sb.sectionAppearance,
            sb.tabNotifications to sb.sectionNotifications,
            sb.tabChat to sb.sectionChat,
            sb.tabPrivacy to sb.sectionPrivacy,
            sb.tabTools to sb.sectionTools
        )
        fun showSection(tabId: Int) {
            val target = tabPanels.firstOrNull { it.first.id == tabId } ?: return
            // The chosen tab first, so the strip never ends up with no
            // tab marked at all.
            target.first.isChecked = true
            for ((tab, panel) in tabPanels) {
                val on = tab.id == tabId
                panel.visibility = if (on) View.VISIBLE else View.GONE
                if (!on && tab.isChecked) tab.isChecked = false
            }
        }
        for ((tab, _) in tabPanels) {
            tab.setOnClickListener { showSection(tab.id) }
        }
        showSection(sb.tabAccount.id)

        val isPhoneReg = store.isPhoneRegistered()
        val myPhoneE164 = store.getMyPhoneE164()
        val myPhoneDisplay = CryptoManager.formatPhonePretty(myPhoneE164)
        sb.phoneBadgeBox.visibility = if (isPhoneReg) View.VISIBLE else View.GONE
        sb.tvSettingsPhone.text = myPhoneDisplay
        sb.btnCopyMyPhone.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Phone", myPhoneE164))
            Toast.makeText(this, "تم نسخ رقم الهاتف", Toast.LENGTH_SHORT).show()
        }
        sb.btnLogoutPhone.visibility = if (isPhoneReg) View.VISIBLE else View.GONE
        sb.btnLogoutPhone.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("تغيير رقم الهاتف؟")
                .setMessage("سيتم مسح حسابك الحالي ومحادثاتك المرسلة برقم الهاتف. يمكنك تسجيل رقم جديد بعد ذلك.")
                .setPositiveButton("تغيير الرقم") { _, _ ->
                    lifecycleScope.launch {
                        val pushRemoved = PushManager.unregister(this@MainActivity)
                        store.logoutPhoneAccount()
                        dialog.dismiss()
                        if (!pushRemoved) {
                            Toast.makeText(
                                this@MainActivity,
                                "تم تسجيل الخروج، لكن تعذر إلغاء تسجيل إشعارات الجهاز؛ سجّل الدخول بالإنترنت لتحديثه.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        recreate()
                    }
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        // The device check: one screen that answers every question the
        // acceptance list asks.
        sb.btnDeviceCheck.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, DiagnosticsActivity::class.java))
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
        sb.btnChangeAvatar.setOnClickListener { openAvatarPicker() }
        sb.imgSettingsAvatar.setOnClickListener { openAvatarPicker() }

        sb.etDisplayName.setText(store.getDisplayName())
        sb.btnNewChatFromSettings.setOnClickListener {
            dialog.dismiss()
            showAddFriendSheet()
        }
        // 📥 أرشفة كل المحادثات — one tap, but always with a
        // confirmation: it moves a lot of conversations at once.
        val archivableCount = store.getRooms().count { !it.archived }
        sb.btnArchiveAllChats.isEnabled = archivableCount > 0
        sb.tvArchiveAllHint.text = if (archivableCount > 0) {
            "$archivableCount محادثة هتروح لقائمة المؤرشفة — متنسحش، وبتقدر ترجّعها في أي وقت."
        } else {
            "كل محادثاتك مؤرشفة بالفعل"
        }
        sb.btnArchiveAllChats.setOnClickListener {
            val count = store.getRooms().count { !it.archived }
            if (count <= 0) {
                Toast.makeText(this, "كل المحادثات مؤرشفة بالفعل", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            MaterialAlertDialogBuilder(this)
                .setTitle("أرشفة كل المحادثات؟")
                .setMessage(
                    "$count محادثة هتروح لقائمة «المحادثات المؤرشفة».\n\n" +
                        "لن تُحذف الرسائل، ويمكنك استعادتها من زر «المحادثات المؤرشفة»."
                )
                .setPositiveButton("أرشفة الكل") { _, _ ->
                    archiveAllChats(count)
                    dialog.dismiss()
                }
                .setNegativeButton("إلغاء", null)
                .show()
        }
        // The sync speed: the user decides how eager the phone is.
        val syncSpeedLabel = DeliveryPolicy::speedLabel
        sb.tvSyncSpeed.text = DeliveryPolicy.speedHint(store.getSyncSpeed())
        sb.btnSyncSpeed.setOnClickListener {
            val options = listOf(
                DeliveryPolicy.Speed.FAST,
                DeliveryPolicy.Speed.BALANCED,
                DeliveryPolicy.Speed.SAVER
            )
            val current = store.getSyncSpeed()
            val labels = options.map { syncSpeedLabel(it) }.toTypedArray()
            val picked = MaterialAlertDialogBuilder(this)
                .setTitle("سرعة المزامنة")
                .setSingleChoiceItems(labels, options.indexOf(current)) { dialog, which ->
                    store.setSyncSpeed(options[which])
                    sb.tvSyncSpeed.text = syncSpeedLabel(options[which])
                    Toast.makeText(this, "سرعة المزامنة: ${labels[which]}", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
                .setNegativeButton("إلغاء", null)
                .show()
            picked
        }

        sb.swLiveBg.isChecked = store.isLiveBgEnabled()
        sb.swDarkMode.isChecked = store.isDarkMode()
        sb.swDarkMode.setOnCheckedChangeListener { _, checked ->
            if (checked == store.isDarkMode()) return@setOnCheckedChangeListener
            store.setDarkMode(checked)
            WesalApp.applySavedTheme(checked)
            dialog.dismiss()
            recreate()
        }

        // Privacy controls apply immediately (not only on Save)
        sb.swHideLastSeen.isChecked = store.isHideLastSeen()
        sb.swHideTyping.isChecked = store.isHideTyping()
        sb.swHideTyping.setOnCheckedChangeListener { _, checked ->
            store.setHideTyping(checked)
            Toast.makeText(this, if (checked) "تم إخفاء حالة الكتابة" else "تم إظهار «بيكتب الآن»", Toast.LENGTH_SHORT).show()
        }
        // Screen capture protection applies immediately (not only on Save).
        sb.swBlockScreenCapture.isChecked = store.isScreenCaptureBlocked()
        sb.swBlockScreenCapture.setOnCheckedChangeListener { _, checked ->
            store.setScreenCaptureBlocked(checked)
            Toast.makeText(
                this,
                if (checked) "المحادثات محمية من لقطات الشاشة" else "إمكانية تصوير المحادثات رجعت",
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
                                res is ApiResult.Success && checked -> "تم إخفاء آخر ظهورك وحالة الاتصال"
                                res is ApiResult.Success -> "تم إظهار آخر ظهورك"
                                else -> "اتحفظ على الجهاز وهيتطبق مع أول اتصال"
                            },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } else {
                Toast.makeText(this, if (checked) "تم إخفاء آخر ظهورك" else "تم إظهار آخر ظهورك", Toast.LENGTH_SHORT).show()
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
                if (checked) "حسابك خاص — يلزم قبول طلب الصداقة قبل المراسلة"
                else "حسابك عام — يمكن لأي شخص مراسلتك",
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
                if (checked) "وضع الشبح مفعّل — لن يراك إلا أصدقاؤك الحاليون"
                else "أصبحت ظاهرًا للجميع",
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
                val target = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(10) }
                    isClickable = true
                    isFocusable = true
                    contentDescription = acc.label
                    Motion.pressable(this)
                }
                val dot = View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(acc.primaryInt)
                    }
                    if (selected) {
                        scaleX = 1.22f
                        scaleY = 1.22f
                        elevation = dp(3).toFloat()
                    }
                }
                target.addView(dot)
                target.setOnClickListener {
                    store.setAccentKey(acc.key)
                    Toast.makeText(this@MainActivity, "تم تغيير اللون إلى ${acc.label}", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    recreate()
                }
                sb.accentRow.addView(target)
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
                if (checked) "تم تقليل الحركة" else "عادت الحركة إلى وضعها الكامل",
                Toast.LENGTH_SHORT
            ).show()
        }
        sb.swPressHaptics.isChecked = store.isPressHapticsEnabled()
        sb.swPressHaptics.setOnCheckedChangeListener { _, checked ->
            store.setPressHapticsEnabled(checked)
        }
        sb.swMoveUiMode.isChecked = LayoutMoveMode.isEnabled(this)
        sb.swMoveUiMode.setOnCheckedChangeListener { _, checked ->
            LayoutMoveMode.setEnabled(this, checked)
            Toast.makeText(
                this,
                if (checked) "وضع تحريك العناصر شغّال — اضغط مطولًا واسحب" else "تم إيقاف وضع تحريك العناصر",
                Toast.LENGTH_LONG
            ).show()
        }
        sb.btnResetUiPositions.setOnClickListener {
            LayoutMoveMode.resetAll(this)
            Toast.makeText(this, "عادت مواضع العناصر للوضع الافتراضي", Toast.LENGTH_SHORT).show()
        }
        sb.btnClearMood.setOnClickListener {
            store.clearMoodData()
            Toast.makeText(this, "تم مسح سجل الحالة المزاجية من الجهاز", Toast.LENGTH_SHORT).show()
        }
        // «ملخص اللي فاتك امبارح» — the local daily summary.
        sb.btnDigestEntry.setOnClickListener {
            startActivity(Intent(this, DigestActivity::class.java))
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
            dialog.dismiss()
        }
        sb.swDailyDigest.isChecked = store.isDailyDigestEnabled()
        sb.swDailyDigest.setOnCheckedChangeListener { _, checked ->
            store.setDailyDigestEnabled(checked)
            WesalApp.scheduleDailyDigest(this@MainActivity)
            lastRoomsUiSnapshot = null
            refreshRoomsUi()
            Toast.makeText(
                this,
                if (checked) "هيوصلك ملخص كل يوم في الوقت اللي تختاره"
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
            sb.btnDigestHour.text = "وقت الملخص: $label"
        }
        refreshDigestHourButton()
        sb.btnDigestHour.setOnClickListener {
            val labels = arrayOf("7:00 صباحًا", "9:00 صباحًا", "12:00 ظهرًا", "6:00 مساءً", "9:00 مساءً")
            val hours = intArrayOf(7, 9, 12, 18, 21)
            val picked = hours.indexOfFirst { it == store.getDigestHour() }
            MaterialAlertDialogBuilder(this)
                .setTitle("وقت الملخص")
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
                if (checked) "هيوصلك ملخص آخر ٧ أيام كل أسبوع"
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
            sb.btnDigestWeekday.text = "يوم الملخص الأسبوعي: $name"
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
                .setTitle("يوم الملخص الأسبوعي")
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
            Toast.makeText(this, "تم مسح الملخص المحفوظ من جهازك", Toast.LENGTH_SHORT).show()
        }
        sb.swAwayMode.isChecked = store.isAwayMode()
        sb.swAwayMode.setOnCheckedChangeListener { _, checked ->
            store.setAwayMode(checked)
            if (!checked) store.clearAllAwayReplied()
            syncAwayToServer(checked)
            Toast.makeText(
                this,
                if (checked) "وضع الغياب مفعّل على الخادم — سيظهر للمرسل أنك غير متصل مرة واحدة، حتى لو كان هاتفك مغلقًا" else "وضع الغياب اتقفل",
                Toast.LENGTH_LONG
            ).show()
        }
        sb.swDataSaver.isChecked = store.isDataSaver()
        sb.swDataSaver.setOnCheckedChangeListener { _, checked ->
            store.setDataSaver(checked)
            Toast.makeText(
                this,
                if (checked) "توفير البيانات مفعّل — استهلاك أقل للإنترنت وصور أخف" else "توفير البيانات اتقفل",
                Toast.LENGTH_SHORT
            ).show()
        }
        sb.btnFileSettings.setOnClickListener { showFileSettingsDialog() }
        // The exact format of a voice note — so the user can bring
        // their own recording.
        sb.btnVoiceFormat.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("صيغة الرسالة الصوتية")
                .setMessage(VoiceFormat.explain())
                .setPositiveButton("تمام", null)
                .show()
        }
        fun refreshAppLockButton() {
            sb.btnAppLock.text = if (store.isAppLockEnabled()) "قفل التطبيق: مفعّل — اضغط للإدارة" else "قفل التطبيق: غير مفعّل — اضغط للتفعيل"
        }
        refreshAppLockButton()
        sb.btnAppLock.setOnClickListener { showAppLockDialog { refreshAppLockButton() } }
        fun refreshChatLockButton() {
            sb.btnChatLock.text = when {
                !store.isChatLockCredentialSet() -> "قفل المحادثات: غير مفعّل — اضغط للتفعيل"
                store.getChatLockKind() == "pattern" -> "قفل المحادثات: رسمة — اضغط للإدارة"
                else -> "قفل المحادثات: رقم سري — اضغط للإدارة"
            }
        }
        refreshChatLockButton()
        sb.btnChatLock.setOnClickListener { showChatLockDialog { refreshChatLockButton() } }
        sb.btnPermissions.setOnClickListener { showPermissionsDialog() }
        fun refreshDayCycleButton() {
            sb.btnDayCycle.text = if (store.getDayCycleMode() == 1) {
                "إيقاع الورق: نهار دائم — اضغط للتغيير"
            } else {
                "إيقاع الورق: تلقائي (${PaperInk.partLabel(PaperInk.currentPart(store))}) — اضغط للتغيير"
            }
        }
        refreshDayCycleButton()
        sb.btnDayCycle.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("إيقاع الورق")
                .setMessage("ورق وصال بيتنفس مع اليوم: فجر كريمي، نهار دافئ، عصر نحاسي، وليل حبري. اختر الإيقاع التلقائي أو ثبّته على نهار دائم. (الوضع الليلي من مفتاح «الوضع الليلي» فوق.)")
                .setPositiveButton("تلقائي حسب الوقت") { _, _ ->
                    store.setDayCycleMode(0)
                    refreshDayCycleButton()
                    PaperInk.apply(this, store, b.root)
                }
                .setNegativeButton("نهار دائم") { _, _ ->
                    store.setDayCycleMode(1)
                    refreshDayCycleButton()
                    PaperInk.apply(this, store, b.root)
                }
                .setNeutralButton("إغلاق", null)
                .show()
        }
        fun groupPulseLabel(mode: Int): String = when (mode) {
            1 -> "النبض الجماعي في الجروبات: جهات اتصالي — اضغط للتغيير"
            2 -> "النبض الجماعي في الجروبات: لا أحد — اضغط للتغيير"
            else -> "النبض الجماعي في الجروبات: الكل — اضغط للتغيير"
        }
        fun refreshGroupPulseButton() {
            sb.btnGroupPulse.text = groupPulseLabel(store.getGroupPulseMode())
        }
        refreshGroupPulseButton()
        sb.btnGroupPulse.setOnClickListener {
            val labels = arrayOf(
                "الكل — أي عضو في المجموعة يرى الإحصائية",
                "جهات اتصالي — الأصدقاء المقبولون فقط",
                "لا أحد — إعداد متبادل؛ لن ترى حضور الآخرين ولن يروك"
            )
            MaterialAlertDialogBuilder(this)
                .setTitle("النبض الجماعي")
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
            val newBg = sb.swLiveBg.isChecked

            store.setDisplayName(newName)
            store.setLiveBgEnabled(newBg)

            if (newBg) requestNotifPermissionIfNeeded()
            WesalApp.refreshDelivery(this)
            updateHeaderMeta()
            dialog.dismiss()
            Toast.makeText(this, "تم حفظ الإعدادات", Toast.LENGTH_SHORT).show()
            updateActiveView()
        }
        dialog.show()
        // The sheet is now a strip of sections above one panel, so it
        // needs a real height: without this it would collapse to the
        // height of the tab strip alone.
        dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
            val lp = sheet.layoutParams
            lp.height = (resources.displayMetrics.heightPixels * 0.92f).toInt()
            sheet.layoutParams = lp
        }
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
                    val res = SupabaseApi.sendMessage(
                        room.roomHash, deviceId, s.clientMsgId, "text", enc,
                        phoneHash = store.getMyPhoneHash(), authTokenHash = store.getAuthTokenHash()
                    )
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
            // A friend that was removed for good does not come back.
            .filter { it.isGroup || it.partnerPhoneHash.isBlank() || !store.isRemovedFriend(it.partnerPhoneHash) }
            // Chats are private only; the groups live in their own screen.
            .let { HomeRooms.privateChats(it) }
            .map { room ->
                val custom = if (!room.isGroup) store.getCustomName(room.partnerPhoneHash) else ""
                if (custom.isNotBlank()) room.copy(partnerName = custom) else room
            }
        val filtered = if (q.isBlank()) visible else visible.filter {
            it.effectiveTitle().contains(q, ignoreCase = true) ||
                // The content of a locked chat is not searchable.
                (!store.isChatLocked(it.roomHash) && it.lastPreview.contains(q, ignoreCase = true)) ||
                it.partnerPhoneDisplay.contains(q)
        }
        // A pinned conversation stays at the top of the list.
        val pinned = store.getPinnedChats()
        val ordered = filtered.sortedByDescending { it.roomHash in pinned }
        adapter.submitList(ordered)
        filteredRoomsCount = ordered.size
        updateRoomsVisibility()
    }

    /** The list and the empty state always follow the real chat count. */
    private fun updateRoomsVisibility() {
        val showEmpty = filteredRoomsCount == 0
        b.emptyChatsBox.visibility = if (showEmpty) View.VISIBLE else View.GONE
        b.rvRooms.visibility = if (showEmpty) View.GONE else View.VISIBLE
        val searchingWithoutMatches = roomQuery.isNotBlank() && showEmpty
        b.tvEmptyHint.text = if (searchingWithoutMatches) {
            "مفيش محادثات مطابقة لـ «${roomQuery.trim()}». جرّب كلمة تانية أو امسح البحث."
        } else {
            "أي شخص معاه رقمك يقدر يبعتلك رسالة وهتوصلك فوراً وتبقوا أصدقاء — أو ابدأ محادثة من جهات الاتصال."
        }
        b.btnEmptyInvite.visibility = if (searchingWithoutMatches) View.GONE else View.VISIBLE
        b.btnEmptyContacts.visibility = if (searchingWithoutMatches) View.GONE else View.VISIBLE
    }

    private fun attachRoomsListAdapters() {
        val concat = androidx.recyclerview.widget.ConcatAdapter()
        if (searchHeaderAtBottom) {
            concat.addAdapter(adapter)
            concat.addAdapter(roomsSearchHeader)
        } else {
            concat.addAdapter(roomsSearchHeader)
            concat.addAdapter(adapter)
        }
        b.rvRooms.adapter = concat
    }

    /** The home shows the private chats; the statuses have their own tab. */
    private fun showChatsHome() {
        renderFriendSuggestions(store.getFriendSuggestions())
        lastRoomsUiSnapshot = null
        refreshRoomsUi()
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

        /** Asked by the bottom bar of the other screens. */
        const val EXTRA_OPEN_NEW_CHAT = "wesal_open_new_chat"
        private const val STATE_DID_AUTO_OPEN = "state_did_auto_open"
        private const val STATE_IN_PAIR_MODE = "state_in_pair_mode"
        private const val STATE_HOST_PIN = "state_host_pin"
    }
}
