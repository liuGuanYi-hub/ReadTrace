package com.example.readtrace.util

import android.view.View
import android.view.ViewTreeObserver
import android.widget.ScrollView

/**
 * 滚动进场动效：目标 View 进入 ScrollView 视口时渐入上浮（每个 View 仅播放一次，同屏依次错峰）
 */
object ScrollReveal {

    class Attachment internal constructor(
        private val scrollView: ScrollView,
        private val observer: ViewTreeObserver,
        private val listener: ViewTreeObserver.OnScrollChangedListener,
        private val layoutListener: View.OnLayoutChangeListener,
        private val targets: List<View>,
        private val revealed: MutableSet<View>,
        private val check: (animate: Boolean) -> Unit,
    ) {
        private var enabled = true
        private var detached = false

        /** Defer reveal animations while a page is actively scrolling, without leaving cards blank. */
        fun setEnabled(value: Boolean) {
            if (detached || enabled == value) return
            enabled = value
            if (!value) {
                // Finish any in-flight reveal immediately so scrolled content never lingers half-hidden.
                revealed.forEach { target ->
                    target.animate().cancel()
                    target.alpha = 1f
                    target.translationY = 0f
                }
            } else {
                scrollView.post { check(true) }
            }
        }

        /** Re-evaluate viewport visibility after hidden->shown transitions or layout changes. */
        fun recheck(animate: Boolean = true) {
            if (detached) return
            scrollView.post { check(animate && enabled) }
        }

        fun detach() {
            if (detached) return
            detached = true
            enabled = false
            if (observer.isAlive) observer.removeOnScrollChangedListener(listener)
            scrollView.removeOnLayoutChangeListener(layoutListener)
            targets.forEach { it.animate().cancel() }
        }

        internal fun isEnabled(): Boolean = enabled && !detached
        internal fun isDetached(): Boolean = detached
    }

    fun attach(scrollView: ScrollView, targets: List<View>): Attachment? {
        if (targets.isEmpty()) return null
        val revealed = mutableSetOf<View>()
        val density = targets[0].resources.displayMetrics.density
        lateinit var attachment: Attachment

        targets.forEach {
            it.alpha = 0f
            it.translationY = 36f * density
        }

        fun contentRoot(): View = scrollView.getChildAt(0)

        fun View.offsetToRoot(): Int {
            var offset = 0
            var current: View? = this
            while (current != null && current !== contentRoot()) {
                offset += current.top
                current = current.parent as? View
            }
            return offset
        }

        fun check(animate: Boolean) {
            // Skip while detached or not yet laid out/visible so cards never get stuck or prematurely revealed.
            if (attachment.isDetached() || scrollView.height <= 0 || !scrollView.isShown) return
            val threshold = scrollView.scrollY + scrollView.height - 60
            var stagger = 0
            val shouldAnimate = animate && attachment.isEnabled()
            targets.filter { it !in revealed && it.visibility == View.VISIBLE }.forEach { v ->
                if (v.offsetToRoot() <= threshold) {
                    revealed += v
                    if (shouldAnimate) {
                        v.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setStartDelay(stagger * 50L)
                            .setDuration(MotionTokens.Duration.CINEMATIC)
                            .setInterpolator(MotionTokens.Easing.ENTER)
                            .start()
                        stagger++
                    } else {
                        v.animate().cancel()
                        v.alpha = 1f
                        v.translationY = 0f
                    }
                }
            }
        }

        val observer = scrollView.viewTreeObserver
        val listener = ViewTreeObserver.OnScrollChangedListener {
            // While actively scrolling, snap newly entered targets straight to visible instead of leaving blank space.
            check(attachment.isEnabled())
        }
        val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // 等整轮父子 layout 全部结束后再检测，避免子 View 尚未完成 layout（top 仍为 0）时误判进入视口
            scrollView.post {
                if (!attachment.isDetached() && scrollView.height > 0 && scrollView.isShown) {
                    check(attachment.isEnabled())
                }
            }
        }
        attachment = Attachment(scrollView, observer, listener, layoutListener, targets, revealed, ::check)
        observer.addOnScrollChangedListener(listener)
        scrollView.addOnLayoutChangeListener(layoutListener)
        scrollView.post { check(true) }
        return attachment
    }
}
