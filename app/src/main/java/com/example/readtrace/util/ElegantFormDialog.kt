package com.example.readtrace.util

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.example.readtrace.R

/**
 * 🎨 优雅表单弹窗（详情页添加角色/大纲/地标/调整评分的统一组件）
 *
 * 设计语言与作品选择底板一致：
 * 1. 深色圆角玻璃容器 + hairline 描边；
 * 2. 标签式输入框（聚焦暖金描边）、多行自适应；
 * 3. 金色渐变保存胶囊 + 描边取消胶囊；
 * 4. 进场逐段渐入上浮与按钮弹性反馈。
 */
object ElegantFormDialog {

    class Field(
        val key: String,
        val label: String,
        val hint: String = "",
        val preset: String = "",
        val inputType: Int = InputType.TYPE_CLASS_TEXT,
        val minLines: Int = 1,
        val required: Boolean = false,
    )

    fun show(
        activity: Activity,
        title: String,
        confirmText: String = "保 存",
        fields: List<Field>,
        posterTheme: PaletteExtractorHelper.DetailPosterTheme? = null,
        onCancel: (() -> Unit)? = null,
        onConfirm: (values: Map<String, String>) -> Unit,
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val pt = posterTheme

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(20))
            if (pt != null) {
                val bg = if (pt.isLightCanvas) ColorUtils.blendARGB(pt.canvasColor, Color.WHITE, 0.36f)
                else ColorUtils.blendARGB(pt.canvasColor, Color.WHITE, 0.08f)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(22).toFloat()
                    setColor(bg)
                    setStroke(dp(1), pt.dividerColor)
                }
            } else {
                setBackgroundResource(R.drawable.bg_elegant_dialog)
            }
        }

        // 标题
        val titleView = TextView(activity).apply {
            text = title
            textSize = 16.5f
            setTextColor(pt?.inkPrimary ?: ThemeHelper.resolveColor(activity, R.attr.rtInk))
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.02f
        }
        container.addView(titleView)

        // 输入区
        val inputs = mutableMapOf<String, EditText>()
        val scroll = ScrollView(activity).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        scroll.addView(column)
        container.addView(scroll)

        fields.forEachIndexed { index, field ->
            val label = TextView(activity).apply {
                text = field.label
                textSize = 12.5f
                setTextColor(pt?.inkSecondary ?: ThemeHelper.resolveColor(activity, R.attr.rtMuted))
                setPadding(2, if (index == 0) 0 else dp(12), 0, dp(5))
            }
            column.addView(label)

            val input = EditText(activity).apply {
                hint = field.hint
                setText(field.preset)
                setTextSize(14f)
                setTextColor(pt?.inkPrimary ?: ThemeHelper.resolveColor(activity, R.attr.rtInk))
                setHintTextColor(pt?.inkTertiary ?: ThemeHelper.resolveColor(activity, R.attr.rtMuted))
                inputType = field.inputType
                minLines = field.minLines
                gravity = Gravity.TOP or Gravity.START
                if (pt != null) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(12).toFloat()
                        setColor(pt.chipFillColor)
                        setStroke(dp(1), pt.dividerColor)
                    }
                } else {
                    setBackgroundResource(R.drawable.bg_form_input)
                }
                setPadding(dp(13), dp(10), dp(13), dp(10))
            }
            inputs[field.key] = input
            column.addView(input)
        }

        // 按钮行
        val buttonRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(18), 0, 0)
        }
        fun button(text: String, confirm: Boolean): TextView = TextView(activity).apply {
            this.text = text
            gravity = Gravity.CENTER
            textSize = 14f
            isAllCaps = false
            if (confirm) {
                if (pt != null) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(999).toFloat()
                        setColor(pt.primaryButtonBg)
                    }
                    setTextColor(pt.primaryButtonText)
                } else {
                    setBackgroundResource(R.drawable.bg_chip_picker_selected)
                    setTextColor(ThemeHelper.resolveColor(activity, R.attr.rtChipSelectedText))
                }
                setTypeface(typeface, Typeface.BOLD)
            } else {
                if (pt != null) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(999).toFloat()
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(1), pt.chipStrokeColor)
                    }
                    setTextColor(pt.inkSecondary)
                } else {
                    setBackgroundResource(R.drawable.bg_chip_picker_idle)
                    setTextColor(ThemeHelper.resolveColor(activity, R.attr.rtChipIdleText))
                }
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginEnd = if (confirm) 0 else dp(10)
            }
            setOnClickListener { ViewAnimationHelper.playCardBounce(this) }
        }

        val btnCancel = button("取消", confirm = false)
        val btnConfirm = button(confirmText, confirm = true)
        buttonRow.addView(btnCancel)
        buttonRow.addView(btnConfirm)
        container.addView(buttonRow)

        val dialog = android.app.Dialog(activity).apply {
            requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            setContentView(container)
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(
                    (activity.resources.displayMetrics.widthPixels * 0.9f).toInt(),
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setGravity(Gravity.CENTER)
                setWindowAnimations(android.R.style.Animation_Dialog)
            }
        }

        // 进场动效：容器上浮 + 字段逐个渐入 + 按钮弹入
        container.alpha = 0f
        container.translationY = dp(28).toFloat()
        container.animate().alpha(1f).translationY(0f)
            .setDuration(MotionTokens.Duration.EMPHASIS)
            .setInterpolator(MotionTokens.Easing.ENTER)
            .start()
        fields.forEachIndexed { index, field ->
            val input = inputs.getValue(field.key)
            input.alpha = 0f
            input.translationY = dp(12).toFloat()
            input.animate().alpha(1f).translationY(0f)
                .setStartDelay(80L + index * 45L)
                .setDuration(MotionTokens.Duration.EMPHASIS)
                .setInterpolator(MotionTokens.Easing.ENTER)
                .start()
        }
        btnConfirm.scaleX = 0.6f
        btnConfirm.scaleY = 0.6f
        btnConfirm.animate().scaleX(1f).scaleY(1f)
            .setStartDelay(120L)
            .setDuration(MotionTokens.Duration.EMPHASIS)
            .setInterpolator(MotionTokens.Easing.PLAYFUL)
            .start()

        var confirmed = false
        dialog.setOnCancelListener {
            if (!confirmed) onCancel?.invoke()
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
            if (!confirmed) onCancel?.invoke()
        }
        btnConfirm.setOnClickListener {
            val missing = fields.firstOrNull { it.required && inputs.getValue(it.key).text.toString().trim().isEmpty() }
            if (missing != null) {
                // 校验失败的「摇头」抖动：三段 50ms 等长位移，
                // 取 INSTANT 档的一半——比"立刻"还要更快，三段加起来刚好 150ms
                val input = inputs.getValue(missing.key)
                val shake = MotionTokens.Duration.INSTANT / 2
                input.animate().translationX(-dp(6).toFloat()).setDuration(shake)
                    .withEndAction {
                        input.animate().translationX(dp(6).toFloat()).setDuration(shake)
                            .withEndAction { input.animate().translationX(0f).setDuration(shake).start() }
                            .start()
                    }
                    .start()
                Toast.makeText(activity, "请填写「${missing.label.substringAfter(" ")}」", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            confirmed = true
            val values = fields.associate { it.key to inputs.getValue(it.key).text.toString().trim() }
            dialog.dismiss()
            onConfirm(values)
        }

        if (!DialogLifecycleHelper.showSafely(activity, dialog)) {
            container.animate().cancel()
        }
    }
}
