package com.ricardo.mengfuqiao.ui.auth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.security.BiometricAuthHelper
import com.ricardo.mengfuqiao.core.security.BiometricHardwareType
import com.ricardo.mengfuqiao.core.security.VaultAuthState
import com.ricardo.mengfuqiao.ui.components.MengFuQiaoLogo
import com.ricardo.mengfuqiao.ui.components.jellyClickable
import com.ricardo.mengfuqiao.ui.theme.ExemptLargeOnlyFontScale
import kotlinx.coroutines.delay

internal val FaceIdIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "FaceIdMinimal",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        val stroke = SolidColor(Color.White)
        path(
            fill = null,
            stroke = stroke,
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // 四角定位框
            moveTo(3.5f, 8.2f); verticalLineTo(5.8f); quadTo(3.5f, 3.5f, 5.8f, 3.5f); horizontalLineTo(8.2f)
            moveTo(15.8f, 3.5f); horizontalLineTo(18.2f); quadTo(20.5f, 3.5f, 20.5f, 5.8f); verticalLineTo(8.2f)
            moveTo(3.5f, 15.8f); verticalLineTo(18.2f); quadTo(3.5f, 20.5f, 5.8f, 20.5f); horizontalLineTo(8.2f)
            moveTo(15.8f, 20.5f); horizontalLineTo(18.2f); quadTo(20.5f, 20.5f, 20.5f, 18.2f); verticalLineTo(15.8f)
            // 双眼
            moveTo(9f, 8.8f); verticalLineTo(10.6f)
            moveTo(15f, 8.8f); verticalLineTo(10.6f)
            // 鼻梁与温和微笑弧线
            moveTo(12f, 8.8f); verticalLineTo(12.2f); quadTo(12f, 13.4f, 10.6f, 13.4f)
            moveTo(8.8f, 15.6f); quadTo(12f, 18.2f, 15.2f, 15.6f)
        }
    }.build()
}

/**
 * 梦浮桥验证页：按用户展示图重做。
 * 深色为图示效果（纯黑底白线），浅色反色（白底黑线），跟随主题。
 * 功能不变：指纹图标与九宫格圆点都触发指纹+锁屏密码系统弹窗。
 */
