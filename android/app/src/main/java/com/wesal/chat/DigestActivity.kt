package com.wesal.chat

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.wesal.chat.databinding.ActivityDigestBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * «ملخص اللي فاتك امبارح» — the daily summary, on screen.
 *
 * Everything shown here was produced on this phone, out of the messages
 * the phone already had. Opening the screen never touches the network,
 * and every room listed can be opened straight from the summary.
 */
class DigestActivity : AppCompatActivity() {

    private lateinit var b: ActivityDigestBinding
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityDigestBinding.inflate(layoutInflater)
        setContentView(b.root)
        Motion.pressAll(b.root)

        b.btnDigestBack.setOnClickListener { finish() }
        b.btnDigestRefresh.setOnClickListener { load(force = true) }
        load(force = false)
    }

    override fun onResume() {
        super.onResume()
        NotificationHelper.cancelDailyDigest(this)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** The day being summarized (the previous local day). */
    private fun targetWindow(): DigestWindow = DigestWindows.previousDay(System.currentTimeMillis())

    private fun load(force: Boolean) {
        if (loading) return
        loading = true
        b.btnDigestRefresh.isEnabled = false
        lifecycleScope.launch {
            val digest = withContext(Dispatchers.IO) {
                val stored = if (force) null else DigestEngine.storedDigest(this@DigestActivity)
                stored ?: DigestEngine.buildAndStore(this@DigestActivity, force = true)
            }
            loading = false
            b.btnDigestRefresh.isEnabled = true
            if (digest == null) {
                // Nothing could be produced (should not happen) — show the
                // same honest empty state instead of an empty screen.
                render(DailyDigestBuilder.build(emptyList(), targetWindow()))
            } else {
                render(digest)
            }
        }
    }

    private fun renderEmptyState(window: DigestWindow) {
        b.digestContainer.addView(
            TextView(this).apply {
                text = "🌙\nمفيش رسايل محفوظة عندك من ${dayLabel(window)}\n\n" +
                    "الملخص بيتعمل من الرسايل المخزّنة على جهازك بس — " +
                    "لو فتحت المحادثات امبارح، هتلاقيها هنا."
                textSize = 14f
                gravity = android.view.Gravity.CENTER
                setPadding(dp(20), dp(30), dp(20), dp(20))
                setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_secondary))
            }
        )
    }

    private fun render(digest: DailyDigest) {
        b.digestContainer.removeAllViews()
        val window = digestWindow(digest)

        // Headline card: the numbers, in one glance.
        val head = card()
        head.addView(
            TextView(this).apply {
                text = if (digest.rooms.any { it.approximate }) {
                    "📊 ${digest.totalMessages}+ رسالة في ${digest.totalRooms} محادثة"
                } else {
                    "📊 ${digest.totalMessages} رسالة في ${digest.totalRooms} محادثة"
                }
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_primary))
            }
        )
        head.addView(
            TextView(this).apply {
                text = "📅 ${dayLabel(window)}"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_secondary))
            }
        )
        if (digest.totalQuestions > 0) {
            head.addView(
                TextView(this).apply {
                    text = "❓ ${digest.totalQuestions} سؤال محتاج رد"
                    textSize = 13.5f
                    setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.brand_primary))
                }
            )
        }
        head.addView(
            TextView(this).apply {
                text = "🔒 ملخص من رسايل ${dayLabel(digestWindow(digest))} — كله على جهازك."
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_secondary))
            }
        )
        b.digestContainer.addView(head)

        if (digest.rooms.isEmpty()) {
            renderEmptyState(window)
            return
        }

        for (room in digest.rooms) {
            val roomCard = card()
            val title = TextView(this).apply {
                text = "👤 ${room.title}"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_primary))
            }
            roomCard.addView(title)
            roomCard.addView(
                TextView(this).apply {
                    text = buildString {
                        append("${room.messageCount}")
                        if (room.approximate) append("+")
                        append(" رسالة")
                        if (room.incomingCount > 0) append(" • ${room.incomingCount} وصلتك")
                        if (room.outgoingCount > 0) append(" • ${room.outgoingCount} بعتها")
                    }
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_secondary))
                }
            )
            for (p in room.points) {
                roomCard.addView(
                    TextView(this).apply {
                        text = "• $p"
                        textSize = 13.5f
                        setPadding(dp(4), dp(3), dp(4), dp(2))
                        setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.text_primary))
                    }
                )
            }
            for (q in room.questions) {
                roomCard.addView(
                    TextView(this).apply {
                        text = "❓ $q"
                        textSize = 13.5f
                        setPadding(dp(4), dp(3), dp(4), dp(2))
                        setTextColor(ContextCompat.getColor(this@DigestActivity, R.color.brand_primary))
                    }
                )
            }
            // Open the conversation straight from the summary.
            val open = MaterialButton(
                this,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "افتح المحادثة"
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                Motion.pressable(this)
                setOnClickListener {
                    startActivity(
                        Intent(this@DigestActivity, ChatActivity::class.java)
                            .putExtra(ChatActivity.EXTRA_ROOM_HASH, room.roomHash)
                    )
                }
            }
            roomCard.addView(open)
            b.digestContainer.addView(roomCard)
        }
    }

    private fun digestWindow(digest: DailyDigest): DigestWindow =
        DigestWindow(digest.windowStartMs, digest.windowEndMs, digest.dayKey)

    private fun dayLabel(window: DigestWindow): String = try {
        SimpleDateFormat("EEEE، d MMMM", Locale("ar")).format(window.startMs)
    } catch (_: Throwable) {
        window.dayKey
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }
}
