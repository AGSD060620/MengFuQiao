package com.ricardo.mengfuqiao.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ricardo.mengfuqiao.ui.theme.GlassLevel
import com.ricardo.mengfuqiao.ui.theme.LaClaveDesign
import com.ricardo.mengfuqiao.ui.theme.LaClaveGlass
import com.ricardo.mengfuqiao.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 从顶部滑入的面板：锚定屏幕上方，下边两角圆角（[LaClaveDesign.radiusSheet]），
 * 点击遮罩或上滑拖拽关闭。底面为 Elevated 液态玻璃（与底部导航栏同质感、
 * 不透明度更高压住遮罩后的正文），内侧高光线贴自由的底边。
 */
@Composable
fun TopSheet(
    onDismissRequest: () -> Unit,
    content: @Composable () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val scope = rememberCoroutineScope()
    val dragOffsetY = remember { Animatable(0f) }
    val density = LocalDensity.current
    val isDark = LocalIsDarkTheme.current

    fun dismissAnimated() {
        visible = false
        scope.launch {
            kotlinx.coroutines.delay(240)
            onDismissRequest()
        }
    }

    Dialog(
        onDismissRequest = { dismissAnimated() },
        // decorFitsSystemWindows=false 让 ime insets 进入 Dialog 窗口，
        // 配合外层 imePadding，键盘弹出时面板限高避让、输入框不被挡
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(modifier = Modifier.fillMaxSize().imePadding()) {
            // 遮罩
            AnimatedVisibility(
                visible = visible,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(200))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = LaClaveGlass.scrimAlphaSheet))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { dismissAnimated() }
                )
            }
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(tween(300)) { -it } + fadeIn(tween(200)),
                exit = slideOutVertically(tween(240)) { -it } + fadeOut(tween(180)),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, dragOffsetY.value.roundToInt()) }
                        .liquidGlass(
                            isDark,
                            RoundedCornerShape(
                                bottomStart = LaClaveDesign.radiusSheet,
                                bottomEnd = LaClaveDesign.radiusSheet
                            ),
                            GlassLevel.Elevated,
                            highlightEdge = GlassHighlightEdge.Bottom
                        )
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { _, dragAmount ->
                                    val next = (dragOffsetY.value + dragAmount).coerceAtMost(0f)
                                    scope.launch { dragOffsetY.snapTo(next) }
                                },
                                onDragEnd = {
                                    val threshold = with(density) { 80.dp.toPx() }
                                    if (dragOffsetY.value < -threshold) {
                                        dismissAnimated()
                                    } else {
                                        scope.launch { dragOffsetY.animateTo(0f, tween(200)) }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch { dragOffsetY.animateTo(0f, tween(200)) }
                                }
                            )
                        }
                        .statusBarsPadding()
                        .padding(top = 12.dp, bottom = 8.dp)
                ) {
                    CompositionLocalProvider(
                        LocalContentColor provides
                            LaClaveGlass.tokens(isDark, GlassLevel.Elevated).contentColor
                    ) {
                        content()
                    }
                    // 底部拖拽把手
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 4.dp, bottom = 8.dp)
                            .background(
                                LaClaveGlass.tokens(isDark).mutedContentColor.copy(alpha = 0.4f),
                                RoundedCornerShape(2.dp)
                            )
                            .padding(horizontal = 24.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}
