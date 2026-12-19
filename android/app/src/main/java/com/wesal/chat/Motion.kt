package com.wesal.chat

import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * Wesal motion tokens — one system for the whole app.
 *
 * Rules (design spec):
 *  - Every animation ≤ 250ms unless it carries meaning.
 *  - Spring, never linear, for anything touched.
 *  - Motion starts where the finger is (bubbles pop from the bottom edge).
 *  - Only transform + opacity are animated (60fps or nothing).
 *  - Everything here is a no-op when the system reduced-motion setting is on.
 */
object Motion {

    // Durations (ms)
    const val POP_MS = 180L        // sending a bubble
    const val RECEIVE_MS = 160L    // receiving a bubble
    const val ENTER_MS = 260L      // opening a chat / hero image
    const val MENU_MS = 200L       // menus growing from their anchor
    const val REACTION_MS = 220L   // reaction pop
    const val BADGE_MS = 300L      // badge bounce (once)

    /** cubic-bezier(.2,.9,.3,1.2) ≈ spring with a gentle overshoot. */
    fun spring(): OvershootInterpolator = OvershootInterpolator(1.15f)

    fun easeInOut(): AccelerateDecelerateInterpolator = AccelerateDecelerateInterpolator()

    private fun enabled(view: View): Boolean = UiKit.animationsEnabled(view.context)

    private fun dp(view: View, v: Float): Float = v * view.resources.displayMetrics.density

    /** My message leaving: pops from the bottom edge, scale .9 → 1. */
    fun popOut(view: View) {
        if (!enabled(view)) return
        view.alpha = 0f
        view.translationY = dp(view, 8f)
        view.scaleX = 0.9f
        view.scaleY = 0.9f
        view.animate()
            .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(POP_MS)
            .setInterpolator(spring())
            .start()
    }

