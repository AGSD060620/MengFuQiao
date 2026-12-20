package com.ricardo.mengfuqiao.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardActionScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.ricardo.mengfuqiao.ui.theme.ExemptLargeOnlyFontScale
import com.ricardo.mengfuqiao.ui.theme.GlassLevel
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LaClaveDesign
import com.ricardo.mengfuqiao.ui.theme.LaClaveGlass
import com.ricardo.mengfuqiao.ui.theme.LocalIsDarkTheme
import com.ricardo.mengfuqiao.ui.theme.LocalLaClaveDimens
import com.ricardo.mengfuqiao.ui.theme.adaptAccentColor
import com.ricardo.mengfuqiao.ui.theme.onAccentColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 1:1 复刻原版 .btn-jelly 按压果冻回弹动效，并彻底禁用灰色水波纹
 */
fun Modifier.jellyClickable(
    enabled: Boolean = true,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.95f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "jelly_scale"
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick
        )
}

/** 内侧高光线贴哪条自由边：普通卡片/弹窗贴顶边；从顶部垂下的面板（TopSheet）贴底边 */
enum class GlassHighlightEdge { Top, Bottom, None }

/**
 * 液态玻璃容器修饰符：柔和阴影 + 半透明磨砂渐变底 + 渐变描边（顶部高光）+ 内侧高光线，
 * 与底部 LiquidGlassTabBar 同一套 token（见 ui.theme.LaClaveGlass / GlassLevel）。
 *
 * 用法（卡片/设置分组/弹窗底统一套这一层，不要再手写 surfaceContainer 实色 + border）：
 * ```
 * Box(Modifier.liquidGlass(isDark, RoundedCornerShape(LaClaveDesign.radiusCard))) { ... }
 * // 设置分组：GlassCard(isDark = isDark, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) { 行; GlassDivider(isDark, insetStart = 47.dp); 行 }
 * // 选中 chip：Modifier.liquidGlass(isDark, CircleShape, GlassLevel.Indicator)；未选中用 GlassLevel.Subtle
 * ```
 * 注意顺序：本修饰符已 clip 到 [shape]，clickable 放在它之后（指示器为 null 时无水波纹问题），
 * padding 放在 clickable 之后才能让整卡可点。输入框等凹陷面不要套（见 GlassLevel 说明）。
 * 本修饰符不设文字色：未显式设色的文字请用 GlassCard（已注入 LocalContentColor），或自取 token 的 contentColor。
 *
 * @param elevation 覆盖 token 默认阴影（如弹窗进出场按进度缩放）；null 用 token 值，0.dp 无阴影。
 */
fun Modifier.liquidGlass(
    isDark: Boolean,
    shape: Shape = RoundedCornerShape(LaClaveDesign.radiusCard),
    level: GlassLevel = GlassLevel.Standard,
    elevation: Dp? = null,
    highlightEdge: GlassHighlightEdge = GlassHighlightEdge.Top
): Modifier {
    val tokens = LaClaveGlass.tokens(isDark, level)
    val shadowElevation = elevation ?: tokens.shadowElevation
    return this
        .then(
            if (shadowElevation > 0.dp) {
                Modifier.shadow(
                    elevation = shadowElevation,
                    shape = shape,
                    clip = false,
                    ambientColor = tokens.shadowColor,
                    spotColor = tokens.shadowColor
                )
            } else Modifier
        )
        .clip(shape)
        .background(tokens.containerBrush)
        .border(width = tokens.borderWidth, brush = tokens.edgeBrush, shape = shape)
        .then(
            if (highlightEdge != GlassHighlightEdge.None && tokens.highlightAlpha > 0f) {
                Modifier.drawWithContent {
                    // 高光线画在底纹之上、内容之下，不压文字
                    val inset = minOf(LaClaveGlass.highlightInset.toPx(), size.width * 0.28f)
                    val y = if (highlightEdge == GlassHighlightEdge.Top) {
                        1.5.dp.toPx()
                    } else {
                        size.height - 1.5.dp.toPx()
                    }
                    drawLine(
                        brush = tokens.innerHighlightBrush,
                        start = Offset(inset, y),
                        end = Offset(size.width - inset, y),
                        strokeWidth = LaClaveGlass.highlightHeight.toPx()
                    )
                    drawContent()
                }
            } else Modifier
        )
}

