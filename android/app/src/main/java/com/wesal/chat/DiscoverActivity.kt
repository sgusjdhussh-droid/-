package com.wesal.chat

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.wesal.chat.databinding.ActivityDiscoverBinding
import kotlinx.coroutines.launch

/**
 * Discover: everyone on Wesal. You can send a friend request, and you can
 * message anyone right away — messaging never waits for acceptance.
 */
class DiscoverActivity : AppCompatActivity() {

    private lateinit var b: ActivityDiscoverBinding
    private lateinit var store: LocalStore
    private var allUsers: List<DirectoryUser> = emptyList()
    private val busyHashes = HashSet<String>()

    private val adapter = PeopleAdapter(
        onAction = { row ->
            val user = allUsers.firstOrNull { it.phoneHash == row.id } ?: return@PeopleAdapter
            when (user.relation) {
                "pending_in" -> respond(user, accept = true)
                "friends" -> Unit
                else -> sendRequest(user)
            }
        },
        onChat = { row ->
            val user = allUsers.firstOrNull { it.phoneHash == row.id } ?: return@PeopleAdapter
            openDm(user)
        },
        onRowClick = { row ->
            val user = allUsers.firstOrNull { it.phoneHash == row.id } ?: return@PeopleAdapter
            openDm(user)
        }
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityDiscoverBinding.inflate(layoutInflater)
        setContentView(b.root)
        store = LocalStore(this)
        WesalApp.guardWithLock(this)

        b.btnDiscoverBack.setOnClickListener { finish() }
        b.rvDiscover.layoutManager = LinearLayoutManager(this)
        b.rvDiscover.adapter = adapter
        b.etDiscoverSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = render(s?.toString().orEmpty())
        })
        loadDirectory()
    }

    private fun loadDirectory() {
        if (!store.isPhoneRegistered()) {
            b.pbDiscover.visibility = View.GONE
            b.tvDiscoverEmpty.text = "سجّل برقم هاتفك الأول عشان تكتشف أصدقاء"
            b.tvDiscoverEmpty.visibility = View.VISIBLE
            return
        }
        lifecycleScope.launch {
            when (val res = SupabaseApi.listDirectory(store.getMyPhoneHash(), store.getAuthTokenHash())) {
                is ApiResult.Success -> {
                    allUsers = res.data
                    b.pbDiscover.visibility = View.GONE
                    render(b.etDiscoverSearch.text?.toString().orEmpty())
                }
                is ApiResult.Error -> {
                    b.pbDiscover.visibility = View.GONE
                    b.tvDiscoverEmpty.text = "تعذر تحميل القائمة — اتأكد من الإنترنت وارجع تاني"
                    b.tvDiscoverEmpty.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun render(query: String) {
        val q = query.trim()
        val filtered = if (q.isBlank()) allUsers else allUsers.filter {
            it.displayName.contains(q, ignoreCase = true) || it.about.contains(q, ignoreCase = true)
        }
        adapter.rows = filtered.map { user ->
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
        b.tvDiscoverEmpty.visibility = if (filtered.isEmpty() && allUsers.isNotEmpty()) View.VISIBLE else View.GONE
        if (filtered.isEmpty() && allUsers.isNotEmpty()) b.tvDiscoverEmpty.text = "مفيش نتائج للبحث ده"
    }

    private fun sendRequest(user: DirectoryUser) {
        if (!busyHashes.add(user.phoneHash)) return
        lifecycleScope.launch {
            val res = SupabaseApi.sendFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), user.phoneHash)
            busyHashes.remove(user.phoneHash)
            if (res is ApiResult.Success) {
                Toast.makeText(this@DiscoverActivity, "تم إرسال طلب الصداقة 📩 وتقدر تراسله على طول", Toast.LENGTH_SHORT).show()
                allUsers = allUsers.map { if (it.phoneHash == user.phoneHash) it.copy(relation = "pending_out") else it }
                render(b.etDiscoverSearch.text?.toString().orEmpty())
            } else {
                Toast.makeText(this@DiscoverActivity, "تعذر إرسال الطلب — جرّب تاني", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun respond(user: DirectoryUser, accept: Boolean) {
        lifecycleScope.launch {
            SupabaseApi.respondFriendRequest(store.getMyPhoneHash(), store.getAuthTokenHash(), user.phoneHash, accept)
            allUsers = allUsers.map {
                if (it.phoneHash == user.phoneHash) it.copy(relation = if (accept) "friends" else "none") else it
            }
            render(b.etDiscoverSearch.text?.toString().orEmpty())
        }
    }

    private fun openDm(user: DirectoryUser) {
        lifecycleScope.launch {
            val roomHash = DmLauncher.ensureDmRoom(store, user.toPhoneUser(), user.displayName)
            if (roomHash != null) {
                DmLauncher.openChat(this@DiscoverActivity, roomHash)
            } else if (DmLauncher.lastErrorCode == "private_account") {
                DmLauncher.lastErrorCode = null
                DmLauncher.showPrivateBlock(this@DiscoverActivity, store, user.toPhoneUser())
            } else {
                Toast.makeText(this@DiscoverActivity, "تعذر فتح المحادثة — اتأكد من الإنترنت", Toast.LENGTH_LONG).show()
            }
        }
    }
}
