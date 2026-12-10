package com.wesal.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import com.wesal.chat.databinding.ViewEmptyStateBinding

/**
 * Premium UI helpers: motion (respecting system reduced-motion) and avatar gradients.
 * Everything here is visual-only and deliberately lightweight.
 */
object UiKit {

    /**
     * Fill the unified empty-state block (view_empty_state.xml).
     * Every empty screen in Wesal uses this one component, so the look
     * (icon circle + headline + one line + optional action) never drifts.
     */
    fun bindEmptyState(
        b: ViewEmptyStateBinding,
        icon: Int,
        title: String,
        sub: String = "",
        actionLabel: String = "",
        onAction: (() -> Unit)? = null
    ) {
        b.emptyIcon.setImageResource(icon)
        b.emptyTitle.text = title
        b.emptySub.text = sub
        b.emptySub.visibility = if (sub.isBlank()) View.GONE else View.VISIBLE
        if (actionLabel.isBlank() || onAction == null) {
            b.emptyAction.visibility = View.GONE
        } else {
            b.emptyAction.visibility = View.VISIBLE
            b.emptyAction.text = actionLabel
            b.emptyAction.setOnClickListener { onAction() }
            // The action may be bound after the screen-wide motion sweep,
            // so give it the press feedback explicitly.
            Motion.pressable(b.emptyAction)
        }
    }

    /** True when the user/system allows animations (animator duration scale > 0). */
    fun animationsEnabled(context: Context): Boolean {
        // Read at most every 2s: this runs on EVERY touch-down of every
        // pressable control, and a settings query per tap is pure jank.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - animCacheAt < 2_000L) return animCached
        val systemOk = try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        } catch (_: Throwable) {
            true
        }
        val result = if (!systemOk) {
            false
        } else {
            // In-app «تقليل الحركة» (settings) wins over everything else.
            try {
                !LocalStore(context).isReducedMotion()
            } catch (_: Throwable) {
                true
            }
        }
        animCacheAt = now
        animCached = result
        return result
    }

    /** Tactile press feedback toggle (settings; default on). */
    fun pressHapticsEnabled(context: Context): Boolean {
        // Same as animations: one pref read per touch, cached briefly.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - hapticsCacheAt < 2_000L) return hapticsCached
        val result = try {
            LocalStore(context).isPressHapticsEnabled()
        } catch (_: Throwable) {
            true
        }
        hapticsCacheAt = now
        hapticsCached = result
        return result
    }

    @Volatile private var animCacheAt = 0L
    @Volatile private var animCached = true
    @Volatile private var hapticsCacheAt = 0L
    @Volatile private var hapticsCached = true

    private fun shade(color: Int, factor: Float): Int {
        fun ch(v: Int) = (v * factor).toInt().coerceIn(0, 255)
        return Color.rgb(ch(Color.red(color)), ch(Color.green(color)), ch(Color.blue(color)))
    }

    /** Applies a rich two-tone diagonal gradient to a circular avatar TextView. */
    fun avatarGradient(tv: TextView, seed: String) {
        val base = LocalStore.avatarColorFor(seed)
        val bg = (tv.background?.mutate() as? GradientDrawable) ?: return
        bg.colors = intArrayOf(shade(base, 1.18f), shade(base, 0.78f))
        bg.orientation = GradientDrawable.Orientation.TL_BR
        tv.background = bg
    }

    /** Subtle entrance: fade + gentle rise. No-op when reduced motion is on. */
    fun animateEntrance(view: View, fromEnd: Boolean = false) {
        if (!animationsEnabled(view.context)) return
        view.alpha = 0f
        view.translationY = (if (fromEnd) 10f else 22f) * view.resources.displayMetrics.density
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    /** Gentle infinite pulse for "online" dots. Idempotent; cancel with [stopPulse]. */
    fun startPulse(view: View) {
        if (!animationsEnabled(view.context)) return
        val existing = view.getTag(R.id.wesal_pulse_animator) as? ValueAnimator
        if (existing?.isRunning == true) return
        val anim = ValueAnimator.ofFloat(1f, 1.35f, 1f).apply {
            duration = 1_600L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val v = it.animatedValue as Float
                view.scaleX = v
                view.scaleY = v
                view.alpha = 1.15f - (v - 1f) * 0.9f
            }
            start()
        }
        view.setTag(R.id.wesal_pulse_animator, anim)
    }

    fun stopPulse(view: View) {
        (view.getTag(R.id.wesal_pulse_animator) as? ValueAnimator)?.cancel()
        view.setTag(R.id.wesal_pulse_animator, null)
        view.scaleX = 1f
        view.scaleY = 1f
        view.alpha = 1f
    }

    /** Quick springy pop for send/mic morphs and primary taps. */
    fun pop(view: View) {
        if (!animationsEnabled(view.context)) return
        view.scaleX = 0.78f
        view.scaleY = 0.78f
        view.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(260L)
            .setInterpolator(OvershootInterpolator(2.2f))
            .start()
    }
}
