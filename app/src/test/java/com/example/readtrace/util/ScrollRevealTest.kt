package com.example.readtrace.util

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ScrollRevealTest {

    private fun buildHierarchy(containerVisible: Boolean = true): Triple<Activity, ScrollView, List<View>> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val scrollView = ScrollView(activity).apply {
            visibility = if (containerVisible) View.VISIBLE else View.GONE
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        val firstCard = View(activity)
        val goneCard = View(activity).apply { visibility = View.GONE }
        val secondCard = View(activity)

        content.addView(firstCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 300))
        content.addView(goneCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 200))
        content.addView(View(activity), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1200))
        content.addView(secondCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 300))
        scrollView.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        activity.setContentView(scrollView)
        shadowOf(Looper.getMainLooper()).idle()
        return Triple(activity, scrollView, listOf(firstCard, goneCard, secondCard))
    }

    private fun layoutCards(scrollView: ScrollView, contentHeight: Int, viewportHeight: Int) {
        val content = scrollView.getChildAt(0) as LinearLayout
        val firstCard = content.getChildAt(0)
        val goneCard = content.getChildAt(1)
        val spacer = content.getChildAt(2)
        val secondCard = content.getChildAt(3)
        scrollView.layout(0, 0, 1080, viewportHeight)
        content.layout(0, 0, 1080, contentHeight)
        firstCard.layout(0, 100, 1080, 400)
        goneCard.layout(0, 0, 0, 0)
        spacer.layout(0, 400, 1080, 1600)
        secondCard.layout(0, 1600, 1080, 1900)
    }

    @Test
    fun hiddenOnAttachRevealsWhenShownAndRechecked() {
        val (_, scrollView, targets) = buildHierarchy(containerVisible = false)
        val firstCard = targets[0]
        val goneCard = targets[1]
        val attachment = ScrollReveal.attach(scrollView, targets)!!

        // 隐藏期间 height=0 且不可见：卡片保持未揭幕，且 GONE 卡片不会被误判为已揭幕
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0f, firstCard.alpha, 0.001f)
        assertEquals(0f, goneCard.alpha, 0.001f)

        // 模拟切回展馆：可见并完成布局后调用 recheck(animate = false)
        scrollView.visibility = View.VISIBLE
        layoutCards(scrollView, contentHeight = 2000, viewportHeight = 1000)
        attachment.recheck(animate = false)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(1f, firstCard.alpha, 0.001f)
        assertEquals(0f, firstCard.translationY, 0.001f)
        assertEquals(0f, goneCard.alpha, 0.001f)
        assertEquals(0f, targets[2].alpha, 0.001f)

        attachment.detach()
    }

    @Test
    fun scrollingWhileDisabledSnapsEnteringCardsWithoutBlankGap() {
        val (_, scrollView, targets) = buildHierarchy(containerVisible = true)
        val secondCard = targets[2]
        layoutCards(scrollView, contentHeight = 2000, viewportHeight = 1000)

        val attachment = ScrollReveal.attach(scrollView, targets)!!
        shadowOf(Looper.getMainLooper()).idle()

        // 模拟正在滚动（HubFragment.setupScrollPerformance 调用 setEnabled(false)）
        attachment.setEnabled(false)
        assertEquals(0f, secondCard.alpha, 0.001f)

        // 滚动到第二张卡片进入视口，应立刻直接显现而不是留白等滚动停止
        scrollView.scrollTo(0, 800)
        val dispatchMethod = scrollView.viewTreeObserver.javaClass.getDeclaredMethod("dispatchOnScrollChanged").apply {
            isAccessible = true
        }
        dispatchMethod.invoke(scrollView.viewTreeObserver)
        assertEquals(1f, secondCard.alpha, 0.001f)
        assertEquals(0f, secondCard.translationY, 0.001f)

        attachment.detach()
    }
}
