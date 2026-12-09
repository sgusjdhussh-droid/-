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
 * The ONE place for people: my friends (+ requests + hidden), discovering
 * everyone on Wesal, and my device contacts matched on Wesal. It replaced
 * the old separate Friends / Discover screens and the contacts sheet —
 * those two screens are gone, this is the only way in.
 */
class PeopleActivity : AppCompatActivity() {

    private lateinit var b: ActivityPeopleBinding
    private lateinit var store: LocalStore

    /** The three tabs (friends / discover / contacts) — needed by the
     *  empty-state actions that jump straight to another tab. */
    private lateinit var tabs: List<Pair<TextView, View>>

    // ---- friends tab state ----
    private val peopleByHash = HashMap<String, PhoneUser>()
    private val friendsAdapter = PeopleAdapter(
        onAction = {},
        onChat = { row -> peopleByHash[row.id]?.let { openDm(it) } },
        onRowClick = { row -> peopleByHash[row.id]?.let { openDm(it) } },
        onRowLongClick = { row -> showFriendActions(row); true }
    )

    // ---- discover tab state ----
    /** 0 = everyone, 1 = friends only, 2 = non-friends only. */
    private var discoverFilter = 0
    private var allUsers: List<DirectoryUser> = emptyList()
    private val busyHashes = HashSet<String>()
    private var discoverLoaded = false
    private val discoverAdapter = PeopleAdapter(
        onAction = { row ->
            val user = allUsers.firstOrNull { it.phoneHash == row.id } ?: return@PeopleAdapter
            when (user.relation) {
                "pending_in" -> respondDiscover(user, accept = true)
                "friends" -> Unit
                else -> sendRequest(user)
            }
        },
        onChat = { row -> allUsers.firstOrNull { it.phoneHash == row.id }?.let { openDm(it.toPhoneUser(), it.displayName) } },
        onRowClick = { row -> allUsers.firstOrNull { it.phoneHash == row.id }?.let { openDm(it.toPhoneUser(), it.displayName) } }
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
            b.tabDiscoverPpl to b.discoverBox,
            b.tabContactsPpl to b.contactsBox
        )
        for ((tab, _) in tabs) {
            Motion.pressable(tab)
            tab.setOnClickListener {
                Motion.pop(tab)
                selectTab(tab)
            }
        }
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

