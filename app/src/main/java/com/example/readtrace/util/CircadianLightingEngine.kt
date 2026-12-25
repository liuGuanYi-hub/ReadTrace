package com.example.readtrace.util

import android.content.Context
import android.graphics.Color
import java.util.Calendar

/**
 * 🌅 24h 昼夜四时自适应自然光色温系统 (Circadian Rhythm Lighting Engine)
 * 对标 Stripe Press / Cosmos / Apple 自然光感哲学：
 * - 根据用户所在地的真实系统时间自适应平滑漫射四时环境光晕；
 * - 四大时段：
 *   1. 🌅 清晨 DAWN (06:00 ~ 09:00)：晨曦温金与淡水蓝漫射 (唤醒感)
 *   2. ☀️ 正午 SOLAR (09:00 ~ 17:00)：高透纯白与莫兰迪灰青 (通透理智)
 *   3. 🌆 暮色 TWILIGHT (17:00 ~ 20:00)：紫霞暮色与落日橙金 (沉浸浪漫)
 *   4. 🌌 子夜 MIDNIGHT (20:00 ~ 06:00)：深邃曜黑、夜鹿靛青与极光青 (暗夜漫想)
 */
object CircadianLightingEngine {

    enum class CircadianPhase(
        val displayName: String,
        val emoji: String,
        val primaryColorHex: String,
        val secondaryColorHex: String,
        val ambientGlowHex: String,
    ) {
        DAWN("清晨", "晨", "#F3E7D3", "#EFEAE0", "#188C5B34"),
        SOLAR("白天", "昼", "#F5F2EB", "#ECE8E0", "#122C2A27"),
        TWILIGHT("傍晚", "暮", "#EADBD0", "#E8DFD6", "#18B34D34"),
        MIDNIGHT("夜晚", "夜", "#22201E", "#191715", "#1CD4B074"),
    }

    /**
     * 获取当前系统时间对应的四时时相
     */
    fun getCurrentPhase(): CircadianPhase {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (hour) {
            in 6..8 -> CircadianPhase.DAWN
            in 9..16 -> CircadianPhase.SOLAR
            in 17..19 -> CircadianPhase.TWILIGHT
            else -> CircadianPhase.MIDNIGHT
        }
    }

    /**
     * 获取当前四时的极光主色与辅色渐变
     */
    fun getCircadianGradientColors(phase: CircadianPhase = getCurrentPhase(), isDark: Boolean = false): IntArray =
        getCircadianColors(phase, isDark)

    fun getCircadianColors(phase: CircadianPhase = getCurrentPhase(), isDark: Boolean = false): IntArray {
        val c1 = Color.parseColor(phase.primaryColorHex)
        val c2 = Color.parseColor(phase.secondaryColorHex)
        return if (isDark) {
            // 夜间模式使用独立的低饱和深色色板，禁止复用白昼高亮度冰蓝/灰白
            when (phase) {
                CircadianPhase.DAWN -> intArrayOf(
                    Color.parseColor("#182132"),
                    Color.parseColor("#141926"),
                    Color.parseColor("#0D111A"),
                    Color.parseColor("#000000"),
                )
                CircadianPhase.SOLAR -> intArrayOf(
                    Color.parseColor("#141C29"),
                    Color.parseColor("#121722"),
                    Color.parseColor("#0C0F16"),
                    Color.parseColor("#000000"),
                )
                CircadianPhase.TWILIGHT -> intArrayOf(
                    Color.parseColor("#1A192D"),
                    Color.parseColor("#161524"),
                    Color.parseColor("#0E0E18"),
                    Color.parseColor("#000000"),
                )
                CircadianPhase.MIDNIGHT -> intArrayOf(
                    Color.parseColor("#132035"),
                    Color.parseColor("#121926"),
                    Color.parseColor("#0B0F17"),
                    Color.parseColor("#000000"),
                )
            }
        } else {
            intArrayOf(
                c1,
                c2,
                Color.parseColor("#EBF2FC"),
                Color.parseColor("#F2F2F7"),
            )
        }
    }

    /**
     * 获取四时环境光晕描述文案
     */
    fun getCircadianSummary(): String {
        val phase = getCurrentPhase()
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val minute = Calendar.getInstance().get(Calendar.MINUTE)
        val timeStr = String.format(java.util.Locale.US, "%02d:%02d", hour, minute)
        // 副标题只留文字：四时时相靠名称与时间区分，图标交给界面层按需渲染
        return "${phase.displayName} · $timeStr"
    }
}
