package com.ricardo.mengfuqiao.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.vault.VibrantColors
import com.ricardo.mengfuqiao.ui.components.ColorPaletteGrid
import com.ricardo.mengfuqiao.ui.components.LaClaveInputBox
import com.ricardo.mengfuqiao.ui.components.jellyClickable
import com.ricardo.mengfuqiao.ui.components.rememberSensitiveGate
import com.ricardo.mengfuqiao.ui.state.EditorDraft
import com.ricardo.mengfuqiao.data.vault.VaultListLogic
import com.ricardo.mengfuqiao.ui.state.PasswordGenerator
import com.ricardo.mengfuqiao.ui.theme.ExemptLargeOnlyFontScale
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LocalFontSizeMode
import com.ricardo.mengfuqiao.ui.theme.LocalLaClaveDimens
import com.ricardo.mengfuqiao.ui.theme.onAccentColor
import com.ricardo.mengfuqiao.ui.theme.parseHexColor
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * 1:1 复刻原版 PassDrawer.tsx 贴底双横线物理拉出抽屉：
 * - 收起态计入系统导航栏底部安全区，仅露出 60dp 把手，消除矩形阴影白框伪影
 * - 展开态顶部留白 5dp 紧贴顶栏下方；下滑关闭期间保留表单内容直至沉底
 * - 全部输入框采用无浮动标签原生圆角方框 LaClaveInputBox，内嵌分类浮层与「随机」按钮
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PassEditorDrawer(
    isOpen: Boolean,
    isSearchDrawerHidden: Boolean,
    isDark: Boolean,
    editingNote: PassNoteDto?,
    editorDraft: EditorDraft?,
    allNotes: List<PassNoteDto>,
    categoryNames: List<String> = emptyList(),
    onOpenNew: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (PassNoteDto) -> Unit,
    onRequestDelete: (Long) -> Unit,
    onDraftChange: (EditorDraft) -> Unit,
    onShowAlert: (String) -> Unit
) {
    val density = LocalDensity.current
    val dimens = LocalLaClaveDimens.current
    val fontMode = LocalFontSizeMode.current
    val scope = rememberCoroutineScope()
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()

    val categoryColorMap = remember(allNotes) {
        val map = linkedMapOf<String, String>()
        allNotes.forEach { n ->
            if (!map.containsKey(n.category)) map[n.category] = n.color ?: VibrantColors.PALETTE[0]
        }
        map
    }
    val existingCats = remember(categoryColorMap, categoryNames) {
        (listOf("银行", "邮箱", "其他") + categoryNames + categoryColorMap.keys).distinct()
    }
    val usedColors = remember(categoryColorMap) { categoryColorMap.values.toSet() }
    val isOverloaded = usedColors.size >= VibrantColors.PALETTE.size
    val fallbackColor = remember(usedColors) {
        VibrantColors.PALETTE.firstOrNull { it !in usedColors } ?: VibrantColors.PALETTE[0]
    }

    var cachedEditingId by remember { mutableStateOf<Long?>(null) }
    var title by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("银行") }
    var isCustomCategory by remember { mutableStateOf(false) }
    var customCategoryName by remember { mutableStateOf("") }
    var selectedColorHex by remember { mutableStateOf(categoryColorMap["银行"] ?: fallbackColor) }
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    // 编辑器内密码默认遮蔽，点眼睛经指纹/锁屏验证后才明文显示
    var passwordVisible by remember { mutableStateOf(false) }
    val sensitiveGate = rememberSensitiveGate()
    var extra by remember { mutableStateOf("") }
    var iconBase64 by remember { mutableStateOf<String?>(null) }
    var iconId by remember { mutableStateOf<Int?>(null) }
    var tagsInput by remember { mutableStateOf("") }
    var isFavorite by remember { mutableStateOf(false) }
    // 阶段4 密码生成器选项（仅编辑器内临时状态）
    var showGenOptions by remember { mutableStateOf(false) }
    var genLength by remember { mutableIntStateOf(16) }
    var genUpper by remember { mutableStateOf(true) }
    var genLower by remember { mutableStateOf(true) }
    var genDigits by remember { mutableStateOf(true) }
    var genSymbols by remember { mutableStateOf(true) }
    var genExcludeAmbiguous by remember { mutableStateOf(true) }
    var catMenuExpanded by remember { mutableStateOf(false) }

    fun syncDraft(
        nextEditingId: Long? = cachedEditingId,
        nextTitle: String = title,
        nextSelectedCat: String = selectedCategory,
        nextIsCustomCat: Boolean = isCustomCategory,
        nextCustomCatName: String = customCategoryName,
        nextColorHex: String = selectedColorHex,
        nextAccount: String = account,
        nextPassword: String = password,
        nextExtra: String = extra,
        nextIconBase64: String? = iconBase64,
        nextIconId: Int? = iconId,
        nextTagsInput: String = tagsInput,
        nextIsFavorite: Boolean = isFavorite
    ) {
        onDraftChange(
            EditorDraft(
                editingNoteId = nextEditingId,
                title = nextTitle,
                selectedCategory = nextSelectedCat,
                isCustomCategory = nextIsCustomCat,
                customCategoryName = nextCustomCatName,
                selectedColorHex = nextColorHex,
                account = nextAccount,
                password = nextPassword,
                extra = nextExtra,
                iconBase64 = nextIconBase64,
                iconId = nextIconId,
                tagsInput = nextTagsInput,
                isFavorite = nextIsFavorite
            )
        )
    }

    // 仅在 isOpen == true 且切换目标条目时同步表单，优先恢复 editorDraft 以保证锁屏重解锁零丢失
    LaunchedEffect(isOpen, editingNote?.id) {
        if (isOpen) {
            passwordVisible = false
            val draft = editorDraft
            if (draft != null) {
                cachedEditingId = draft.editingNoteId
                title = draft.title
                selectedCategory = draft.selectedCategory
                isCustomCategory = draft.isCustomCategory
                customCategoryName = draft.customCategoryName
                selectedColorHex = draft.selectedColorHex
                account = draft.account
                password = draft.password
                extra = draft.extra
                iconBase64 = draft.iconBase64
                iconId = draft.iconId
                tagsInput = draft.tagsInput
                isFavorite = draft.isFavorite
            } else {
                cachedEditingId = editingNote?.id
                title = editingNote?.title ?: ""
                selectedCategory = editingNote?.category ?: "银行"
                isCustomCategory = false
                customCategoryName = ""
                selectedColorHex = editingNote?.color ?: categoryColorMap["银行"] ?: fallbackColor
                account = editingNote?.account ?: ""
                password = editingNote?.password ?: ""
                extra = editingNote?.extra ?: ""
                iconBase64 = editingNote?.iconBase64
                iconId = editingNote?.iconId
                tagsInput = editingNote?.tags?.joinToString("，") ?: ""
                isFavorite = editingNote?.isFavorite ?: false
            }
            catMenuExpanded = false
        } else {
            passwordVisible = false
        }
    }
    val activeCatName = if (isCustomCategory) customCategoryName.trim() else selectedCategory
    val boundColorHex = categoryColorMap[activeCatName]
    val disabledPaletteColors = remember(boundColorHex, usedColors, activeCatName, allNotes) {
        if (boundColorHex != null) {
            VibrantColors.PALETTE.filterNot { it.equals(boundColorHex, ignoreCase = true) }.toSet()
        } else {
            allNotes.filter { it.category != activeCatName }.mapNotNull { it.color }.toSet()
        }
    }
    val activeAccent = parseHexColor(selectedColorHex, isDark = isDark)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(30f)
    ) {
        val fullHeightPx = with(density) { maxHeight.toPx() }
        val handleHeightPx = with(density) { 60.dp.toPx() }
        val openTopPx = 0f
        val navBarBottomPx = with(density) {
            WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().toPx()
        }
        val collapsedVisiblePx = handleHeightPx + navBarBottomPx.coerceAtMost(with(density) { 20.dp.toPx() })
        val collapsedOffsetPx = -fullHeightPx
        val targetOffsetPx = if (isOpen) openTopPx else collapsedOffsetPx

        val offsetY = remember { Animatable(targetOffsetPx) }
        var isGestureDragging by remember { mutableStateOf(false) }
        var isProgrammaticTransition by remember { mutableStateOf(false) }

        LaunchedEffect(isOpen, isSearchDrawerHidden) {
            isProgrammaticTransition = true
            offsetY.animateTo(targetOffsetPx, animationSpec = spatialSpec)
            isProgrammaticTransition = false
        }

        // 视口尺寸因键盘弹出/收起变化时直接吸附，杜绝抽屉内容闪现再变空白
        LaunchedEffect(collapsedOffsetPx, fullHeightPx) {
            if (!isGestureDragging && !isProgrammaticTransition) {
                offsetY.snapTo(targetOffsetPx)
            }
        }

        val drawerShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
        // 磨砂玻璃配方与底部液态玻璃导航栏一致（半透明渐变底 + 顶部高光
        // 渐变描边 + 柔和投影）；编辑器为全屏面板，透明度更克制保可读。
        val panelBrush = if (isDark) {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF3D3D3D).copy(alpha = 0.94f),
                    Color(0xFF2F2F2F).copy(alpha = 0.92f),
                    Color(0xFF262626).copy(alpha = 0.95f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.94f),
                    Color(0xFFF7F7F8).copy(alpha = 0.92f),
                    Color(0xFFF1F1F1).copy(alpha = 0.94f)
                )
            )
        }
        // 面板内中性玻璃（分类框/取消/收藏/未选芯片）
        val neutralGlassBrush = if (isDark) {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.14f),
                    Color.White.copy(alpha = 0.08f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.90f),
                    Color(0xFFEDEDED).copy(alpha = 0.90f)
                )
            )
        }
        // 分类浮层压在表单上，比面板更实
        val popupGlassBrush = if (isDark) {
            Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF383838).copy(alpha = 0.97f),
                    Color(0xFF2A2A2A).copy(alpha = 0.97f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.97f),
                    Color(0xFFF4F4F4).copy(alpha = 0.97f)
                )
            )
        }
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
        val highlightBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = if (isDark) 0.35f else 0.85f),
                Color.Transparent
            )
        )
        val dividerColor = if (isDark) {
            Color.White.copy(alpha = 0.09f)
        } else {
            Color(0xFF0D0D0D).copy(alpha = 0.07f)
        }
        val mutedColor = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)
        val primaryText = if (isDark) MaterialTheme.colorScheme.onSurface else Color.Black
        val showDrawerContent = isOpen || isGestureDragging || (isProgrammaticTransition && offsetY.value > collapsedOffsetPx + 4f)
        val openProgress = ((offsetY.value - collapsedOffsetPx) / (openTopPx - collapsedOffsetPx).coerceAtLeast(1f))
            .coerceIn(0f, 1f)
        val drawerContentAlpha = if (openProgress >= 0.5f) {
            1f
        } else {
            val fadeProgress = ((0.5f - openProgress) / (0.5f - 0.04f)).coerceIn(0f, 1f)
            cos(fadeProgress * (Math.PI / 2.0)).toFloat().coerceIn(0f, 1f)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(0, offsetY.value.roundToInt()) }
                .shadow(
                    elevation = if (isOpen) 20.dp else 8.dp,
                    shape = drawerShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.50f else 0.16f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.50f else 0.16f)
                )
                .clip(drawerShape)
                .background(panelBrush)
                .border(width = 1.dp, brush = edgeBrush, shape = drawerShape)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // 顶部物理拉出双横线把手区 (手势跟随 + 渐近有界越界回弹 + iOS 阻尼比 1.0 带速度弹簧)
                val velocityTracker = remember { VelocityTracker() }
                val maxOverscrollPx = with(density) { 28.dp.toPx() }
                var rawDragY by remember { mutableStateOf(0f) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(isOpen, fullHeightPx, collapsedOffsetPx) {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    isGestureDragging = true
                                    rawDragY = offsetY.value
                                    velocityTracker.resetTracking()
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    rawDragY += dragAmount
                                    val clamped = when {
                                        rawDragY > openTopPx -> {
                                            val excess = rawDragY - openTopPx
                                            openTopPx + maxOverscrollPx * (1f - 1f / (1f + excess / maxOverscrollPx))
                                        }
                                        rawDragY < collapsedOffsetPx -> {
                                            val excess = collapsedOffsetPx - rawDragY
                                            collapsedOffsetPx - maxOverscrollPx * (1f - 1f / (1f + excess / maxOverscrollPx))
                                        }
                                        else -> rawDragY
                                    }
                                    scope.launch { offsetY.snapTo(clamped) }
                                },
                                onDragCancel = {
                                    isGestureDragging = false
                                    scope.launch {
                                        offsetY.animateTo(
                                            targetValue = if (isOpen) openTopPx else collapsedOffsetPx,
                                            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
                                        )
                                    }
                                },
                                onDragEnd = {
                                    isGestureDragging = false
                                    val vy = velocityTracker.calculateVelocity().y
                                    val dismissThresholdPx = with(density) { 50.dp.toPx() }
                                    val openThresholdPx = with(density) { 30.dp.toPx() }
                                    val gestureSpring = spring<Float>(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                    scope.launch {
                                        if (isOpen) {
                                            if (offsetY.value < openTopPx - dismissThresholdPx || vy < -700f) {
                                                onDismiss()
                                                offsetY.animateTo(collapsedOffsetPx, animationSpec = gestureSpring, initialVelocity = vy)
                                            } else {
                                                offsetY.animateTo(openTopPx, animationSpec = gestureSpring, initialVelocity = vy)
                                            }
                                        } else {
                                            if (offsetY.value > collapsedOffsetPx + openThresholdPx || vy > 700f) {
                                                onOpenNew()
                                                offsetY.animateTo(openTopPx, animationSpec = gestureSpring, initialVelocity = vy)
                                            } else {
                                                offsetY.animateTo(collapsedOffsetPx, animationSpec = gestureSpring, initialVelocity = vy)
                                            }
                                        }
                                    }
                                }
                            )
                        }
                        .clickable(
                            enabled = !isOpen,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onOpenNew() }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 50.dp, height = 4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    (if (isDark) Color.White else Color(0xFF5D5D5D))
                                        .copy(alpha = 0.55f)
                                )
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                        Box(
                            modifier = Modifier
                                .size(width = 35.dp, height = 4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(
                                    (if (isDark) Color.White else Color(0xFF5D5D5D))
                                        .copy(alpha = 0.35f)
                                )
                        )
                    }

                    if (showDrawerContent) {
                        ExemptLargeOnlyFontScale {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .graphicsLayer { alpha = drawerContentAlpha }
                            ) {
                            val headerDimens = LocalLaClaveDimens.current
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 25.dp, end = 25.dp, bottom = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (cachedEditingId != null) "编辑账号" else "新增账号",
                                        fontSize = headerDimens.text2xl,
                                        fontWeight = FontWeight.Black,
                                        color = primaryText,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    if (cachedEditingId != null) {
                                        val delBg = if (isDark) Color(0xFF3A1F22) else Color(0xFFFFEBEE)
                                        val delFg = if (isDark) Color(0xFFFF7A72) else Color(0xFFD32F2F)
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(
                                                    Brush.verticalGradient(
                                                        colors = listOf(
                                                            lerp(delBg, Color.White, 0.35f),
                                                            delBg
                                                        )
                                                    )
                                                )
                                                .border(
                                                    width = 1.dp,
                                                    brush = Brush.verticalGradient(
                                                        colors = listOf(
                                                            Color.White.copy(
                                                                alpha = if (isDark) 0.30f else 0.75f
                                                            ),
                                                            delFg.copy(alpha = 0.25f)
                                                        )
                                                    ),
                                                    shape = RoundedCornerShape(12.dp)
                                                )
                                                .jellyClickable { cachedEditingId?.let(onRequestDelete) }
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Delete,
                                                contentDescription = null,
                                                tint = delFg,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                text = "删除",
                                                fontSize = headerDimens.textSm,
                                                fontWeight = LaClaveBoldWeight,
                                                color = delFg,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider(color = dividerColor)
                            }
                        }
                    }

                if (showDrawerContent) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .graphicsLayer { alpha = drawerContentAlpha }
                    ) {
                        val isCompactKeyboardViewport = maxHeight < 380.dp
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (isCompactKeyboardViewport) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                                .padding(start = 25.dp, end = 25.dp, top = 14.dp, bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                        var titleBoxHeightPx by remember { mutableIntStateOf(0) }
                        val syncedFieldHeightDp = if (titleBoxHeightPx > 0) with(density) { titleBoxHeightPx.toDp() } else 46.dp
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(15.dp)
                        ) {
                            Column(modifier = Modifier.weight(1.3f)) {
                                Text("账号标题", fontSize = dimens.textSm, fontWeight = LaClaveBoldWeight, color = mutedColor, modifier = Modifier.padding(bottom = 5.dp))
                                LaClaveInputBox(
                                    value = title,
                                    onValueChange = { title = it; syncDraft(nextTitle = it) },
                                    placeholder = "如: ING Bank",
                                    isDark = isDark,
                                    minHeight = 44.dp,
                                    fontWeight = LaClaveBoldWeight,
                                    modifier = Modifier.onGloballyPositioned { titleBoxHeightPx = it.size.height }
                                )
                                val iconContext = LocalContext.current
                                val iconPicker = rememberLauncherForActivityResult(
                                    ActivityResultContracts.GetContent()
                                ) { uri ->
                                    if (uri != null) {
                                        runCatching {
                                            val bytes = iconContext.contentResolver.openInputStream(uri)?.readBytes()
                                            val bmp = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                                            if (bmp != null) {
                                                val scaled = Bitmap.createScaledBitmap(bmp, 192, 192, true)
                                                val out = java.io.ByteArrayOutputStream()
                                                scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
                                                iconBase64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                                syncDraft(nextIconBase64 = iconBase64)
                                            }
                                        }
                                    }
                                }
                                Row(modifier = Modifier.padding(top = 6.dp)) {
                                    Text(
                                        text = if (iconBase64 == null) "导入自定义图标" else "已导入图标 · 更换",
                                        fontSize = dimens.textSm,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.clickable { iconPicker.launch("image/*") }
                                    )
                                    if (iconBase64 != null) {
                                        Text(
                                            text = "  清除",
                                            fontSize = dimens.textSm,
                                            color = mutedColor,
                                            modifier = Modifier.clickable {
                                                iconBase64 = null
                                                syncDraft(nextIconBase64 = null)
                                            }
                                        )
                                    }
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text("分类", fontSize = dimens.textSm, fontWeight = LaClaveBoldWeight, color = mutedColor, modifier = Modifier.padding(bottom = 5.dp))
                                if (isCustomCategory) {
                                    LaClaveInputBox(
                                        value = customCategoryName,
                                        onValueChange = {
                                            if (it.length <= 5) {
                                                customCategoryName = it
                                                val bound = categoryColorMap[it.trim()]
                                                if (bound != null) selectedColorHex = bound
                                                syncDraft(
                                                    nextCustomCatName = it,
                                                    nextColorHex = bound ?: selectedColorHex
                                                )
                                            } else {
                                                onShowAlert("分类名称最多只能输入 5 个字")
                                            }
                                        },
                                        placeholder = "输入新分类",
                                        isDark = isDark,
                                        minHeight = syncedFieldHeightDp,
                                        trailingReservedPadding = 32.dp,
                                        trailingContent = {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "取消自定义",
                                                tint = mutedColor,
                                                modifier = Modifier
                                                    .align(Alignment.CenterEnd)
                                                    .padding(end = 10.dp)
                                                    .size(dimens.iconBase)
                                                    .jellyClickable {
                                                        isCustomCategory = false
                                                        selectedCategory = "银行"
                                                        val resetColor = categoryColorMap["银行"] ?: fallbackColor
                                                        selectedColorHex = resetColor
                                                        syncDraft(
                                                            nextSelectedCat = "银行",
                                                            nextIsCustomCat = false,
                                                            nextColorHex = resetColor
                                                        )
                                                    }
                                            )
                                        }
                                    )
                                } else {
                                    var catBoxWidthPx by remember { mutableIntStateOf(0) }
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(syncedFieldHeightDp)
                                                .onGloballyPositioned { catBoxWidthPx = it.size.width }
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(neutralGlassBrush)
                                                .border(1.dp, edgeBrush, RoundedCornerShape(14.dp))
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null
                                                ) { catMenuExpanded = !catMenuExpanded }
                                                .padding(horizontal = 14.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = selectedCategory,
                                                fontSize = dimens.textBase,
                                                fontWeight = LaClaveBoldWeight,
                                                color = if (categoryColorMap.containsKey(selectedCategory)) activeAccent else MaterialTheme.colorScheme.onSurface
                                            )
                                            Icon(
                                                imageVector = if (catMenuExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                                contentDescription = null,
                                                tint = mutedColor,
                                                modifier = Modifier.size(dimens.iconBase)
                                            )
                                        }

                                        // 真正悬浮在表单之上的圆角滚动分类浮层 (继承 392dp 缩放密度并预留完整投影画布防 PopupWindow 裁剪)
                                        if (catMenuExpanded && catBoxWidthPx > 0) {
                                            val popupWidthDp = with(density) { catBoxWidthPx.toDp() }
                                            val shadowPadX = 14.dp
                                            val shadowPadTop = 4.dp
                                            val shadowPadBottom = 22.dp
                                            val popupOffsetX = with(density) { (-shadowPadX).roundToPx() }
                                            val popupOffsetY = with(density) { (syncedFieldHeightDp + 8.dp - shadowPadTop).roundToPx() }
                                            val dropDividerColor = dividerColor
                                            Popup(
                                                alignment = Alignment.TopStart,
                                                offset = IntOffset(popupOffsetX, popupOffsetY),
                                                onDismissRequest = { catMenuExpanded = false },
                                                properties = PopupProperties(focusable = true)
                                            ) {
                                                CompositionLocalProvider(LocalDensity provides density) {
                                                    Box(
                                                        modifier = Modifier.padding(
                                                            start = shadowPadX,
                                                            end = shadowPadX,
                                                            top = shadowPadTop,
                                                            bottom = shadowPadBottom
                                                        )
                                                    ) {
                                                        Box(
                                                            modifier = Modifier
                                                                .width(popupWidthDp)
                                                                .heightIn(max = 200.dp)
                                                                .shadow(
                                                                    elevation = 16.dp,
                                                                    shape = RoundedCornerShape(16.dp),
                                                                    clip = false,
                                                                    ambientColor = Color.Black.copy(
                                                                        alpha = if (isDark) 0.50f else 0.18f
                                                                    ),
                                                                    spotColor = Color.Black.copy(
                                                                        alpha = if (isDark) 0.50f else 0.18f
                                                                    )
                                                                )
                                                                .clip(RoundedCornerShape(16.dp))
                                                                .background(popupGlassBrush)
                                                                .border(
                                                                    1.dp, edgeBrush,
                                                                    RoundedCornerShape(16.dp)
                                                                )
                                                        ) {
                                                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                                                existingCats.forEach { cat ->
                                                                    val isSel = cat == selectedCategory
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .clickable {
                                                                                isCustomCategory = false
                                                                                selectedCategory = cat
                                                                                if (!categoryColorMap.containsKey(cat) && isOverloaded) {
                                                                                    onShowAlert("色盘已全部分配！现开放自由选择。")
                                                                                }
                                                                                val nextHex = categoryColorMap[cat] ?: fallbackColor
                                                                                selectedColorHex = nextHex
                                                                                catMenuExpanded = false
                                                                                syncDraft(
                                                                                    nextSelectedCat = cat,
                                                                                    nextIsCustomCat = false,
                                                                                    nextColorHex = nextHex
                                                                                )
                                                                            }
                                                                            .padding(horizontal = 18.dp, vertical = 14.dp)
                                                                    ) {
                                                                        Text(
                                                                            text = cat,
                                                                            fontSize = dimens.textBase,
                                                                            fontWeight = if (isSel) LaClaveBoldWeight else FontWeight.Normal,
                                                                            color = if (isSel && categoryColorMap.containsKey(cat)) parseHexColor(categoryColorMap[cat], isDark = isDark) else MaterialTheme.colorScheme.onSurface
                                                                        )
                                                                    }
                                                                    HorizontalDivider(color = dropDividerColor)
                                                                }
                                                                Box(
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .clickable {
                                                                            if (isOverloaded) onShowAlert("色盘已全部分配！现开放自由选择。")
                                                                            isCustomCategory = true
                                                                            customCategoryName = ""
                                                                            selectedColorHex = fallbackColor
                                                                            catMenuExpanded = false
                                                                            syncDraft(
                                                                                nextIsCustomCat = true,
                                                                                nextCustomCatName = "",
                                                                                nextColorHex = fallbackColor
                                                                            )
                                                                        }
                                                                        .padding(horizontal = 18.dp, vertical = 14.dp)
                                                                ) {
                                                                    Text("自定义", fontSize = dimens.textBase, color = MaterialTheme.colorScheme.onSurface)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Column {
                            Text(
                                text = if (isOverloaded) "标记颜色 (限制解除)" else "标记颜色 (与分类绑定)",
                                fontSize = dimens.textSm,
                                fontWeight = LaClaveBoldWeight,
                                color = mutedColor,
                                modifier = Modifier.padding(bottom = 5.dp)
                            )
                            ColorPaletteGrid(
                                selectedColorHex = selectedColorHex,
                                disabledColors = disabledPaletteColors,
                                onSelectColor = {
                                    selectedColorHex = it
                                    syncDraft(nextColorHex = it)
                                },
                                onDisabledClick = {
                                    onShowAlert(if (boundColorHex != null) "已被绑定颜色" else "已被其他分类占用")
                                },
                                isDark = isDark
                            )
                        }

                        Column {
                            Text("账号", fontSize = dimens.textSm, fontWeight = LaClaveBoldWeight, color = mutedColor, modifier = Modifier.padding(bottom = 5.dp))
                            LaClaveInputBox(
                                value = account,
                                onValueChange = { account = it; syncDraft(nextAccount = it) },
                                placeholder = "用户名/邮箱/手机号",
                                isDark = isDark,
                                minHeight = 44.dp
                            )
                        }

                        Column {
                            Text("密码", fontSize = dimens.textSm, fontWeight = LaClaveBoldWeight, color = mutedColor, modifier = Modifier.padding(bottom = 5.dp))
                            LaClaveInputBox(
                                value = password,
                                onValueChange = { password = it; syncDraft(nextPassword = it) },
                                placeholder = "自定义/随机",
                                isDark = isDark,
                                minHeight = 44.dp,
                                visualTransformation = if (passwordVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingReservedPadding = 112.dp,
                                trailingContent = {
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .jellyClickable {
                                                    if (passwordVisible) {
                                                        // 隐藏不需要验证
                                                        passwordVisible = false
                                                    } else {
                                                        sensitiveGate("查看密码") {
                                                            passwordVisible = true
                                                        }
                                                    }
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = if (passwordVisible) {
                                                    Icons.Rounded.VisibilityOff
                                                } else {
                                                    Icons.Rounded.Visibility
                                                },
                                                contentDescription = if (passwordVisible) {
                                                    "隐藏密码"
                                                } else {
                                                    "显示密码"
                                                },
                                                tint = mutedColor,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .height(36.dp)
                                                .shadow(4.dp, RoundedCornerShape(10.dp), ambientColor = activeAccent, spotColor = activeAccent)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    Brush.verticalGradient(
                                                        colors = listOf(
                                                            lerp(activeAccent, Color.White, 0.18f),
                                                            activeAccent,
                                                            lerp(activeAccent, Color.Black, 0.07f)
                                                        )
                                                    )
                                                )
                                                .border(
                                                    1.dp,
                                                    Brush.verticalGradient(
                                                        colors = listOf(
                                                            Color.White.copy(alpha = 0.45f),
                                                            Color.White.copy(alpha = 0.08f)
                                                        )
                                                    ),
                                                    RoundedCornerShape(10.dp)
                                                )
                                                .jellyClickable {
                                                    val generated = PasswordGenerator.generate(
                                                        PasswordGenerator.Options(
                                                            length = genLength,
                                                            upper = genUpper,
                                                            lower = genLower,
                                                            digits = genDigits,
                                                            symbols = genSymbols,
                                                            excludeAmbiguous = genExcludeAmbiguous
                                                        )
                                                    )
                                                    password = generated
                                                    syncDraft(nextPassword = generated)
                                                }
                                                .padding(horizontal = 16.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "随机",
                                                fontSize = dimens.textSm,
                                                fontWeight = LaClaveBoldWeight,
                                                color = onAccentColor(isDark)
                                            )
                                        }
                                    }
                                }
                            )
                        }

                        // 阶段4：密码强度提示 + 生成器选项 + 标签 / 收藏
                        Column {
                            val strength = PasswordGenerator.evaluate(password)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (password.isEmpty()) "密码强度：未填写"
                                    else "密码强度：${strength.strength.label} · ${strength.hint}",
                                    fontSize = dimens.textSm,
                                    color = mutedColor,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (showGenOptions) "收起生成选项" else "生成选项",
                                    fontSize = dimens.textSm,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable {
                                        showGenOptions = !showGenOptions
                                    }
                                )
                            }
                            if (showGenOptions) {
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "长度 $genLength",
                                        fontSize = dimens.textSm,
                                        color = mutedColor,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        "－",
                                        fontSize = dimens.textLg,
                                        modifier = Modifier
                                            .clickable {
                                                genLength = (genLength - 1).coerceAtLeast(8)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                    Text(
                                        "＋",
                                        fontSize = dimens.textLg,
                                        modifier = Modifier
                                            .clickable {
                                                genLength = (genLength + 1).coerceAtMost(64)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 6.dp)
                                ) {
                                    listOf(
                                        Triple("大写", genUpper) { v: Boolean -> genUpper = v },
                                        Triple("小写", genLower) { v: Boolean -> genLower = v },
                                        Triple("数字", genDigits) { v: Boolean -> genDigits = v },
                                        Triple("符号", genSymbols) { v: Boolean -> genSymbols = v },
                                        Triple("排除易混淆", genExcludeAmbiguous) { v: Boolean ->
                                            genExcludeAmbiguous = v
                                        }
                                    ).forEach { (label, checked, onToggle) ->
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(
                                                    if (checked) {
                                                        Brush.verticalGradient(
                                                            colors = listOf(
                                                                lerp(activeAccent, Color.White, 0.18f),
                                                                activeAccent,
                                                                lerp(activeAccent, Color.Black, 0.07f)
                                                            )
                                                        )
                                                    } else {
                                                        neutralGlassBrush
                                                    }
                                                )
                                                .border(1.dp, edgeBrush, RoundedCornerShape(14.dp))
                                                .clickable { onToggle(!checked) }
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                label,
                                                fontSize = dimens.textSm,
                                                color = if (checked) onAccentColor(isDark)
                                                else primaryText
                                            )
                                        }
                                    }
                                }
                                Text(
                                    "点密码框右侧「随机」按以上选项生成并填入",
                                    fontSize = dimens.textSm,
                                    color = mutedColor,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "标签（逗号分隔，如：工作，常用）",
                                    fontSize = dimens.textSm,
                                    fontWeight = LaClaveBoldWeight,
                                    color = mutedColor,
                                    modifier = Modifier.padding(bottom = 5.dp)
                                )
                                LaClaveInputBox(
                                    value = tagsInput,
                                    onValueChange = {
                                        tagsInput = it
                                        syncDraft(nextTagsInput = it)
                                    },
                                    placeholder = "可选，最多 10 个",
                                    isDark = isDark,
                                    minHeight = 44.dp
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "收藏",
                                    fontSize = dimens.textSm,
                                    fontWeight = LaClaveBoldWeight,
                                    color = mutedColor,
                                    modifier = Modifier.padding(bottom = 5.dp)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(neutralGlassBrush)
                                        .border(1.dp, edgeBrush, RoundedCornerShape(14.dp))
                                        .clickable {
                                            isFavorite = !isFavorite
                                            syncDraft(nextIsFavorite = isFavorite)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isFavorite) Icons.Rounded.Star
                                        else Icons.Rounded.StarBorder,
                                        contentDescription =
                                            if (isFavorite) "取消收藏" else "收藏",
                                        tint = if (isFavorite) Color(0xFFFF9500)
                                        else mutedColor
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = if (isCompactKeyboardViewport) {
                                Modifier.fillMaxWidth()
                            } else {
                                Modifier.weight(1f).fillMaxWidth()
                            }
                        ) {
                            Text("附加信息 (最多 8 行)", fontSize = dimens.textSm, fontWeight = LaClaveBoldWeight, color = mutedColor, modifier = Modifier.padding(bottom = 5.dp))
                            LaClaveInputBox(
                                value = extra,
                                onValueChange = {
                                    if (it.lines().size <= 8) {
                                        extra = it
                                        syncDraft(nextExtra = it)
                                    } else onShowAlert("最多输入 8 行")
                                },
                                placeholder = "如密保问题...",
                                isDark = isDark,
                                singleLine = false,
                                minHeight = 60.dp,
                                internalScroll = !isCompactKeyboardViewport,
                                modifier = if (isCompactKeyboardViewport) {
                                    Modifier.fillMaxWidth().height(96.dp)
                                } else {
                                    Modifier.weight(1f).fillMaxWidth()
                                }
                            )
                        }
                        }
                    }

                    HorizontalDivider(color = dividerColor)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(horizontal = 25.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp)
                    ) {
                        val btnModifier = if (fontMode == "large") Modifier.weight(1f).height(56.dp) else Modifier.weight(1f)
                        Box(
                            modifier = btnModifier
                                .shadow(
                                    elevation = 7.dp,
                                    shape = RoundedCornerShape(16.dp),
                                    clip = false,
                                    ambientColor = Color.Black.copy(
                                        alpha = if (isDark) 0.40f else 0.10f
                                    ),
                                    spotColor = Color.Black.copy(
                                        alpha = if (isDark) 0.40f else 0.10f
                                    )
                                )
                                .clip(RoundedCornerShape(16.dp))
                                .background(neutralGlassBrush)
                                .border(1.dp, edgeBrush, RoundedCornerShape(16.dp))
                                .jellyClickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 16.dp)
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(highlightBrush)
                            )
                            Text(
                                text = "取消",
                                fontSize = dimens.textLg,
                                fontWeight = LaClaveBoldWeight,
                                color = primaryText,
                                modifier = if (fontMode != "large") {
                                    Modifier.padding(vertical = 15.dp)
                                } else {
                                    Modifier
                                }
                            )
                        }
                        Box(
                            modifier = btnModifier
                                .shadow(10.dp, RoundedCornerShape(16.dp), ambientColor = activeAccent, spotColor = activeAccent)
                                .clip(RoundedCornerShape(16.dp))
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            lerp(activeAccent, Color.White, 0.18f),
                                            activeAccent,
                                            lerp(activeAccent, Color.Black, 0.07f)
                                        )
                                    )
                                )
                                .border(
                                    1.dp,
                                    Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.45f),
                                            Color.White.copy(alpha = 0.08f)
                                        )
                                    ),
                                    RoundedCornerShape(16.dp)
                                )
                                .jellyClickable {
                                    val finalCat = if (isCustomCategory) customCategoryName.trim() else selectedCategory
                                    if (title.isBlank() || finalCat.isBlank() || (account.isBlank() && password.isBlank())) {
                                        onShowAlert("请填写标题，并提供账号或密码！")
                                        return@jellyClickable
                                    }
                                    val note = PassNoteDto(
                                        id = cachedEditingId ?: System.currentTimeMillis(),
                                        title = title.trim(),
                                        category = finalCat,
                                        color = categoryColorMap[finalCat] ?: selectedColorHex,
                                        account = account.trim(),
                                        password = password,
                                        extra = extra.trim(),
                                        iconBase64 = iconBase64,
                                        iconId = iconId,
                                        updatedAt = System.currentTimeMillis(),
                                        isFavorite = isFavorite,
                                        lastUsedAt = editingNote?.lastUsedAt ?: 0L,
                                        createdAt = editingNote?.createdAt ?: 0L,
                                        tags = VaultListLogic.parseTagsInput(tagsInput),
                                        groupId = editingNote?.groupId
                                    )
                                    onSave(note)
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(horizontal = 16.dp)
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(highlightBrush)
                            )
                            Text(
                                text = "确认保存",
                                fontSize = dimens.textLg,
                                fontWeight = LaClaveBoldWeight,
                                color = onAccentColor(isDark),
                                modifier = if (fontMode != "large") {
                                    Modifier.padding(vertical = 15.dp)
                                } else {
                                    Modifier
                                }
                            )
                        }
                    }
                }
            }
            }
        }
    }
}