/** [liquidGlass] 的免 isDark 版：深浅色取 [LocalIsDarkTheme]（LaClaveTheme 已注入） */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(LaClaveDesign.radiusCard),
    level: GlassLevel = GlassLevel.Standard,
    elevation: Dp? = null,
    highlightEdge: GlassHighlightEdge = GlassHighlightEdge.Top
): Modifier = composed {
    liquidGlass(LocalIsDarkTheme.current, shape, level, elevation, highlightEdge)
}

/**
 * 玻璃卡片：列表卡/设置分组卡的统一容器（Standard 层，圆角 [LaClaveDesign.radiusCard]）。
 * 设置分组传 `contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)`，
 * 行间分隔用 [GlassDivider]；弹窗类浮层传 `level = GlassLevel.Elevated`。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    isDark: Boolean = LocalIsDarkTheme.current,
    shape: Shape = RoundedCornerShape(LaClaveDesign.radiusCard),
    level: GlassLevel = GlassLevel.Standard,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .liquidGlass(isDark, shape, level)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick
                    )
                } else Modifier
            )
            .padding(contentPadding)
    ) {
        // 玻璃面不是 Surface，不注入的话未显式设色的文字会落回默认黑色（深色下不可读）
        CompositionLocalProvider(
            LocalContentColor provides LaClaveGlass.tokens(isDark, level).contentColor,
            content = { content() }
        )
    }
}

/** 玻璃面上的行间分隔线；[insetStart] 对齐图标后的文字起点（如设置行 47.dp） */
@Composable
fun GlassDivider(
    isDark: Boolean = LocalIsDarkTheme.current,
    insetStart: Dp = 0.dp,
    modifier: Modifier = Modifier
) {
    HorizontalDivider(
        color = LaClaveGlass.tokens(isDark).dividerColor,
        thickness = 1.dp,
        modifier = modifier.padding(start = insetStart)
    )
}

/**
 * 玻璃 chip：选中 = 导航栏同款玻璃胶囊（Indicator），未选中 = 内嵌玻璃（Subtle）。
 * 分类/标签/排序等筛选 chip 统一用它，不要再手写实色底。
 */
@Composable
fun GlassChip(
    text: String,
    selected: Boolean,
    isDark: Boolean = LocalIsDarkTheme.current,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val dimens = LocalLaClaveDimens.current
    val tokens = LaClaveGlass.tokens(isDark)
    Box(
        modifier = modifier
            .liquidGlass(
                isDark,
                CircleShape,
                if (selected) GlassLevel.Indicator else GlassLevel.Subtle
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontSize = dimens.textSm,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) tokens.contentColor else tokens.mutedContentColor,
            maxLines = 1
        )
    }
}