@Composable
fun AuthSplashScreen(
    isDark: Boolean,
    skipAnimation: Boolean,
    autoTriggerBiometric: Boolean,
    disableTrigger: Boolean,
    onTriggerBiometric: () -> Unit,
    onOpenLockScreenKeypad: () -> Unit,
    onUseLegacyMaster: () -> Unit = {},
    onResetVault: () -> Unit = {},
    authState: VaultAuthState = VaultAuthState.FRESH_SETUP
) {
    val context = LocalContext.current
    val hardwareType = remember(context) { BiometricAuthHelper.resolveHardwareType(context) }
    var showPrompt by remember(skipAnimation) { mutableStateOf(skipAnimation) }

    LaunchedEffect(skipAnimation) {
        if (!skipAnimation) {
            delay(200L)
            showPrompt = true
            if (autoTriggerBiometric) {
                delay(320L)
                onTriggerBiometric()
            }
        }
    }

    val background = if (isDark) Color.Black else Color.White
    val primary = if (isDark) Color.White else Color.Black
    val secondary = if (isDark) Color(0xFF9A9AA3) else Color(0xFF6B6B73)

    ExemptLargeOnlyFontScale {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(background)
                .clickable(
                    enabled = showPrompt && !disableTrigger,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    onTriggerBiometric()
                }
        ) {
            val slideUpEase = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
            AnimatedVisibility(
                visible = showPrompt,
                enter = fadeIn(tween(420, easing = slideUpEase)) +
                    slideInVertically(tween(420, easing = slideUpEase)) { it / 8 },
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 32.dp)
                ) {
                    Spacer(modifier = Modifier.height(72.dp))

                    MengFuQiaoLogo(
                        color = primary,
                        modifier = Modifier.size(width = 132.dp, height = 92.dp)
                    )
                    Spacer(modifier = Modifier.height(26.dp))
                    Text(
                        text = "梦浮桥",
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                        color = primary
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "密码密钥管理器",
                            fontSize = 16.sp,
                            color = secondary
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    val promptLabel = when (authState) {
                        VaultAuthState.DEVICE_BOUND -> when (hardwareType) {
                            BiometricHardwareType.FINGERPRINT -> "请验证指纹以进入应用"
                            BiometricHardwareType.FACE -> "请验证面容以进入应用"
                            BiometricHardwareType.NONE -> "请验证锁屏密码以进入应用"
                        }
                        VaultAuthState.LEGACY_MASTER_TRANSITION,
                        VaultAuthState.LEGACY_KEYWRAP_TRANSITION ->
                            "一次性过渡：验证后只用指纹和锁屏密码"
                        VaultAuthState.FRESH_SETUP ->
                            "首次使用：验证指纹或锁屏密码创建保险库"
                        VaultAuthState.BROKEN ->
                            "设备认证绑定已失效，只能用加密备份恢复"
                    }
                    Text(
                        text = promptLabel,
                        fontSize = 19.sp,
                        color = primary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(52.dp))

                    // 指纹图标（右下带小锁），点击触发系统验证弹窗
                    Box(
                        modifier = Modifier
                            .size(84.dp)
                            .jellyClickable(enabled = !disableTrigger) { onTriggerBiometric() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (hardwareType == BiometricHardwareType.FACE) {
                                FaceIdIcon
                            } else {
                                Icons.Rounded.Fingerprint
                            },
                            contentDescription = if (hardwareType == BiometricHardwareType.FACE) {
                                "面容识别验证"
                            } else {
                                "指纹识别验证"
                            },
                            tint = primary,
                            modifier = Modifier.size(76.dp)
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = (-6).dp, y = (-4).dp)
                                .size(26.dp)
                                .background(background),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(30.dp))
                    Text(
                        text = when (hardwareType) {
                            BiometricHardwareType.FACE -> "看向手机完成验证"
                            BiometricHardwareType.NONE -> "使用锁屏密码验证"
                            else -> "轻触指纹传感器"
                        },
                        fontSize = 15.sp,
                        color = secondary
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    // 九宫格圆点：锁屏密码入口（同一系统弹窗内可选锁屏密码）
                    NineDotsIcon(
                        color = primary.copy(alpha = 0.85f),
                        modifier = Modifier
                            .size(52.dp)
                            .jellyClickable(enabled = !disableTrigger) { onOpenLockScreenKeypad() }
                    )

                    // 次选入口仅在对应状态出现：过渡期旧主密码 / 绑定损坏时重置恢复
                    if (authState == VaultAuthState.LEGACY_MASTER_TRANSITION) {
                        Spacer(modifier = Modifier.height(26.dp))
                        Text(
                            text = "输入旧主密码（一次性过渡）",
                            fontSize = 15.sp,
                            color = secondary,
                            modifier = Modifier.jellyClickable(enabled = !disableTrigger) {
                                onUseLegacyMaster()
                            }
                        )
                    }
                    if (authState == VaultAuthState.BROKEN) {
                        Spacer(modifier = Modifier.height(26.dp))
                        Text(
                            text = "重置保险库并用备份恢复",
                            fontSize = 15.sp,
                            color = secondary,
                            modifier = Modifier.jellyClickable(enabled = !disableTrigger) {
                                onResetVault()
                            }
                        )
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = secondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "端到端本地加密 · 安全保护",
                            fontSize = 14.sp,
                            color = secondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NineDotsIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val radius = size.minDimension * 0.075f
        val step = size.minDimension / 3f
        for (row in 0..2) {
            for (col in 0..2) {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = Offset(step * col + step / 2f, step * row + step / 2f)
                )
            }
        }
    }
}
