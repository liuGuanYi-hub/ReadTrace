package com.example.readtrace.util

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DialogLifecycleAndPageEnterTest {

    @Test
    fun `showSafely auto-dismisses dialog when lifecycle owner is destroyed`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val dialog = Dialog(activity).apply {
            setContentView(View(activity))
        }

        val shown = DialogLifecycleHelper.showSafely(activity, dialog)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shown)
        assertTrue(dialog.isShowing)

        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
    }

    @Test
    fun `showSafely refuses to show dialog when activity is finishing`() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        activity.finish()
        val dialog = Dialog(activity).apply {
            setContentView(View(activity))
        }

        val shown = DialogLifecycleHelper.showSafely(activity, dialog)
        assertFalse(shown)
        assertFalse(dialog.isShowing)
    }

    @Test
    fun `playPageEnter keeps content visible on restore or shared transition`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val view = FrameLayout(activity).apply {
            alpha = 0.3f
            translationY = 48f
        }

        ViewAnimationHelper.playPageEnter(view, savedInstanceState = Bundle())
        assertEquals(1f, view.alpha, 0.001f)
        assertEquals(0f, view.translationY, 0.001f)

        view.alpha = 0.2f
        view.translationY = 36f
        ViewAnimationHelper.playPageEnter(view, savedInstanceState = null, skipAnimation = true)
        assertEquals(1f, view.alpha, 0.001f)
        assertEquals(0f, view.translationY, 0.001f)
    }
}