    /**
     * Send pulse («حبرة وقعت في ماء»): my bubble lands with a tiny swell —
     * scale .82 → 1.05 → 1 — instead of a plain pop.
     */
    fun inkDrop(view: View) {
        if (!enabled(view)) return
        view.alpha = 0f
        view.translationY = dp(view, 10f)
        view.scaleX = 0.82f
        view.scaleY = 0.82f
        view.animate()
            .alpha(1f).translationY(0f).scaleX(1.05f).scaleY(1.05f)
            .setDuration(120L)
            .setInterpolator(easeInOut())
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f)
                    .setDuration(150L).setInterpolator(spring()).start()
            }
            .start()
        if (UiKit.pressHapticsEnabled(view.context)) {
            try {
                view.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK)
            } catch (_: Throwable) {
            }
        }
    }

    /** Incoming message: fade + 8dp slide, ease-out, no overshoot. */
    fun slideIn(view: View) {
        if (!enabled(view)) return
        view.alpha = 0f
        view.translationY = dp(view, 8f)
        view.animate()
            .alpha(1f).translationY(0f)
            .setDuration(RECEIVE_MS)
            .setInterpolator(easeInOut())
            .start()
    }

    /** Long-press "breathing": the bubble leans into your finger (scale 1.03 + haptic). */
    fun breathe(view: View) {
        try {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        } catch (_: Throwable) {
        }
        if (!enabled(view)) return
        view.animate().cancel()
        view.animate()
            .scaleX(1.03f).scaleY(1.03f)
            .setDuration(110L)
            .setInterpolator(easeInOut())
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }
            .start()
    }

    /** Failed send: a small horizontal shake so the eye catches it. */
    fun shake(view: View) {
        if (!enabled(view)) return
        val d = dp(view, 5f)
        view.animate().cancel()
        view.translationX = 0f
        view.animate()
            .translationX(-d).setDuration(45L)
            .withEndAction {
                view.animate().translationX(d).setDuration(70L)
                    .withEndAction {
                        view.animate().translationX(0f).setDuration(55L).start()
                    }.start()
            }.start()
    }

    /** Screen / hero entrance: 0.98 → 1 scale with a fade, spring-settled. */
    fun enterScreen(view: View) {
        if (!enabled(view)) return
        view.alpha = 0f
        view.scaleX = 0.98f
        view.scaleY = 0.98f
        view.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(ENTER_MS)
            .setInterpolator(spring())
            .start()
    }

    /** Hero image entrance: grows from its thumbnail feel (0.92 → 1). */
    fun heroIn(view: View) {
        if (!enabled(view)) return
        view.alpha = 0f
        view.scaleX = 0.92f
        view.scaleY = 0.92f
        view.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(ENTER_MS)
            .setInterpolator(spring())
            .start()
    }

    /** 3D-feel press: squish on touch-down, spring back on release. Never consumes the click. */
    fun pressable(view: View) {
        if (view.getTag(R.id.tag_motion_pressable) == true) return
        view.setTag(R.id.tag_motion_pressable, true)
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (enabled(v)) {
                        v.animate().cancel()
                        v.animate().scaleX(0.9f).scaleY(0.9f).alpha(0.88f)
                            .setDuration(90L).setInterpolator(easeInOut()).start()
                        if (UiKit.pressHapticsEnabled(v.context)) {
                            try {
                                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (enabled(v)) {
                        v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(220L).setInterpolator(spring()).start()
                    }
                }
            }
            false
        }
    }

    /**
     * Web-style hover/ripple: a soft theme ripple foreground so rows and
     * cards visibly answer the finger (the CSS :active of Wesal).
     */
    fun ripple(view: View, borderless: Boolean = false) {
        try {
            val attr = if (borderless) {
                android.R.attr.selectableItemBackgroundBorderless
            } else {
                android.R.attr.selectableItemBackground
            }
            val tv = android.util.TypedValue()
            if (view.context.theme.resolveAttribute(attr, tv, true)) {
                view.foreground = androidx.core.content.ContextCompat.getDrawable(view.context, tv.resourceId)
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Give an already-shown dialog the same press treatment. Call AFTER
     * `dialog.show()` — deliberately listener-free so it can never clobber
     * a dialog's own OnShow/OnDismiss handlers.
     */
    fun adorn(dialog: android.app.Dialog) {
        try {
            dialog.window?.decorView?.let { pressAll(it) }
        } catch (_: Throwable) {
        }
    }

    /**
     * App-wide press feedback (the CSS `:active` of Wesal): walks the whole
     * view tree once and gives every tappable leaf control the squish +
     * spring-back + haptic treatment. Safe by construction:
     *  - never touches views tagged tag_motion_protected (hold-to-record
     *    strip, drawing canvas, custom gestures…) or non-clickable views;
     *  - never touches text fields, seek bars, scroll containers or
     *    RecyclerViews (rows get ripple + adapter-level feedback instead);
     *  - never touches near-full-screen tap zones (status paging etc.);
     *  - when a container and its child are both clickable, only the
     *    innermost control squishes (no double-scale).
     * Idempotent — already-treated views are skipped via the tag guard.
     */
    fun pressAll(root: android.view.View) {
        root.post {
            try {
                val area = root.width.toLong() * root.height.toLong()
                pressTree(root, area, root.width)
            } catch (_: Throwable) {
            }
        }
    }

    private fun pressTree(v: android.view.View, rootArea: Long, rootWidth: Int) {
        if (v is androidx.recyclerview.widget.RecyclerView) return
        if (v is android.widget.EditText || v is android.widget.SeekBar) return
        if (v is android.widget.ScrollView || v is android.widget.HorizontalScrollView) {
            // still descend: buttons inside a scroll area deserve feedback
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) pressTree(v.getChildAt(i), rootArea, rootWidth)
            }
            return
        }
        if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) pressTree(v.getChildAt(i), rootArea, rootWidth)
        }
        if (!v.isClickable) return
        if (v.getTag(R.id.tag_motion_protected) == true) return
        if (v.getTag(R.id.tag_motion_pressable) == true) return
        if (hasClickableDescendant(v)) return
        val area = v.width.toLong() * v.height.toLong()
        if (rootArea > 0 && area > rootArea * 55 / 100) return
        // Wide rows (menu entries, settings lines) answer with a ripple —
        // squishing a full-width row looks wrong; compact controls squish.
        if (rootWidth > 0 && v.width > rootWidth * 62 / 100) {
            ripple(v)
        } else {
            pressable(v)
        }
    }

    private fun hasClickableDescendant(v: android.view.View): Boolean {
        if (v !is android.view.ViewGroup) return false
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i)
            if (c.isClickable || hasClickableDescendant(c)) return true
        }
        return false
    }

    /** Quick pop for reactions / badges. */
    fun pop(view: View) {
        if (!enabled(view)) return
        view.scaleX = 0.6f
        view.scaleY = 0.6f
        view.animate()
            .scaleX(1f).scaleY(1f)
            .setDuration(REACTION_MS)
            .setInterpolator(spring())
            .start()
    }
}
