package com.ricardo.mengfuqiao.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * 真震动触感（v2.1.4）。
 *
 * 此前只用 Compose [LocalHapticFeedback]（LongPress/TextHandleMove），
 * 它走 View.performHapticFeedback，受系统「触摸振动」开关与 OEM 策略影响：
 * vivo 等机型上该通道常被关/被弱化，表现为完全不震，且应用无 VIBRATE 权限、
 * 无 Vibrator 兜底。这里改走 Vibrator/VibratorManager + VibrationEffect 真震
 * （需 Manifest 的 android.permission.VIBRATE，普通权限免运行时申请），
 * 无振动器硬件时才回退 Compose haptic。
 *
 * 强度克制：点选短震、旋转过块轻震，并对过块震动做节流，
 * 快速旋转时不会连成一片嗡嗡声。
 */
class AppHaptics internal constructor(
    private val vibrator: Vibrator?,
    private val fallback: () -> Unit
) {
    private var lastTickMs: Long = 0L

    /** 点选确认（如点验证码复制）：明确的一下短震 */
    fun tap() {
        if (!vibrate(durationMs = 22L, amplitude = 110)) fallback()
    }

    /** 轻触反馈（如长按打开操作面板）：轻震一下（节流 45ms 防连震） */
    fun tick() {
        val now = System.currentTimeMillis()
        if (now - lastTickMs < 45L) return
        lastTickMs = now
        if (!vibrate(durationMs = 12L, amplitude = 70)) fallback()
    }

    private fun vibrate(durationMs: Long, amplitude: Int): Boolean {
        val v = vibrator ?: return false
        if (!v.hasVibrator()) return false
        return runCatching {
            val effect = if (v.hasAmplitudeControl()) {
                VibrationEffect.createOneShot(durationMs, amplitude)
            } else {
                VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            v.vibrate(effect)
            true
        }.getOrDefault(false)
    }
}

@Composable
fun rememberAppHaptics(): AppHaptics {
    val context = LocalContext.current
    val composeHaptic = LocalHapticFeedback.current
    return remember(context) {
        val vibrator: Vibrator? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                    as? VibratorManager
                manager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
        AppHaptics(vibrator) {
            composeHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
}
