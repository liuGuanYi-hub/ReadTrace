package com.example.readtrace.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.readtrace.R
import com.example.readtrace.data.UserPreferencesManager
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.ViewAnimationHelper
import java.lang.ref.WeakReference

/**
 * 首启隐私政策与用户协议弹窗及合规只读视窗。
 * 同意前拦截一切启动期自动联网；「关于阅痕」可随时重阅正文。
 */
object PrivacyConsentDialog {

    private var activeDialogRef: WeakReference<Dialog>? = null

    /** 纯判定：给定是否已同意状态，返回启动期是否允许自动联网 */
    internal fun shouldAllowStartupNetwork(accepted: Boolean): Boolean =
        UserPreferencesManager.shouldAllowStartupNetwork(accepted)

    fun showIfNeeded(
        activity: Activity,
        onAccepted: () -> Unit,
    ): Boolean {
        if (UserPreferencesManager.isPrivacyConsentAccepted(activity)) return false
        val existing = activeDialogRef?.get()
        if (existing?.isShowing == true && existing.ownerActivity === activity) return true
        showInternal(
            context = activity,
            ownerActivity = activity,
            readOnly = false,
            onAgree = {
                UserPreferencesManager.setPrivacyConsentAccepted(activity, true)
                onAccepted()
            },
            onDecline = {
                activity.finishAffinity()
            },
        )
        return true
    }

    fun showReadOnly(context: Context) {
        showInternal(
            context = context,
            ownerActivity = context as? Activity,
            readOnly = true,
            onAgree = {},
            onDecline = {},
        )
    }

    private fun showInternal(
        context: Context,
        ownerActivity: Activity?,
        readOnly: Boolean,
        onAgree: () -> Unit,
        onDecline: () -> Unit,
    ) {
        val dialog = Dialog(context)
        ownerActivity?.let { dialog.setOwnerActivity(it) }
        val view = LayoutInflater.from(context).inflate(R.layout.layout_dialog_privacy, null)
        dialog.setContentView(view)
        dialog.setCancelable(readOnly)
        dialog.setCanceledOnTouchOutside(readOnly)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxWidth = (420 * context.resources.displayMetrics.density).toInt()
            setLayout(
                minOf((context.resources.displayMetrics.widthPixels * 0.92).toInt(), maxWidth),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val btnAgree = view.findViewById<TextView>(R.id.btnPrivacyAgree)
        val btnDecline = view.findViewById<TextView>(R.id.btnPrivacyDecline)

        if (readOnly) {
            btnAgree.setText(R.string.privacy_dialog_close)
            btnDecline.visibility = View.GONE
        } else {
            btnAgree.setText(R.string.privacy_dialog_agree)
            btnDecline.visibility = View.VISIBLE
        }

        listOf(btnAgree, btnDecline).forEach { ViewAnimationHelper.attachSpringTouch(it) }

        btnAgree.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            dialog.dismiss()
            if (!readOnly) onAgree()
        }
        btnDecline.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            dialog.dismiss()
            onDecline()
        }
        dialog.setOnDismissListener {
            if (activeDialogRef?.get() === dialog) activeDialogRef = null
        }

        if (!readOnly) activeDialogRef = WeakReference(dialog)
        dialog.show()
    }
}