/**
 * 1:1 复刻原版无勾纯白滑块开关
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LaClaveSwitch(
    checked: Boolean,
    activeColor: Color,
    isDark: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onDisabledClick: (() -> Unit)? = null
) {
    val resolvedActiveColor = adaptAccentColor(activeColor, isDark)
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> if (isDark) MaterialTheme.colorScheme.surfaceContainer else Color(0xFFE5E5E5)
            checked -> resolvedActiveColor
            isDark -> MaterialTheme.colorScheme.surfaceContainerHighest
            else -> Color(0xFFE5E5E5)
        },
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "switch_track"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 0.dp,
        animationSpec = tween(durationMillis = 220, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)),
        label = "switch_thumb"
    )

    Box(
        modifier = modifier
            .size(width = 50.dp, height = 28.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (enabled) onCheckedChange(!checked) else onDisabledClick?.invoke()
            }
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(24.dp)
                .shadow(elevation = 3.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(if (isDark) Color(0xFFF5F7FA) else Color.White)
        )
    }
}

/**
 * 1:1 复刻原版滑动胶囊分段控制器
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LaClaveSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    activeTextColor: Color,
    isDark: Boolean,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 36.dp,
    cornerRadius: Dp = 10.dp,
    innerPadding: Dp = 2.dp,
    fontSize: TextUnit? = null,
    trackColor: Color = if (isDark) MaterialTheme.colorScheme.surfaceContainerLowest else Color(0xFFF5F5F5),
    thumbColor: Color = if (isDark) MaterialTheme.colorScheme.surfaceContainerHigh else Color.White,
    borderColor: Color? = if (isDark) MaterialTheme.colorScheme.outlineVariant else Color(0xFFE5E5E5)
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedFontSize = fontSize ?: dimens.textSm
    val hasSelection = selectedIndex in options.indices
    var lastValidIndex by remember { mutableIntStateOf(if (hasSelection) selectedIndex else 0) }
    if (hasSelection) {
        lastValidIndex = selectedIndex
    }
    val thumbAlpha by animateFloatAsState(
        targetValue = if (hasSelection) 1f else 0f,
        animationSpec = tween(250),
        label = "seg_alpha"
    )

    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(cornerRadius))
            .background(trackColor)
            .then(
                if (borderColor != null) Modifier.border(1.dp, borderColor, RoundedCornerShape(cornerRadius))
                else Modifier
            )
            .padding(innerPadding)
    ) {
        val segWidth = maxWidth / options.size.coerceAtLeast(1)
        val thumbOffset by animateDpAsState(
            targetValue = segWidth * lastValidIndex,
            animationSpec = tween(durationMillis = 300, easing = CubicBezierEasing(0.25f, 0.8f, 0.25f, 1f)),
            label = "seg_offset"
        )

        Surface(
            modifier = Modifier
                .offset(x = thumbOffset)
                .width(segWidth)
                .fillMaxHeight()
                .alpha(thumbAlpha),
            shape = RoundedCornerShape((cornerRadius - innerPadding).coerceAtLeast(4.dp)),
            color = thumbColor,
            shadowElevation = if (isDark) 0.dp else 4.dp
        ) {}

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { idx, label ->
                val isSelected = idx == selectedIndex
                val resolvedActiveText = adaptAccentColor(activeTextColor, isDark)
                val inactiveText = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
                val textColor by animateColorAsState(
                    targetValue = if (isSelected) resolvedActiveText else inactiveText,
                    animationSpec = tween(200),
                    label = "seg_text"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(idx) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        fontSize = resolvedFontSize,
                        fontWeight = LaClaveBoldWeight,
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 1:1 复刻原版无浮动标签纯圆角方框输入框
 */