        // discover tab: everyone / friends / non-friends filter buttons
        val filterChips = listOf(b.fltAll, b.fltFriends, b.fltOthers)
        fun selectFilter(idx: Int) {
            discoverFilter = idx
            for ((i, chip) in filterChips.withIndex()) {
                val active = i == idx
                chip.setBackgroundResource(if (active) R.drawable.bg_nav_active else 0)
                chip.setTextColor(
                    ContextCompat.getColor(
                        this,
                        if (active) R.color.brand_primary else R.color.text_secondary
                    )
                )
                if (active) Motion.pop(chip)
            }
            renderDiscover(b.etDiscoverSearch.text?.toString().orEmpty())
        }
        for ((i, chip) in filterChips.withIndex()) {
            Motion.pressable(chip)
            chip.setOnClickListener { selectFilter(i) }
        }
        b.rvDiscover.layoutManager = LinearLayoutManager(this)
        b.rvDiscover.adapter = discoverAdapter
        b.etDiscoverSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = renderDiscover(s?.toString().orEmpty())
        })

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
        when (startTab) {
            TAB_DISCOVER -> selectTab(b.tabDiscoverPpl)
            TAB_CONTACTS -> selectTab(b.tabContactsPpl)
            else -> selectTab(b.tabFriendsPpl)
        }

        // The same bottom bar as the home screen: it is there the
        // moment the screen opens, so nothing is buried any more.
        BottomNav.wire(
            activity = this,
            nav = b.bottomNav,
            current = if (startTab == TAB_DISCOVER) "discover" else "friends"
        ) {
            showAddFriendSheet()
        }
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
                    room.partnerOnline -> "متصل الآن 🟢"
                    room.lastPreview.isNotBlank() -> room.lastPreview
                    else -> room.partnerAbout
                },
                // The strength of the relationship: it rises with the
                // volume of the conversation.
                extra = relationshipLabel(room.roomHash),
                seed = room.partnerPhoneHash,
                avatarLetter = room.avatarLetter(),
                avatarB64 = store.getAvatarEntry(room.partnerPhoneHash)?.second.orEmpty(),
                actionLabel = null
            )
        }
        friendsAdapter.rows = rows
        UiKit.bindEmptyState(
            b.emptyFriends,
            R.drawable.ic_contacts,
            "لسه مفيش أصدقاء",
            "أول حد يربط رقمه برقمك هيظهر هنا على طول — الربط بيحصل أوتوماتيك من غير ما تعمل حاجة.",
            "اكتشف أصدقاء"
        ) { selectTab(b.tabDiscoverPpl) }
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
        return "💞 ${result.score}% — ${result.label()}"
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
        row.addView(TextView(this).apply {
            text = req.displayName.ifBlank { "صديق جديد" }
            textSize = 14.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(this@PeopleActivity, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
        })
        row.addView(MaterialButton(this).apply {
            text = "قبول"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginStart = dp(6) }
            setOnClickListener { respondRequest(req, accept = true) }
        })
        row.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "تجاهل"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)
            ).apply { marginStart = dp(6) }
            setOnClickListener { respondRequest(req, accept = false) }
        })
        return row
    }

    private fun respondRequest(req: FriendRequestUser, accept: Boolean) {
        lifecycleScope.launch {
            SupabaseApi.respondFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), req.phoneHash, accept)
            Toast.makeText(
                this@PeopleActivity,
                if (accept) "بقيتوا أصدقاء 🎉 تقدر تراسله دلوقتي" else "تم تجاهل الطلب",
                Toast.LENGTH_SHORT
            ).show()
            loadRequests()
            renderFriends()
        }
    }

    private fun promptHiddenPeople() {
        if (!store.isAppLockEnabled()) {
            Toast.makeText(this, "فعّل قفل التطبيق الأول من الإعدادات عشان المخفيين يبقوا برمز سري 🔒", Toast.LENGTH_LONG).show()
            return
        }
        val input = android.widget.EditText(this).apply {
            hint = "الرمز السري"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(input)
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("🔒 المخفيين")
            .setView(container)
            .setPositiveButton("فتح") { _, _ ->
                val pin = input.text?.toString()?.trim().orEmpty()
                if (store.verifyAppLockPin(pin)) showHiddenPeople()
                else Toast.makeText(this, "الرمز غلط ❌", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showHiddenPeople() {
        val hidden = store.getHiddenContacts()
        val rooms = store.getRooms()
            .filter { !it.isGroup && hidden.contains(it.partnerPhoneHash) }
        if (rooms.isEmpty()) {
            Toast.makeText(this, "مفيش حد مخفي دلوقتي", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = rooms.map { room ->
            val custom = store.getCustomName(room.partnerPhoneHash)
            custom.ifBlank { room.effectiveTitle() }
        }.toTypedArray()
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("🙈 المخفيين — اضغط على أي حد لإظهاره")
            .setItems(labels) { _, which ->
                store.setHiddenContact(rooms[which].partnerPhoneHash, false)
                renderFriends()
                Toast.makeText(this, "رجع يظهر ✅", Toast.LENGTH_SHORT).show()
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
        when (selected) {
            b.tabDiscoverPpl -> if (!discoverLoaded) {
                discoverLoaded = true
                loadDirectory()
            }
            b.tabContactsPpl -> if (!contactsLoaded) {
                contactsLoaded = true
                updateContactsPermissionUi()
                if (hasContactsPermission()) syncContactsTab()
            }
        }
    }

    /** The phone-number sign-up lives on the home screen — send the user there. */
    private fun openRegistration() {
        Toast.makeText(this, "سجّل رقمك من الشاشة الرئيسية", Toast.LENGTH_SHORT).show()
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    // ---------------- discover tab ----------------

    private fun loadDirectory() {
        if (!store.isPhoneRegistered()) {
            b.pbDiscover.visibility = View.GONE
            UiKit.bindEmptyState(
                b.emptyDiscover,
                R.drawable.ic_discover,
                "اكتشف ناس وصال",
                "سجّل برقم هاتفك الأول، وبعدها هتشوف كل اللي على وصال وتبعتلهم طلب صداقة.",
                "سجّل رقمك"
            ) { openRegistration() }
            b.emptyDiscover.root.visibility = View.VISIBLE
            return
        }
        lifecycleScope.launch {
            when (val res = SupabaseApi.listDirectory(store.getMyPhoneHash(), store.getAuthTokenHash())) {
                is ApiResult.Success -> {
                    allUsers = res.data
                    b.pbDiscover.visibility = View.GONE
                    renderDiscover(b.etDiscoverSearch.text?.toString().orEmpty())
                }
                is ApiResult.Error -> {
                    b.pbDiscover.visibility = View.GONE
                    UiKit.bindEmptyState(
                        b.emptyDiscover,
                        R.drawable.ic_discover,
                        "مش قادرين نحمّل القائمة",
                        "اتأكد من اتصالك بالإنترنت وجرّب تاني.",
                        "إعادة المحاولة"
                    ) { loadDirectory() }
                    b.emptyDiscover.root.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun renderDiscover(query: String) {
        val q = query.trim()
        // The people that were removed are not in the directory any more.
        val visibleUsers = allUsers.filter { !store.isRemovedFriend(it.phoneHash) }
        val byRelation = when (discoverFilter) {
            1 -> visibleUsers.filter { it.relation == "friends" }
            2 -> visibleUsers.filter { it.relation != "friends" }
            else -> visibleUsers
        }
        val filtered = if (q.isBlank()) byRelation else byRelation.filter {
            it.displayName.contains(q, ignoreCase = true) || it.about.contains(q, ignoreCase = true)
        }
        discoverAdapter.rows = filtered.map { user ->
            PersonRow(
                id = user.phoneHash,
                title = user.displayName.ifBlank { "مستخدم وصال" },
                subtitle = when {
                    user.isOnline -> "متصل الآن 🟢"
                    user.about.isNotBlank() -> user.about
                    else -> "على وصال ✓"
                },
                seed = user.phoneHash,
                avatarB64 = user.avatarB64,
                avatarLetter = user.displayName.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و",
                actionLabel = when (user.relation) {
                    "friends" -> "أصدقاء ✓"
                    "pending_out" -> "تم الإرسال ⏳"
                    "pending_in" -> "قبول الطلب"
                    else -> "➕ طلب صداقة"
                },
                actionEnabled = user.relation == "none" || user.relation == "pending_in"
            )
        }
        // A not-yet-registered user keeps the sign-up empty state even if
        // they type in the search box — otherwise the screen goes blank.
        if (!store.isPhoneRegistered()) {
            UiKit.bindEmptyState(
                b.emptyDiscover,
                R.drawable.ic_discover,
                "اكتشف ناس وصال",
                "سجّل برقم هاتفك الأول، وبعدها هتشوف كل اللي على وصال وتبعتلهم طلب صداقة.",
                "سجّل رقمك"
            ) { openRegistration() }
            b.emptyDiscover.root.visibility = View.VISIBLE
            return
        }
        val discoverEmpty = filtered.isEmpty() && allUsers.isNotEmpty()
        if (discoverEmpty) {
            UiKit.bindEmptyState(
                b.emptyDiscover,
                R.drawable.ic_search,
                "مفيش نتائج",
                "مفيش حد بالاسم ده. جرّب اسم تاني أو الرقم.",
                "مسح البحث"
            ) {
                b.etDiscoverSearch.setText("")
                renderDiscover("")
            }
        }
        b.emptyDiscover.root.visibility = if (discoverEmpty) View.VISIBLE else View.GONE
    }

    private fun sendRequest(user: DirectoryUser) {
        if (!busyHashes.add(user.phoneHash)) return
        lifecycleScope.launch {
            val res = SupabaseApi.sendFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), user.phoneHash)
            busyHashes.remove(user.phoneHash)
            if (res is ApiResult.Success) {
                Toast.makeText(this@PeopleActivity, "تم إرسال طلب الصداقة 📩 وتقدر تراسله على طول", Toast.LENGTH_SHORT).show()
                allUsers = allUsers.map { if (it.phoneHash == user.phoneHash) it.copy(relation = "pending_out") else it }
                renderDiscover(b.etDiscoverSearch.text?.toString().orEmpty())
            } else {
                Toast.makeText(this@PeopleActivity, "تعذر إرسال الطلب — جرّب تاني", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun respondDiscover(user: DirectoryUser, accept: Boolean) {
        lifecycleScope.launch {
            SupabaseApi.respondFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), user.phoneHash, accept)
            allUsers = allUsers.map {
                if (it.phoneHash == user.phoneHash) it.copy(relation = if (accept) "friends" else "none") else it
            }
            renderDiscover(b.etDiscoverSearch.text?.toString().orEmpty())
        }
    }

    // ---------------- contacts tab ----------------

    private fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun updateContactsPermissionUi() {
        val granted = hasContactsPermission()
        b.btnGrantContacts.visibility = if (granted) View.GONE else View.VISIBLE
        if (!granted) {
            b.tvContactsState.text = "محتاجين إذن جهات الاتصال عشان نلاقي مين من صحابك على وصال. المطابقة بتحصل بالهاش على جهازك — أرقامك الخام مش بتطلع بره 🔒"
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
                    b.tvContactsState.text = "لاقينا ${contactMatches.size} من جهات اتصالك على وصال 🎉 دوس على أي حد وكلّمه:"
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
            val roomHash = DmLauncher.ensureDmRoom(store, user, alias)
            if (roomHash != null) {
                DmLauncher.openChat(this@PeopleActivity, roomHash)
            } else if (DmLauncher.lastErrorCode == "private_account") {
                DmLauncher.lastErrorCode = null
                DmLauncher.showPrivateBlock(this@PeopleActivity, store, user)
            } else {
                Toast.makeText(this@PeopleActivity, "تعذر فتح المحادثة — اتأكد من الإنترنت", Toast.LENGTH_LONG).show()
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
                    "💬 افتح المحادثة",
                    "🗑 إزالة الصداقة نهائيًا",
                    "🙈 إخفاء من القائمة",
                    "🚫 حظر الاتصال"
                )
            ) { _, which ->
                when (which) {
                    0 -> peopleByHash[row.id]?.let { openDm(it) }
                    1 -> confirmRemoveFriend(row)
                    2 -> {
                        store.setHiddenContact(row.id, true)
                        renderFriends()
                        Toast.makeText(this, "اتخفت من القائمة 🙈", Toast.LENGTH_SHORT).show()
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
            .setTitle("🗑 إزالة ${row.title}")
            .setMessage(
                "الصداقة هتتشال نهائيًا. مش هيبان في أصدقائك تاني، ومش هيقدر يبعتلك طلب صداقة من غير ما تقبله — حتى لو نسيت الرقم؟ لو عايز تمنعه من الوصول ليك خالص، استخدم «حظر الاتصال» بدل الحذف."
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
            renderDiscover(b.etDiscoverSearch.text?.toString().orEmpty())
            loadRequests()
            Toast.makeText(
                this@PeopleActivity,
                if (remote is ApiResult.Success) {
                    "اتشال ${rowTitle(phoneHash)} نهائيًا 🗑"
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
            .setTitle("🚫 حظر ${row.title}")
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
                    Toast.makeText(this@PeopleActivity, "اتحظر 🚫", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_TAB = "people_tab"
        const val TAB_FRIENDS = "friends"
        const val TAB_DISCOVER = "discover"
        const val TAB_CONTACTS = "contacts"

        fun intent(context: Context, tab: String = TAB_FRIENDS): Intent =
            Intent(context, PeopleActivity::class.java).putExtra(EXTRA_TAB, tab)
    }
}
