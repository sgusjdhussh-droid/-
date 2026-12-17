package com.wesal.chat

import android.content.Intent
import android.content.res.ColorStateList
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
 *
 * The selector on top switches the stretch of days: yesterday, the last
 * seven days, or the last thirty.
 */
class DigestActivity : AppCompatActivity() {

    private lateinit var b: ActivityDigestBinding
    private var loading = false
    private var period: DigestPeriod = DigestPeriod.DAY

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(WesalTheme.themeRes(this))
        b = ActivityDigestBinding.inflate(layoutInflater)
        setContentView(b.root)
        // Android 15 draws edge to edge: keep the content clear of the
        // status bar and the gesture bar.
        SafeInsets.apply(b.root)
        Motion.pressAll(b.root)

        period = DigestPeriod.fromId(intent.getStringExtra(EXTRA_PERIOD))

        b.btnDigestBack.setOnClickListener { finish() }
        b.btnDigestRefresh.setOnClickListener { load(force = true) }
        b.btnPeriodDay.setOnClickListener { selectPeriod(DigestPeriod.DAY) }
        b.btnPeriodWeek.setOnClickListener { selectPeriod(DigestPeriod.WEEK) }
        b.btnPeriodMonth.setOnClickListener { selectPeriod(DigestPeriod.MONTH) }
        paintPeriodButtons()
        load(force = false)
    }

    override fun onResume() {
        super.onResume()
        NotificationHelper.cancelDigest(this)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun selectPeriod(next: DigestPeriod) {
        if (next == period && !loading) {
            load(force = true)
            return
        }
        period = next
        paintPeriodButtons()
        load(force = false)
    }

    /** The selected period is filled in; the others stay quiet. */
    private fun paintPeriodButtons() {
        val buttons = mapOf(
            DigestPeriod.DAY to b.btnPeriodDay,
            DigestPeriod.WEEK to b.btnPeriodWeek,
            DigestPeriod.MONTH to b.btnPeriodMonth
        )
        for ((id, button) in buttons) {
            val selected = id == period
            button.backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.brand_primary else R.color.bg_pill
                )
            )
            button.strokeColor = ColorStateList.valueOf(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.brand_primary else R.color.divider
                )
            )
            button.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.brand_on_primary else R.color.text_primary
                )
            )
        }
    }

    private fun load(force: Boolean) {
        if (loading) return
        loading = true
        b.btnDigestRefresh.isEnabled = false
        lifecycleScope.launch {
            val digest = withContext(Dispatchers.IO) {
                val stored = if (force) null else DigestEngine.storedDigest(this@DigestActivity, period)
                // Opening the screen must never mark the period as
                // summarized — that would cancel tonight's notification.
                stored ?: DigestEngine.buildAndStore(
                    this@DigestActivity,
                    period,
                    force = true,
                    markProduced = false
                )
            }
            loading = false
            b.btnDigestRefresh.isEnabled = true
            if (digest == null) {
                // Nothing could be produced (should not happen) — show the
                // same honest empty state instead of an empty screen.
                render(
                    DailyDigestBuilder.build(
                        emptyList(),
                        currentWindow(),
                        period = period
                    )
                )
            } else {
                render(digest)
            }
        }
    }

    /** The window of the selected period, right now. */
    private fun currentWindow(): DigestWindow =
        DigestWindows.windowFor(period, System.currentTimeMillis())

    private fun renderEmptyState(window: DigestWindow) {
        b.digestContainer.addView(
            TextView(this).apply {
                text = "🌙\nمفيش رسايل محفوظة عندك في ${period.title.replace("ملخص ", "")}\n\n" +
                    "الملخص بيتعمل من الرسايل المخزّنة على جهازك بس — " +
                    "لو فتحت المحادثات، هتلاقيها هنا."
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
        b.tvDigestTitle.text = "📋 ${period.title}"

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
                text = "🔒 ملخص من رسايل ${dayLabel(window)} — كله على جهازك."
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
                minHeight = dp(48)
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
        DigestWindow(digest.windowStartMs, digest.windowEndMs, digest.dayKey, digest.period.days)

    private fun dayLabel(window: DigestWindow): String = try {
        val format = if (window.days > 1) "d MMMM" else "EEEE، d MMMM"
        SimpleDateFormat(format, Locale("ar")).format(window.startMs) +
            (if (window.days > 1) " — ${SimpleDateFormat("d MMMM", Locale("ar")).format(window.endMs - 1)}" else "")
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

    companion object {
        /** Opens the summary for a specific period ("day" | "week" | "month"). */
        const val EXTRA_PERIOD = "extra_digest_period"
    }
}