@Composable
fun LaClaveInputBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    isError: Boolean = false,
    autoFocus: Boolean = false,
    cornerRadius: Dp = 14.dp,
    minHeight: Dp = 51.dp,
    maxHeight: Dp = Dp.Unspecified,
    fontSize: TextUnit? = null,
    fontWeight: FontWeight = FontWeight.Normal,
    fontFamily: FontFamily = FontFamily.Default,
    textAlign: TextAlign = TextAlign.Start,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    internalScroll: Boolean = false,
    verticalPadding: Dp = Dp.Unspecified,
    fixedSingleLineTextHeight: Dp = Dp.Unspecified,
    placeholderColor: Color? = null,
    placeholderFontSize: TextUnit? = null,
    trailingContent: (@Composable BoxScope.() -> Unit)? = null,
    trailingReservedPadding: Dp = 0.dp
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedFontSize = fontSize ?: dimens.textBase
    val inputFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            delay(80L)
            inputFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }
    val bgColor = if (isDark) MaterialTheme.colorScheme.surfaceContainerLowest else Color(0xFFF4F4F4)
    val borderColor = when {
        isError -> if (isDark) MaterialTheme.colorScheme.error else Color(0xFFFF3B30)
        isDark -> MaterialTheme.colorScheme.outlineVariant
        else -> Color(0xFFE5E5E5)
    }
    val textColor = if (isDark) MaterialTheme.colorScheme.onSurface else Color.Black
    val resolvedPlaceholderColor = placeholderColor ?: if (isDark) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    } else {
        Color(0xFF5D5D5D)
    }
    val scrollState = if (internalScroll) rememberScrollState() else null
    val stretchOverscroll = if (internalScroll) remember { Animatable(0f) } else null
    val scrollScope = if (internalScroll) rememberCoroutineScope() else null
    if (internalScroll && scrollState != null && stretchOverscroll != null) {
        LaunchedEffect(scrollState.isScrollInProgress) {
            if (!scrollState.isScrollInProgress && stretchOverscroll.value != 0f) {
                stretchOverscroll.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            }
        }
    }
    val nestedScrollConnection = if (internalScroll && scrollState != null && stretchOverscroll != null && scrollScope != null) {
        remember(scrollState) {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput && scrollState.maxValue > 0 && available.y != 0f) {
                        val next = (stretchOverscroll.value + available.y * 0.35f).coerceIn(-160f, 160f)
                        scrollScope.launch { stretchOverscroll.snapTo(next) }
                    }
                    return Offset.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    if (stretchOverscroll.value != 0f) {
                        stretchOverscroll.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
                    }
                    return Velocity.Zero
                }
            }
        }
    } else null
    val fillBoundedHeight = internalScroll && maxHeight == Dp.Unspecified

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight, max = maxHeight)
            .clip(RoundedCornerShape(cornerRadius))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(cornerRadius))
            .then(
                if (internalScroll && scrollState != null && stretchOverscroll != null) {
                    Modifier.drawWithContent {
                        drawContent()
                        val maxScroll = scrollState.maxValue.toFloat()
                        if (maxScroll > 0f) {
                            val verticalMargin = 8.dp.toPx()
                            val rightMargin = 4.dp.toPx()
                            val barWidth = 3.dp.toPx()
                            val trackHeight = (size.height - verticalMargin * 2f).coerceAtLeast(12f)
                            val thumbRatio = (size.height / (size.height + maxScroll)).coerceIn(0.14f, 1f)
                            val baseHeight = (trackHeight * thumbRatio).coerceAtLeast(22.dp.toPx())
                            val stretch = stretchOverscroll.value
                            val compress = 1f - (abs(stretch) / 160f).coerceIn(0f, 0.45f)
                            val thumbHeight = (baseHeight * compress).coerceAtLeast(12.dp.toPx())
                            val progress = (scrollState.value.toFloat() / maxScroll).coerceIn(0f, 1f)
                            val thumbY = when {
                                stretch > 1f -> verticalMargin
                                stretch < -1f -> size.height - verticalMargin - thumbHeight
                                else -> verticalMargin + (trackHeight - thumbHeight) * progress
                            }
                            val isActive = scrollState.isScrollInProgress || abs(stretch) > 1f
                            val barColor = if (isDark) {
                                Color.White.copy(alpha = if (isActive) 0.48f else 0.28f)
                            } else {
                                Color.Black.copy(alpha = if (isActive) 0.38f else 0.22f)
                            }
                            drawRoundRect(
                                color = barColor,
                                topLeft = Offset(size.width - rightMargin - barWidth, thumbY),
                                size = Size(barWidth, thumbHeight),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                    }
                } else Modifier
            ),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
    ) {
        val density = LocalDensity.current
        val fixedSingleLineHeightSp = if (singleLine && fixedSingleLineTextHeight != Dp.Unspecified) {
            with(density) { fixedSingleLineTextHeight.toSp() }
        } else {
            TextUnit.Unspecified
        }
        val baseTextStyle = TextStyle(
            fontSize = resolvedFontSize,
            fontWeight = fontWeight,
            fontFamily = fontFamily,
            textAlign = textAlign,
            color = textColor
        )
        val resolvedTextStyle = if (fixedSingleLineHeightSp != TextUnit.Unspecified) {
            LocalTextStyle.current.merge(baseTextStyle.copy(lineHeight = fixedSingleLineHeightSp))
        } else {
            baseTextStyle
        }
        val resolvedVerticalPadding = if (verticalPadding != Dp.Unspecified) {
            verticalPadding
        } else if (singleLine) {
            12.dp
        } else {
            14.dp
        }
        val resolvedCursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
        val inputModifier = Modifier
            .fillMaxWidth()
            .then(if (fillBoundedHeight) Modifier.fillMaxHeight() else Modifier)
            .focusRequester(inputFocusRequester)

        val renderDecoration: @Composable (@Composable () -> Unit) -> Unit = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (fillBoundedHeight) Modifier.fillMaxHeight() else Modifier)
                    .then(
                        if (internalScroll && scrollState != null && nestedScrollConnection != null) {
                            Modifier
                                .nestedScroll(nestedScrollConnection)
                                .verticalScroll(scrollState)
                        } else Modifier
                    )
                    .padding(
                        start = 14.dp,
                        end = 14.dp + trailingReservedPadding,
                        top = resolvedVerticalPadding,
                        bottom = resolvedVerticalPadding
                    )
                    .then(
                        if (singleLine && fixedSingleLineTextHeight != Dp.Unspecified) {
                            Modifier.height(fixedSingleLineTextHeight)
                        } else Modifier
                    ),
                contentAlignment = when {
                    textAlign == TextAlign.Center -> Alignment.Center
                    singleLine -> Alignment.CenterStart
                    else -> Alignment.TopStart
                }
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = placeholderFontSize ?: resolvedFontSize,
                        fontFamily = fontFamily,
                        textAlign = textAlign,
                        lineHeight = fixedSingleLineHeightSp,
                        maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                        color = resolvedPlaceholderColor,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                innerTextField()
            }
        }

        // 单行明文或密码场景使用 TextField v2 / BasicSecureTextField 共享状态，支持长文本拖动光标自动滚屏且显隐切换不丢光标
        val isPasswordMasked = visualTransformation is PasswordVisualTransformation
        val useTextFieldV2 = singleLine && (visualTransformation == VisualTransformation.None || isPasswordMasked)
        if (useTextFieldV2) {
            val textFieldState = rememberTextFieldState(initialText = value)
            val latestValue by rememberUpdatedState(value)
            val latestOnValueChange by rememberUpdatedState(onValueChange)
            LaunchedEffect(textFieldState) {
                snapshotFlow { textFieldState.text.toString() }
                    .collect { text ->
                        if (text != latestValue) {
                            latestOnValueChange(text)
                        }
                    }
            }
            LaunchedEffect(value) {
                if (textFieldState.text.toString() != value) {
                    textFieldState.setTextAndPlaceCursorAtEnd(value)
                }
            }
            val bridgedActionHandler = remember(keyboardActions, keyboardOptions.imeAction) {
                val callback = when (keyboardOptions.imeAction) {
                    ImeAction.Done -> keyboardActions.onDone
                    ImeAction.Go -> keyboardActions.onGo
                    ImeAction.Next -> keyboardActions.onNext
                    ImeAction.Previous -> keyboardActions.onPrevious
                    ImeAction.Search -> keyboardActions.onSearch
                    ImeAction.Send -> keyboardActions.onSend
                    else -> keyboardActions.onDone
                }
                callback?.let { cb ->
                    KeyboardActionHandler { performDefaultAction ->
                        val scope = object : KeyboardActionScope {
                            override fun defaultKeyboardAction(imeAction: ImeAction) {
                                performDefaultAction()
                            }
                        }
                        cb.invoke(scope)
                    }
                }
            }
            if (isPasswordMasked) {
                BasicSecureTextField(
                    state = textFieldState,
                    enabled = enabled,
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    keyboardOptions = keyboardOptions,
                    onKeyboardAction = bridgedActionHandler,
                    textStyle = resolvedTextStyle,
                    cursorBrush = resolvedCursorBrush,
                    decorator = { innerTextField -> renderDecoration(innerTextField) },
                    modifier = inputModifier
                )
            } else {
                BasicTextField(
                    state = textFieldState,
                    enabled = enabled,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = keyboardOptions,
                    onKeyboardAction = bridgedActionHandler,
                    textStyle = resolvedTextStyle,
                    cursorBrush = resolvedCursorBrush,
                    decorator = { innerTextField -> renderDecoration(innerTextField) },
                    modifier = inputModifier
                )
            }
        } else {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                textStyle = resolvedTextStyle,
                cursorBrush = resolvedCursorBrush,
                decorationBox = renderDecoration,
                modifier = inputModifier
            )
        }
        if (trailingContent != null) {
            trailingContent()
        }
    }
}

