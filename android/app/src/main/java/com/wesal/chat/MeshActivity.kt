package com.wesal.chat

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * "وضع بدون إنترنت" screen: turns the Bluetooth transport on, shows nearby
 * Wesal phones, the messages waiting to go out, and lets the user write an
 * offline message. Everything here is free and needs no data package.
 */
class MeshActivity : AppCompatActivity() {

    private lateinit var store: LocalStore
    private lateinit var mesh: MeshStore

    private lateinit var swMesh: MaterialSwitch
    private lateinit var tvStatus: TextView
    private lateinit var tvStats: TextView
    private lateinit var boxPermission: View
    private lateinit var listPeers: LinearLayout
    private lateinit var tvPeersEmpty: TextView
    private lateinit var listQueue: LinearLayout
    private lateinit var tvQueueEmpty: TextView

    private var receiverRegistered = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result.values.all { it }
        if (granted) {
            enableMesh()
        } else {
            swMesh.isChecked = false
            toast("من غير صلاحية البلوتوث مفيش إرسال بدون نت")
            refresh()
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        setContentView(R.layout.activity_mesh)
        store = LocalStore(this)
        mesh = MeshStore(this)
        WesalApp.guardWithLock(this)

        swMesh = findViewById(R.id.swMesh)
        tvStatus = findViewById(R.id.tvMeshStatus)
        tvStats = findViewById(R.id.tvMeshStats)
        boxPermission = findViewById(R.id.boxMeshPermission)
        listPeers = findViewById(R.id.listMeshPeers)
        tvPeersEmpty = findViewById(R.id.tvMeshPeersEmpty)
        listQueue = findViewById(R.id.listMeshQueue)
        tvQueueEmpty = findViewById(R.id.tvMeshQueueEmpty)

        findViewById<View>(R.id.btnMeshBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnMeshPermission).setOnClickListener { requestPermissionsNow() }
        findViewById<View>(R.id.btnMeshCompose).setOnClickListener { composeOfflineMessage() }
        findViewById<View>(R.id.btnMeshInfo).setOnClickListener { showHowItWorks() }
        findViewById<View>(R.id.btnMeshScan).setOnClickListener {
            if (!mesh.isEnabled()) {
                toast("شغّل الوضع بدون إنترنت الأول")
                return@setOnClickListener
            }
            MeshService.start(this)
            MeshService.requestPump(this)
            toast("بندوّر على أجهزة وصال قريبة… 📡")
            refresh()
        }

        swMesh.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                if (hasAllPermissions()) enableMesh() else requestPermissionsNow()
            } else {
                mesh.setEnabled(false)
                MeshService.stop(this)
                refresh()
            }
        }

        swMesh.isChecked = mesh.isEnabled()
        if (mesh.isEnabled()) {
            if (hasAllPermissions()) MeshService.start(this) else swMesh.isChecked = false
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            try {
                ContextCompat.registerReceiver(
                    this,
                    stateReceiver,
                    IntentFilter(MeshService.ACTION_MESH_STATE),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
                receiverRegistered = true
            } catch (_: Throwable) {
            }
        }
        refresh()
    }

    override fun onPause() {
        super.onPause()
        if (receiverRegistered) {
            try {
                unregisterReceiver(stateReceiver)
            } catch (_: Throwable) {
            }
            receiverRegistered = false
        }
    }

    private fun enableMesh() {
        mesh.setEnabled(true)
        MeshService.start(this)
        toast("الوضع بدون إنترنت شغال — الإرسال مجاني تمامًا 📡")
        refresh()
    }

    // ---------------- permissions ----------------

    private fun neededPermissions(): Array<String> {
        val list = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_SCAN)
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    private fun hasAllPermissions(): Boolean = neededPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissionsNow() {
        permissionLauncher.launch(neededPermissions())
    }

    // ---------------- rendering ----------------

    private fun refresh() {
        val enabled = mesh.isEnabled()
        if (swMesh.isChecked != enabled) swMesh.isChecked = enabled
        boxPermission.visibility = if (hasAllPermissions()) View.GONE else View.VISIBLE

        val peers = mesh.loadPeers()
        val connected = peers.count { it.connected }
        val queued = mesh.outboxCount()

        tvStatus.text = when {
            !enabled -> "الوضع بدون إنترنت متوقف — شغّله عشان تراسل من غير نت"
            !hasAllPermissions() -> "محتاجين صلاحية البلوتوث عشان نبدأ"
            connected > 0 -> "متوصل بـ $connected جهاز — الإرسال شغال دلوقتي 🟢"
            else -> "شغال وبدوّر على أجهزة وصال قريبة… 📡"
        }
        tvStats.text = "اتسلم بدون نت: ${mesh.deliveredCount()} رسالة  •  في الطابور: $queued\n" +
            "شغّال من غير أي باقة نت ومن غير رسوم — الرسالة بتتنقل بلوتوث من موبايل لموبايل."

        listPeers.removeAllViews()
        if (peers.isEmpty()) {
            listPeers.addView(tvPeersEmpty)
            tvPeersEmpty.visibility = View.VISIBLE
        } else {
            tvPeersEmpty.visibility = View.GONE
            peers.take(6).forEach { peer ->
                listPeers.addView(buildPeerRow(peer))
            }
        }

        listQueue.removeAllViews()
        val outbox = mesh.outbox()
        if (outbox.isEmpty()) {
            listQueue.addView(tvQueueEmpty)
            tvQueueEmpty.visibility = View.VISIBLE
        } else {
            tvQueueEmpty.visibility = View.GONE
            outbox.takeLast(6).reversed().forEach { env ->
                listQueue.addView(buildQueueRow(env))
            }
            if (outbox.size > 6) {
                listQueue.addView(simpleRow("و${outbox.size - 6} رسالة كمان في الطابور…"))
            }
        }
    }

    private fun buildPeerRow(peer: MeshPeer): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val dot = TextView(this).apply {
            text = if (peer.connected) "🟢" else "⚪"
            textSize = 15f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        }
        row.addView(dot)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = peer.name.ifBlank { "جهاز قريب" }
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MeshActivity, R.color.text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        col.addView(TextView(this).apply {
            text = if (peer.connected) "متوصل دلوقتي — جاهز للإرسال" else "كان قريب — مش متوصل حاليًا"
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@MeshActivity, R.color.text_secondary))
        })
        row.addView(col)
        return row
    }

    private fun buildQueueRow(env: MeshEnvelope): View {
        val room = store.getRoom(env.room)
        val title = room?.effectiveTitle() ?: "محادثة"
        val ago = TimeFormatter.formatTime(env.ts)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(TextView(this).apply {
            text = "📤 لـ $title"
            textSize = 13.5f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(ContextCompat.getColor(this@MeshActivity, R.color.text_primary))
        })
        col.addView(TextView(this).apply {
            text = "مستنية جهاز قريب • $ago • محاولات النقل ${MeshProtocol.DEFAULT_TTL - env.ttl + 1}"
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@MeshActivity, R.color.text_secondary))
        })
        return col
    }

    private fun simpleRow(text: String): View = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(ContextCompat.getColor(this@MeshActivity, R.color.text_secondary))
        setPadding(0, dp(4), 0, dp(4))
    }

    // ---------------- composing ----------------

    private fun composeOfflineMessage() {
        val rooms = store.getRooms().filter {
            !it.isGroup && it.partnerPhoneHash.isNotBlank() && it.partnerPubSpki.isNotBlank()
        }
        if (rooms.isEmpty()) {
            toast("افتح محادثة مع صاحبك مرة واحدة والنت شغال، وبعد كده تقدر تراسله من غير نت")
            return
        }
        val labels = rooms.map { room ->
            store.getCustomName(room.partnerPhoneHash).ifBlank { room.effectiveTitle() }
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("هتبعت لمين؟")
            .setItems(labels) { _, which ->
                askForText(rooms[which])
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun askForText(room: SavedRoom) {
        val input = EditText(this).apply {
            hint = "اكتب رسالتك…"
            maxLines = 4
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("رسالة بدون نت إلى ${room.effectiveTitle()}")
            .setView(box)
            .setPositiveButton("ابعت 📡") { _, _ ->
                val text = input.text?.toString().orEmpty()
                if (text.isBlank()) {
                    toast("اكتب حاجة الأول")
                    return@setPositiveButton
                }
                if (!mesh.isEnabled()) {
                    mesh.setEnabled(true)
                    swMesh.isChecked = true
                    MeshService.start(this)
                }
                if (MeshQueue.enqueueText(this, room, text)) {
                    toast("الرسالة في طابور البلوتوث — هتوصل مجانًا أول ما تقربوا من بعض ✓")
                    refresh()
                } else {
                    toast("مش قادرين نجهّز الرسالة — اتأكد إن المحادثة قديمة شوية (فيها مفاتيح مشفّرة)")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showHowItWorks() {
        MaterialAlertDialogBuilder(this)
            .setTitle("إزاي بيشتغل بدون نت؟")
            .setMessage(
                "١) الموبايلين لازم يكونوا مفعّلين بلوتوث وجنب بعض (حوالي 10–30 متر).\n\n" +
                    "٢) وصال بيبعت الرسالة مشفّرة بمفاتيح المحادثة نفسها (ECDH + AES-256-GCM) — يعني مفيش نت ومفيش سيرفر بيشوف الكلام.\n\n" +
                    "٣) لو صاحبك مش جنبك، الرسالة تفضل في الطابور على موبايلك. ولو حد تاني عنده وصال عدّى من جنبك، التطبيق بيسلّمه الرسالة وهو بدوره بيوصّلها لصاحبك (نقل بالمراحل) — من غير أي تكلفة.\n\n" +
                    "٤) التكلفة صفر: مفيش SMS، مفيش باقة نت، مفيش رصيد، مفيش تجوال.\n\n" +
                    "٥) الحدود الحالية: رسائل نصية بس (الصور والفيديو محتاجين نت)، والمحلّي لازم يكنوا اتكلموا مرة واحدة والنت شغال عشان تتبادل المفاتيح."
            )
            .setPositiveButton("تمام", null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
