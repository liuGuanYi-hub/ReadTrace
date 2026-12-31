package com.example.readtrace.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.example.readtrace.ChangelogActivity
import com.example.readtrace.R
import com.example.readtrace.util.CrashReporter
import com.example.readtrace.util.ElegantConfirmDialog
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.MotionTokens
import com.example.readtrace.util.ViewAnimationHelper

/**
 * 关于阅痕 · 品牌与精神档案微视窗 (About ReadTrace Modal)
 */
object AboutAppBottomSheet {

    fun show(context: Context) {
        val dialog = Dialog(context)
        val view = LayoutInflater.from(context).inflate(R.layout.layout_dialog_about, null)
        dialog.setContentView(view)

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            val maxWidth = (420 * context.resources.displayMetrics.density).toInt()
            setLayout(
                minOf((context.resources.displayMetrics.widthPixels * 0.92).toInt(), maxWidth),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // 读取真实版本信息
        val tvVersionBadge = view.findViewById<TextView>(R.id.tvAboutVersionBadge)
        runCatching {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            val vName = pInfo.versionName ?: "1.0.13"
            val vCode = pInfo.longVersionCode
            "v$vName · Code $vCode"
        }.onSuccess { versionDesc ->
            tvVersionBadge.text = versionDesc
        }.onFailure {
            tvVersionBadge.text = "v1.0.13 · 正式发布版"
        }

        // T3.4：长按版本徽标导出本地崩溃日志（隐藏入口，不占面板空间；无记录时给出空态提示）
        tvVersionBadge.setOnLongClickListener {
            HapticFeedbackEngine.lightClick(context)
            val shareIntent = CrashReporter.buildShareIntent(context)
            if (shareIntent == null) {
                Toast.makeText(context, "暂无崩溃记录", Toast.LENGTH_SHORT).show()
            } else {
                context.startActivity(Intent.createChooser(shareIntent, "导出崩溃日志"))
            }
            true
        }

        // 图标弹跳微动效
        val ivLogo = view.findViewById<ImageView>(R.id.ivAboutLogo)
        ivLogo.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            ivLogo.animate()
                .scaleX(1.18f).scaleY(1.18f)
                .setDuration(MotionTokens.Duration.INSTANT)
                .withEndAction {
                    // 回弹收尾：EMPHASIS(过冲 1.2) 给一点点"活气"而不轻浮
                    ivLogo.animate().scaleX(1.0f).scaleY(1.0f)
                        .setDuration(MotionTokens.Duration.QUICK)
                        .setInterpolator(MotionTokens.Easing.EMPHASIS)
                        .start()
                }.start()
        }

        val btnChangelog = view.findViewById<View>(R.id.btnAboutChangelog)
        val btnWhatsNew = view.findViewById<View>(R.id.btnAboutWhatsNew)
        val btnCheckUpdate = view.findViewById<View>(R.id.btnAboutCheckUpdate)
        val btnDismiss = view.findViewById<View>(R.id.btnAboutDismiss)
        val btnPrivacy = view.findViewById<View>(R.id.btnAboutPrivacy)
        val btnAccountData = view.findViewById<View>(R.id.btnAboutAccountData)

        listOf(ivLogo, btnChangelog, btnWhatsNew, btnCheckUpdate, btnDismiss, btnPrivacy, btnAccountData).forEach {
            ViewAnimationHelper.attachSpringTouch(it)
        }

        btnPrivacy.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            PrivacyConsentDialog.showReadOnly(context)
        }

        btnAccountData.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            showAccountDataGuide(context)
        }

        btnChangelog.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            dialog.dismiss()
            context.startActivity(ChangelogActivity.createIntent(context))
        }

        btnCheckUpdate.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            dialog.dismiss()
            val activity = context as? android.app.Activity
            if (activity != null) {
                AppUpdateDialog.checkAndShow(activity, manual = true)
            } else {
                context.startActivity(ChangelogActivity.createIntent(context))
            }
        }

        btnWhatsNew.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            dialog.dismiss()
            // 统一复用 WhatsNewBottomSheet（极简 3 条圆点要点）
            WhatsNewBottomSheet.showLatest(context)
        }

        btnDismiss.setOnClickListener {
            HapticFeedbackEngine.lightClick(context)
            dialog.dismiss()
        }

        dialog.show()
    }

    /** 合规入口：区分「本地访客清空设备数据」与「云账号服务端注销（DELETE /auth/account）」 */
    private fun showAccountDataGuide(context: Context) {
        val message =
            "1. 本地访客模式：全部作品、笔记与偏好保存在本机，可前往「备份与导出」执行二次确认清空本地数据。\n\n" +
                "2. 云端账号模式：支持通过账号注销接口彻底删除云端档案、会话与同步记录，不保留影子副本。\n\n" +
                "3. 隐私政策与注销说明：可随时在「关于阅痕」中重阅。"
        val activity = context as? android.app.Activity ?: return
        ElegantConfirmDialog.show(
            activity = activity,
            title = "账号与数据管理",
            message = message,
            confirmText = "前往备份与清空",
            cancelText = "关闭",
            onConfirm = {
                activity.startActivity(Intent(activity, com.example.readtrace.BackupActivity::class.java))
            },
        )
    }
}