/**
 * 1:1 复刻原版全屏暗色半透明居中/偏上卡片容器，支持原地微缩进出场与系统返回键拦截
 */
@Composable
fun LaClaveModalContainer(
    isDark: Boolean,
    onDismiss: () -> Unit,
    visible: Boolean = true,
    dismissOnBackdrop: Boolean = true,
    dismissOnBackPress: Boolean = true,
    maxWidth: Dp = 340.dp,
    widthFraction: Float = 0.85f,
    cornerRadius: Dp = 24.dp,
    topOffsetFraction: Float? = null,
    contentPadding: Dp = 25.dp,
    verticalPadding: Dp = contentPadding,
    content: @Composable ColumnScope.() -> Unit
) {
    var shouldRender by remember { mutableStateOf(visible) }
    val progress = remember { Animatable(if (visible) 1f else 0f) }

    LaunchedEffect(visible) {
        if (visible) {
            shouldRender = true
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 240, easing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f))
            )
        } else if (shouldRender) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = CubicBezierEasing(0.25f, 1f, 0.5f, 1f))
            )
            shouldRender = false
        }
    }

    if (!shouldRender) return

    BackHandler(enabled = visible && dismissOnBackPress) { onDismiss() }

    val p = progress.value.coerceIn(0f, 1f)
    val cardScale = if (visible) 0.92f + 0.08f * p else 0.94f + 0.06f * p

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(90f)
            .background(Color.Black.copy(alpha = LaClaveGlass.scrimAlphaModal * p))
            .imePadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                if (visible && dismissOnBackdrop) onDismiss()
            },
        contentAlignment = if (topOffsetFraction != null) Alignment.TopCenter else Alignment.Center
    ) {
        val topPad = if (topOffsetFraction != null) maxHeight * topOffsetFraction else 0.dp
        ExemptLargeOnlyFontScale {
            // 弹窗底：Elevated 玻璃（与导航栏同质感、不透明度更高压住遮罩后的正文）
            Column(
                modifier = Modifier
                    .padding(top = topPad)
                    .fillMaxWidth(widthFraction)
                    .widthIn(max = maxWidth)
                    .graphicsLayer {
                        alpha = p
                        scaleX = cardScale
                        scaleY = cardScale
                    }
                    .liquidGlass(
                        isDark,
                        RoundedCornerShape(cornerRadius),
                        GlassLevel.Elevated,
                        elevation = 20.dp * p
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(horizontal = contentPadding, vertical = verticalPadding)
            ) {
                CompositionLocalProvider(
                    LocalContentColor provides LaClaveGlass.tokens(isDark, GlassLevel.Elevated).contentColor,
                    content = { content() }
                )
            }
        }
    }
}

