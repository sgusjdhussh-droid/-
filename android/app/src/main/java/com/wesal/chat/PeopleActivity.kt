package com.wesal.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.wesal.chat.databinding.ActivityPeopleBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The people hub for friends, friend requests, hidden contacts, and device
 * contacts matched on Wesal. Phone-number lookup starts from the home screen;
 * this screen does not browse a public people directory.
 */
class PeopleActivity : AppCompatActivity() {

    private lateinit var b: ActivityPeopleBinding
    private lateinit var store: LocalStore
    private var navSection: String = "friends"

    /** In-screen Friends and Contacts tabs, used by tab selection and empty states. */
    private lateinit var tabs: List<Pair<TextView, View>>

    // ---- friends tab state ----
    private val peopleByHash = HashMap<String, PhoneUser>()
    private val friendsAdapter = PeopleAdapter(
        onAction = {},
        onChat = { row -> peopleByHash[row.id]?.let { openDm(it) } },
        onRowClick = { row -> peopleByHash[row.id]?.let { openDm(it) } },
        onRowLongClick = { row -> showFriendActions(row); true }
    )

    // ---- contacts tab state ----
    private var contactsLoaded = false
    private val contactsPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            syncContactsTab()
        } else {
            Toast.makeText(this, "لم يتم منح صلاحية قراءة جهات الاتصال", Toast.LENGTH_SHORT).show()
            updateContactsPermissionUi()
        }
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        return BottomNav.handleSwipe(this, event, navSection) || super.dispatchTouchEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val startTab = intent.getStringExtra(EXTRA_TAB)
        // Phone lookup opens the new-chat flow; Friends remains the active section.
        navSection = "friends"
        selectTab(if (startTab == TAB_CONTACTS) b.tabContactsPpl else b.tabFriendsPpl)
        BottomNav.wire(this, b.bottomNav, navSection)
        if (startTab == TAB_PHONE_LOOKUP || startTab == TAB_DISCOVER) b.root.post { openPhoneLookup() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The night mode comes from Settings and must be applied before
        // the views inflate.
        delegate.localNightMode =
            if (LocalStore(this).isDarkMode()) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setTheme(WesalTheme.themeRes(this))
        b = ActivityPeopleBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)
        store = LocalStore(this)
        WesalApp.guardWithLock(this)

        b.btnPeopleBack.setOnClickListener { finish() }

        tabs = listOf(
            b.tabFriendsPpl to b.friendsBox,
            b.tabContactsPpl to b.contactsBox
        )
        for ((tab, _) in tabs) {
            Motion.pressable(tab)
            tab.setOnClickListener {
                Motion.pop(tab)
                selectTab(tab)
            }
        }
        // Public people-directory browsing is intentionally removed. A user
        // must enter a phone number to start a direct conversation.
        Motion.pressable(b.tabPhoneLookupPpl)
        b.tabPhoneLookupPpl.setOnClickListener { openPhoneLookup() }
        Motion.pressable(b.btnHiddenPeople)
        Motion.pressable(b.btnGrantContacts)
        Motion.pressable(b.btnRefreshContactsPpl)
        Motion.pressable(b.btnContactsInvitePpl)

        // friends tab
        b.btnHiddenPeople.setOnClickListener { promptHiddenPeople() }
        b.rvPeople.layoutManager = LinearLayoutManager(this)
        b.rvPeople.adapter = friendsAdapter
        renderFriends()
        loadRequests()

        // contacts tab
        b.btnGrantContacts.setOnClickListener {
            contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
        b.btnRefreshContactsPpl.setOnClickListener {
            if (hasContactsPermission()) syncContactsTab()
            else contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
        b.btnContactsInvitePpl.setOnClickListener {
            val invite = CryptoManager.buildAppInviteMessage(store.getDisplayName(), store.getMyPhoneE164())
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

        val startTab = intent.getStringExtra(EXTRA_TAB)
        // Phone lookup opens the new-chat flow; Friends remains the active section.
        navSection = "friends"
        when (startTab) {
            TAB_CONTACTS -> selectTab(b.tabContactsPpl)
            else -> selectTab(b.tabFriendsPpl)
        }

        // The same bottom bar as the home screen: it is there the
        // moment the screen opens, so nothing is buried any more.
        BottomNav.wire(
            activity = this,
            nav = b.bottomNav,
            current = navSection
        )
        if (startTab == TAB_PHONE_LOOKUP || startTab == TAB_DISCOVER) {
            b.root.post { openPhoneLookup() }
        }
    }

    /** Launch the existing phone-lookup flow; no directory is fetched or displayed. */
    private fun openPhoneLookup() {
        if (!store.isPhoneRegistered()) {
            Toast.makeText(this, "سجّل رقم هاتفك من الشاشة الرئيسية أولاً", Toast.LENGTH_SHORT).show()
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
            return
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_NEW_CHAT, true)
        )
        finish()
    }

    /** The sheet that starts a new chat with a friend. */
    private fun showAddFriendSheet() {
        try {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_NEW_CHAT, true)
            startActivity(intent)
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        } catch (_: Throwable) {
            Toast.makeText(this, "تعذر فتح المحادثات الجديدة", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        renderFriends()
        if (contactsLoaded) updateContactsPermissionUi()
    }

    // ---------------- friends tab ----------------

    private fun renderFriends() {
        val rooms = store.getRooms()
            .filter {
                !it.isGroup && it.partnerPhoneHash.isNotBlank() &&
                    !store.isHiddenContact(it.partnerPhoneHash) &&
                    // A friend that was removed for good does not come
                    // back into the list.
                    !store.isRemovedFriend(it.partnerPhoneHash)
            }
            .sortedByDescending { maxOf(it.lastMessageAt, it.createdAt) }
        peopleByHash.clear()
        val rows = rooms.map { room ->
            peopleByHash[room.partnerPhoneHash] = PhoneUser(
                phoneHash = room.partnerPhoneHash,
                phoneDisplay = room.partnerPhoneDisplay,
                displayName = room.effectiveTitle(),
                about = room.partnerAbout,
                identityPubSpki = room.partnerPubSpki,
                isOnline = room.partnerOnline
            )
            PersonRow(
                id = room.partnerPhoneHash,
                title = store.getCustomName(room.partnerPhoneHash).ifBlank { room.effectiveTitle() },
                subtitle = when {
                    store.isChatLocked(room.roomHash) -> store.lockedChatPreview()
                    room.partnerOnline -> "متصل الآن"
                    room.lastPreview.isNotBlank() -> room.lastPreview
                    else -> room.partnerAbout
                },
                // The strength of the relationship: it rises with the
                // volume of the conversation.
                extra = relationshipLabel(room.roomHash),
                seed = room.partnerPhoneHash,
                avatarLetter = room.avatarLetter(),
                avatarB64 = store.getAvatarEntry(room.partnerPhoneHash)?.second.orEmpty(),
                actionLabel = null,
                // The whole row already opens the conversation; don't repeat that action as a button.
                chatLabel = null
            )
        }
        friendsAdapter.rows = rows
        UiKit.bindEmptyState(
            b.emptyFriends,
            R.drawable.ic_contacts,
            "لسه مفيش أصدقاء",
            "ابحث عن شخص بإدخال رقم هاتفه لبدء محادثة مباشرة.",
            "ابدأ برقم هاتف"
        ) { openPhoneLookup() }
        b.emptyFriends.root.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
    }

    /**
     * The strength of the relationship with this person — it rises with
     * the volume of the conversation.
     */
    private fun relationshipLabel(roomHash: String): String? {
        val cached = runCatching { store.loadCachedMessages(roomHash) }.getOrDefault(emptyList())
        if (cached.isEmpty()) return null
        val result = RelationshipScore.compute(
            cached.map {
                RelationshipScore.Message(
                    mine = it.senderDeviceId == store.getOrCreateDeviceId(),
                    at = it.createdAtMs
                )
            },
            System.currentTimeMillis()
        )
        return "${result.score}% — ${result.label()}"
    }

    private fun loadRequests() {
        if (!store.isPhoneRegistered()) return
        lifecycleScope.launch {
            val res = SupabaseApi.listFriendRequests(store.getMyPhoneHash(), store.getAuthTokenHash())
            if (res !is ApiResult.Success || res.data.isEmpty()) {
                b.requestsBox.visibility = View.GONE
                return@launch
            }
            b.requestsBox.visibility = View.VISIBLE
            b.requestsList.removeAllViews()
            for (req in res.data) {
                val cachedVer = store.getAvatarEntry(req.phoneHash)?.first ?: -1L
                if (req.avatarB64.isNotBlank() && req.avatarVer >= cachedVer) {
                    store.putAvatarEntry(req.phoneHash, req.avatarVer, req.avatarB64)
                }
                b.requestsList.addView(buildRequestRow(req))
            }
        }
    }

    private fun buildRequestRow(req: FriendRequestUser): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }
        val avatar = TextView(this).apply {
            text = req.displayName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
            textSize = 18f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = android.view.Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundResource(R.drawable.bg_avatar_circle)
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        }
        UiKit.avatarGradient(avatar, req.phoneHash)
        store.avatarBitmap(req.phoneHash)?.let { bmp ->
            avatar.text = ""
            avatar.background = android.graphics.drawable.BitmapDrawable(resources, bmp)
        }
        row.addView(avatar)
        val requestText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        }
        requestText.addView(TextView(this).apply {
            text = req.displayName.ifBlank { "صديق جديد" }
            textSize = 14.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(this@PeopleActivity, R.color.text_primary))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val preview = decryptFriendRequestIntro(req)
        if (preview.isNotBlank()) {
            requestText.addView(TextView(this).apply {
                text = preview
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@PeopleActivity, R.color.text_secondary))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }
            })
        }
        requestText.addView(TextView(this).apply {
            text = TimeFormatter.formatRoomListTime(req.createdAtMs)
            textSize = 10.5f
            setTextColor(ContextCompat.getColor(this@PeopleActivity, R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) }
        })
        row.addView(requestText)
        row.addView(MaterialButton(this).apply {
            text = "قبول"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)
            ).apply { marginStart = dp(6) }
            setOnClickListener { respondRequest(req, accept = true) }
        })
        row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "تجاهل"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)
            ).apply { marginStart = dp(6) }
            setOnClickListener { respondRequest(req, accept = false) }
        })
        return row
    }

    private fun decryptFriendRequestIntro(req: FriendRequestUser): String {
        if (req.introMessageEnc.isBlank() || req.identityPubSpki.isBlank()) return ""
        return try {
            val roomHash = CryptoManager.deriveDmRoomHash(store.getMyPhoneHash(), req.phoneHash)
            val identity = store.getOrCreateIdentityEcdhPair()
            val secret = CryptoManager.deriveEcdhRoomSecret(identity.privatePkcs8B64, req.identityPubSpki, roomHash)
            CryptoManager.decryptString(req.introMessageEnc, CryptoManager.deriveAesKey(secret, roomHash)).orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun respondRequest(req: FriendRequestUser, accept: Boolean) {
        lifecycleScope.launch {
            when (val result = SupabaseApi.respondFriendRequest(
                store.getMyPhoneHash(), store.getAuthTokenHash(), req.phoneHash, accept
            )) {
                is ApiResult.Success -> {
                    if (!result.data) {
                        Toast.makeText(this@PeopleActivity, "الطلب لم يعد متاحًا — حدّث القائمة", Toast.LENGTH_SHORT).show()
                        loadRequests()
                        return@launch
                    }
                    loadRequests()
                    renderFriends()
                    if (accept) {
                        // The server acceptance transaction creates the DM and
                        // delivers the encrypted introduction exactly once.
                        openDm(req.toPhoneUser(), req.displayName)
                    } else {
                        Toast.makeText(this@PeopleActivity, "تم رفض الطلب", Toast.LENGTH_SHORT).show()
                    }
                }
                is ApiResult.Error -> Toast.makeText(
                    this@PeopleActivity, "تعذر معالجة الطلب: ${result.message}", Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun promptHiddenPeople() {
        if (!store.isAppLockEnabled()) {
            Toast.makeText(this, "فعّل قفل التطبيق من الإعدادات لحماية قائمة الأشخاص المخفيين برمز سري", Toast.LENGTH_LONG).show()
            return
        }
        val input = android.widget.EditText(this).apply {
            hint = "كلمة مرور القفل"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("الأشخاص المخفيون")
            .setView(container)
            .setPositiveButton("فتح") { _, _ ->
                val pin = input.text?.toString()?.trim().orEmpty()
                if (store.verifyAppLockPin(pin)) showHiddenPeople()
                else Toast.makeText(this, "الرمز غير صحيح", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showHiddenPeople() {
        val hidden = store.getHiddenContacts()
        val rooms = store.getRooms()
            .filter { !it.isGroup && hidden.contains(it.partnerPhoneHash) }
        if (rooms.isEmpty()) {
            Toast.makeText(this, "لا يوجد أشخاص مخفيون حاليًا", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = rooms.map { room ->
            val custom = store.getCustomName(room.partnerPhoneHash)
            custom.ifBlank { room.effectiveTitle() }
        }.toTypedArray()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("الأشخاص المخفيون — اضغط على اسم لإظهاره")
            .setItems(labels) { _, which ->
                store.setHiddenContact(rooms[which].partnerPhoneHash, false)
                renderFriends()
                Toast.makeText(this, "أُعيد إظهاره في القائمة", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    /** Switch tabs (also used by the unified empty-state action buttons). */
    private fun selectTab(selected: TextView) {
        for ((tab, box) in tabs) {
            val active = tab == selected
            box.visibility = if (active) View.VISIBLE else View.GONE
            tab.setBackgroundResource(if (active) R.drawable.bg_nav_active else 0)
            tab.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (active) R.color.brand_primary else R.color.text_secondary
                )
            )
        }
        if (selected == b.tabContactsPpl && !contactsLoaded) {
            contactsLoaded = true
            updateContactsPermissionUi()
            if (hasContactsPermission()) syncContactsTab()
        }
    }

    // ---------------- contacts tab ----------------

    private fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun updateContactsPermissionUi() {
        val granted = hasContactsPermission()
        b.btnGrantContacts.visibility = if (granted) View.GONE else View.VISIBLE
        if (!granted) {
            b.tvContactsState.text = "نحتاج إلى إذن جهات الاتصال للعثور على أصدقائك على وصال. تتم مطابقة الأرقام محليًا باستخدام التجزئة، ولا تغادر أرقامك الخام الجهاز."
        }
    }

    private fun syncContactsTab() {
        if (!store.isPhoneRegistered()) {
            b.tvContactsState.text = "سجّل برقم هاتفك الأول عشان نطابق جهات اتصالك."
            return
        }
        if (!hasContactsPermission()) {
            updateContactsPermissionUi()
            return
        }
        b.btnGrantContacts.visibility = View.GONE
        b.pbContactsPpl.visibility = View.VISIBLE
        b.emptyContactsPpl.root.visibility = View.GONE
        b.contactsListPpl.removeAllViews()
        lifecycleScope.launch {
            val myPhoneHash = store.getMyPhoneHash()
            val contacts = ContactsHelper.loadHashedContacts(
                this@PeopleActivity, store.getDefaultCountryDial(), myPhoneHash
            )
            if (contacts.hashToName.isEmpty()) {
                b.pbContactsPpl.visibility = View.GONE
                UiKit.bindEmptyState(
                    b.emptyContactsPpl,
                    R.drawable.ic_contacts,
                    "مفيش حد من جهات اتصالك على وصال",
                    "ابعتلهم التطبيق من «دعوة صديق» وهتظهروا عند بعض تلقائياً."
                )
                b.emptyContactsPpl.root.visibility = View.VISIBLE
                return@launch
            }
            when (val res = SupabaseApi.syncContacts(myPhoneHash, store.getAuthTokenHash(), contacts.hashToName.keys.toList())) {
                is ApiResult.Success -> {
                    b.pbContactsPpl.visibility = View.GONE
                    val matches = res.data
                    if (matches.isEmpty()) {
                        UiKit.bindEmptyState(
                            b.emptyContactsPpl,
                            R.drawable.ic_contacts,
                            "مفيش حد من جهات اتصالك على وصال",
                            "ابعتلهم التطبيق من «دعوة صديق» وهتظهروا عند بعض تلقائياً."
                        )
                        b.emptyContactsPpl.root.visibility = View.VISIBLE
                        return@launch
                    }
                    val contactMatches = matches.map { user ->
                        ContactMatch(user = user, localContactName = contacts.hashToName[user.phoneHash].orEmpty())
                    }
                    store.saveContactNames(contactMatches.associate { it.user.phoneHash to it.localContactName })
                    store.saveFriendSuggestions(contactMatches)
                    store.setLastContactsSyncMs(System.currentTimeMillis())
                    b.tvContactsState.text = "عُثر على ${contactMatches.size} من جهات اتصالك على وصال. اضغط على أي اسم لبدء محادثة:"
                    for (match in contactMatches) {
                        val view = layoutInflater.inflate(R.layout.item_contact_match, b.contactsListPpl, false)
                        val displayName = match.localContactName.ifBlank { match.user.displayName }
                        view.findViewById<TextView>(R.id.tvContactName).text = displayName
                        val avatarTv = view.findViewById<TextView>(R.id.tvContactAvatar)
                        avatarTv.text = displayName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
                        UiKit.avatarGradient(avatarTv, match.user.phoneHash)
                        view.findViewById<TextView>(R.id.tvContactPhone).text =
                            CryptoManager.formatPhonePretty(match.user.phoneDisplay)
                        view.findViewById<TextView>(R.id.tvContactStatus).text =
                            if (match.user.isOnline) "متصل الآن" else "غير متصل"
                        view.isFocusable = true
                        view.contentDescription = "فتح محادثة مع $displayName، ${CryptoManager.formatPhonePretty(match.user.phoneDisplay)}"
                        view.setOnClickListener { openDm(match.user, displayName) }
                        b.contactsListPpl.addView(view)
                    }
                }
                is ApiResult.Error -> {
                    b.pbContactsPpl.visibility = View.GONE
                    Toast.makeText(this@PeopleActivity, "خطأ: ${res.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ---------------- shared ----------------

    private fun openDm(user: PhoneUser, alias: String = user.displayName) {
        lifecycleScope.launch {
            val existing = store.getRooms().firstOrNull { it.partnerPhoneHash == user.phoneHash }
            if (existing != null) {
                DmLauncher.openChat(this@PeopleActivity, existing.roomHash)
                return@launch
            }
            val roomHash = DmLauncher.ensureDmRoom(store, user, alias)
            if (roomHash != null) {
                DmLauncher.openChat(this@PeopleActivity, roomHash)
            } else if (DmLauncher.lastErrorCode == "friend_request_required" || DmLauncher.lastErrorCode == "private_account") {
                DmLauncher.lastErrorCode = null
                DmLauncher.showPrivateBlock(this@PeopleActivity, store, user)
            } else {
                Toast.makeText(this@PeopleActivity, "تعذر فتح المحادثة — تحقق من اتصالك بالإنترنت", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * The actions of a friend: the removal takes the friendship away
     * for good — the person does not come back with the next sync.
     */
    private fun showFriendActions(row: PersonRow) {
        val name = row.title
        MaterialAlertDialogBuilder(this)
            .setTitle(name)
            .setItems(
                arrayOf(
                    "فتح المحادثة",
                    "إزالة الصداقة نهائيًا",
                    "إخفاء من القائمة",
                    "حظر الاتصال"
                )
            ) { _, which ->
                when (which) {
                    0 -> peopleByHash[row.id]?.let { openDm(it) }
                    1 -> confirmRemoveFriend(row)
                    2 -> {
                        store.setHiddenContact(row.id, true)
                        renderFriends()
                        Toast.makeText(this, "أُخفي من القائمة", Toast.LENGTH_SHORT).show()
                    }
                    3 -> confirmBlockFriend(row)
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    /** The removal of a friend — for good, on the server and here. */
    private fun confirmRemoveFriend(row: PersonRow) {
        MaterialAlertDialogBuilder(this)
            .setTitle("إزالة ${row.title}")
            .setMessage(
                "ستُزال الصداقة نهائيًا ولن يظهر هذا الشخص ضمن أصدقائك. إذا أردت منعه من التواصل معك، استخدم «حظر الاتصال» بدلًا من الإزالة."
            )
            .setPositiveButton("إزالة نهائي") { _, _ -> removeFriendNow(row.id) }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun removeFriendNow(phoneHash: String) {
        lifecycleScope.launch {
            // The server first: the friendship goes away there, so it
            // does not come back with the next sync.
            val remote = SupabaseApi.removeFriend(
                store.getMyPhoneHash(),
                store.getAuthTokenHash(),
                phoneHash
            )
            // And here: the person stays out of every list.
            store.addRemovedFriend(phoneHash)
            store.setHiddenContact(phoneHash, true)
            peopleByHash.remove(phoneHash)
            renderFriends()
            loadRequests()
            Toast.makeText(
                this@PeopleActivity,
                if (remote is ApiResult.Success) {
                    "أُزيل ${rowTitle(phoneHash)} نهائيًا"
                } else {
                    "اتشال من قوائمك — والسيرفر هيتحدّث أول ما يوصلك نت"
                },
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun rowTitle(phoneHash: String): String =
        peopleByHash[phoneHash]?.displayName ?: store.getCustomName(phoneHash).ifBlank { "الصاحب" }

    /** The block of a friend: he may not talk to me any more. */
    private fun confirmBlockFriend(row: PersonRow) {
        MaterialAlertDialogBuilder(this)
            .setTitle("حظر ${row.title}")
            .setMessage("مش هيقدر يبعتلك ولا يرد عليك. وتقدر ترفع الحظر وقت ما تحب.")
            .setPositiveButton("حظر") { _, _ ->
                lifecycleScope.launch {
                    SupabaseApi.setBlock(
                        store.getMyPhoneHash(),
                        store.getAuthTokenHash(),
                        row.id,
                        true
                    )
                    store.addRemovedFriend(row.id)
                    store.setHiddenContact(row.id, true)
                    renderFriends()
                    Toast.makeText(this@PeopleActivity, "تم حظر جهة الاتصال", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_TAB = "people_tab"
        const val TAB_FRIENDS = "friends"
        const val TAB_PHONE_LOOKUP = "phone_lookup"
        /** Legacy route name retained; it now opens phone-number lookup. */
        const val TAB_DISCOVER = "discover"
        const val TAB_CONTACTS = "contacts"

        fun intent(context: Context, tab: String = TAB_FRIENDS): Intent =
            Intent(context, PeopleActivity::class.java).putExtra(EXTRA_TAB, tab)
    }
}
