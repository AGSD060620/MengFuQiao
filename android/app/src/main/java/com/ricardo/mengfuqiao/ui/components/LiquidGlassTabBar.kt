package com.ricardo.mengfuqiao.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.ui.state.MainTab

private data class GlassTab(
    val tab: MainTab,
    val label: String,
    val icon: ImageVector
)

private val GlassTabs = listOf(
    GlassTab(MainTab.HOME, "密码", Icons.Rounded.Lock),
    GlassTab(MainTab.VAULT, "保险库", Icons.Rounded.Shield),
    GlassTab(MainTab.SETTINGS, "我", Icons.Rounded.Person)
)

/**
 * 液态玻璃底部导航栏。
 *
 * Android Compose 没有系统级背景折射，这里用多层叠加逼近玻璃质感：
 * 半透明磨砂渐变底 + 顶部高光描边 + 内侧高光线 + 柔和投影，
 * 选中态是一颗玻璃胶囊指示器以近临界阻尼 spring 平滑滑动（只位移、不形变）。
 * 无拖拽、无拉伸回弹，只保留点击切换与克制的按压反馈。
 */
@Composable
fun LiquidGlassTabBar(
    activeTab: MainTab,
    isDark: Boolean,
    onSelectTab: (MainTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val barShape = RoundedCornerShape(34.dp)
    val indicatorShape = RoundedCornerShape(28.dp)

    // 玻璃底：上亮下沉的磨砂渐变，深浅主题分别调过透明度
    val glassBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color(0xFF454545).copy(alpha = 0.62f),
                Color(0xFF333333).copy(alpha = 0.55f),
                Color(0xFF262626).copy(alpha = 0.60f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.78f),
                Color.White.copy(alpha = 0.55f),
                Color(0xFFF1F1F1).copy(alpha = 0.62f)
            )
        )
    }
    // 描边：顶部一条高光，向下迅速衰减，模拟玻璃边缘的反光
    val edgeBrush = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(
                Color.White.copy(alpha = 0.38f),
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.04f)
            )
        } else {
            listOf(
                Color.White.copy(alpha = 0.95f),
                Color(0xFF0D0D0D).copy(alpha = 0.06f),
                Color(0xFF0D0D0D).copy(alpha = 0.10f)
            )
        }
    )
    // 内侧高光线：贴在顶边内侧的一道细光
    val innerHighlightBrush = Brush.horizontalGradient(
        colors = listOf(
            Color.Transparent,
            Color.White.copy(alpha = if (isDark) 0.35f else 0.85f),
            Color.Transparent
        )
    )
    // 选中玻璃胶囊：比底更实、带自己的高光描边
    val indicatorBrush = if (isDark) {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.20f),
                Color.White.copy(alpha = 0.11f)
            )
        )
    } else {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.95f),
                Color(0xFFF4F4F4).copy(alpha = 0.88f)
            )
        )
    }
    val indicatorEdgeBrush = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(
                Color.White.copy(alpha = 0.42f),
                Color.White.copy(alpha = 0.08f)
            )
        } else {
            listOf(
                Color.White.copy(alpha = 1f),
                Color(0xFF0D0D0D).copy(alpha = 0.07f)
            )
        }
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 22.dp)
            .padding(top = 6.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .shadow(
                    elevation = if (isDark) 14.dp else 18.dp,
                    shape = barShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.16f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.55f else 0.16f)
                )
                .clip(barShape)
                .background(glassBrush)
                .border(width = 1.dp, brush = edgeBrush, shape = barShape)
        ) {
            // 顶边内侧高光线
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 34.dp)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(innerHighlightBrush)
            )

            val tabWidth = maxWidth / GlassTabs.size
            val selectedIndex = GlassTabs.indexOfFirst { it.tab == activeTab }
                .coerceAtLeast(0)
            // 指示器只做位移动画：近临界阻尼，无过冲形变
            val indicatorOffset by animateDpAsState(
                targetValue = tabWidth * selectedIndex,
                animationSpec = spring(
                    dampingRatio = 0.92f,
                    stiffness = Spring.StiffnessMediumLow
                ),
                label = "glass_indicator_offset"
            )

            // 选中玻璃胶囊指示器
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .padding(horizontal = 5.dp, vertical = 5.dp)
                    .width(tabWidth - 10.dp)
                    .fillMaxHeight()
                    .shadow(
                        elevation = if (isDark) 4.dp else 7.dp,
                        shape = indicatorShape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = if (isDark) 0.35f else 0.12f),
                        spotColor = Color.Black.copy(alpha = if (isDark) 0.35f else 0.12f)
                    )
                    .clip(indicatorShape)
                    .background(indicatorBrush)
                    .border(width = 1.dp, brush = indicatorEdgeBrush, shape = indicatorShape)
            )

            Row(modifier = Modifier.fillMaxSize()) {
                GlassTabs.forEach { item ->
                    GlassTabItem(
                        item = item,
                        selected = item.tab == activeTab,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        onClick = { onSelectTab(item.tab) }
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassTabItem(
    item: GlassTab,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // 按压反馈克制：轻微缩放 + 透明度，不拉扯
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "glass_tab_press_scale"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 0.72f else 1f,
        animationSpec = tween(durationMillis = 120),
        label = "glass_tab_press_alpha"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(durationMillis = 180),
        label = "glass_tab_color"
    )

    Box(
        modifier = modifier
            .semantics {
                this.selected = selected
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = pressAlpha
            }
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = contentColor,
                modifier = Modifier.size(23.dp)
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = item.label,
                color = contentColor,
                fontSize = 11.5.sp,
                lineHeight = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            )
        }
    }
}