/**
 * 统一复用的原版双按钮确认弹窗 (消除各处 AlertDialog)
 */
@Composable
fun LaClaveConfirmDialog(
    isDark: Boolean,
    title: String,
    confirmText: String,
    confirmColor: Color,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    visible: Boolean = true,
    icon: ImageVector? = null,
    iconTint: Color = confirmColor,
    message: String? = null,
    extraContent: (@Composable () -> Unit)? = null
) {
    val dimens = LocalLaClaveDimens.current
    val resolvedConfirmColor = adaptAccentColor(confirmColor, isDark)
    val resolvedIconTint = adaptAccentColor(iconTint, isDark)
    val mutedText = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)

    LaClaveModalContainer(
        isDark = isDark,
        visible = visible,
        onDismiss = onDismiss,
        widthFraction = 0.80f,
        maxWidth = 320.dp,
        cornerRadius = 20.dp,
        contentPadding = 24.dp
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = resolvedIconTint,
                modifier = Modifier
                    .size(dimens.iconXl)
                    .align(Alignment.CenterHorizontally)
            )
            Spacer(Modifier.height(10.dp))
        }
        Text(
            text = title,
            fontSize = dimens.textLg,
            fontWeight = LaClaveBoldWeight,
            color = if (isDark) MaterialTheme.colorScheme.onSurface else Color.Black,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(14.dp))
            Text(
                text = message,
                fontSize = dimens.textSm,
                color = mutedText,
                textAlign = TextAlign.Center,
                lineHeight = dimens.textSm * 1.5f,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (extraContent != null) {
            extraContent()
        }
        Spacer(Modifier.height(22.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(15.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .liquidGlass(isDark, RoundedCornerShape(12.dp), GlassLevel.Subtle)
                    .jellyClickable(enabled = visible, onClick = onDismiss)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "取消",
                    fontSize = dimens.textBase,
                    fontWeight = LaClaveBoldWeight,
                    color = mutedText
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .shadow(8.dp, RoundedCornerShape(12.dp), ambientColor = resolvedConfirmColor, spotColor = resolvedConfirmColor)
                    .clip(RoundedCornerShape(12.dp))
                    .background(resolvedConfirmColor)
                    .jellyClickable(enabled = visible, onClick = onConfirm)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = confirmText,
                    fontSize = dimens.textBase,
                    fontWeight = LaClaveBoldWeight,
                    color = onAccentColor(isDark)
                )
            }
        }
    }
}
