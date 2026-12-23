package com.ricardo.mengfuqiao.ui.vault

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.ricardo.mengfuqiao.ui.theme.LocalIsDarkTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.vault.TotpAlgorithm
import com.ricardo.mengfuqiao.data.vault.TotpItem
import com.ricardo.mengfuqiao.data.vault.TotpLogic
import com.ricardo.mengfuqiao.data.vault.TotpPayload
import com.ricardo.mengfuqiao.data.vault.VaultListLogic
import com.ricardo.mengfuqiao.ui.components.TopSheet
import com.ricardo.mengfuqiao.ui.components.rememberAppHaptics
import com.ricardo.mengfuqiao.ui.passwords.BrandIconView
import com.ricardo.mengfuqiao.ui.passwords.BrandIcons
import com.ricardo.mengfuqiao.ui.components.rememberSensitiveGate
import kotlinx.coroutines.delay

/**
 * 动态密钥区（阶段6，第二页内独立列表，不与普通密码/资产混杂）：
 * 验证码按周期倒计时刷新、一键复制（60 秒自动清除剪贴板）；
 * 添加支持手动输入密钥与粘贴 otpauth:// 链接（二维码内容）。
 * 密钥加密存储，验证码仅解锁态内存生成，不落盘、不进日志。
 */

private sealed interface TotpEditorState {
    data object New : TotpEditorState
    data class Edit(val itemId: Long) : TotpEditorState
}

/** 编辑器开关状态跨锁定/进程回收恢复（rememberSaveable 用） */
private val TotpEditorStateSaver = Saver<TotpEditorState?, String>(
    save = { state ->
        when (state) {
            null -> ""
            TotpEditorState.New -> "new"
            is TotpEditorState.Edit -> "edit:${state.itemId}"
        }
    },
    restore = { raw ->
        when {
            raw == "new" -> TotpEditorState.New
            raw.startsWith("edit:") ->
                raw.removePrefix("edit:").toLongOrNull()
                    ?.let { TotpEditorState.Edit(it) }
            else -> null
        }
    }
)


/**
 * 磨砂玻璃质感（与底部 LiquidGlassTabBar 同一套手法）：
 * 半透明上亮下沉渐变底 + 顶部高光渐变描边 + 柔和投影；
 * 深色 #454545→#262626 半透明、浅色白→#F1F1F1 半透明，文字沿用主题色保证可读。
 * 圆角统一：卡片/面板 20dp、搜索框 24dp、筛选 chips 18dp、输入框 16dp。
 */
private val TotpGlassCardShape = RoundedCornerShape(20.dp)
private val TotpGlassChipShape = RoundedCornerShape(18.dp)

@Composable
private fun Modifier.totpGlass(
    shape: Shape = TotpGlassCardShape,
    shadowElevation: Dp = 7.dp,
    alphaScale: Float = 1f
): Modifier {
    val isDark = LocalIsDarkTheme.current
    fun a(v: Float) = (v * alphaScale).coerceIn(0f, 1f)
    val brush = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF454545).copy(alpha = a(0.62f)),
                Color(0xFF333333).copy(alpha = a(0.55f)),
                Color(0xFF262626).copy(alpha = a(0.60f))
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = a(0.82f)),
                Color.White.copy(alpha = a(0.62f)),
                Color(0xFFF1F1F1).copy(alpha = a(0.72f))
            )
        )
    }
    val edge = Brush.verticalGradient(
        if (isDark) listOf(
            Color.White.copy(alpha = 0.38f),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.04f)
        ) else listOf(
            Color.White.copy(alpha = 0.95f),
            Color(0xFF0D0D0D).copy(alpha = 0.06f),
            Color(0xFF0D0D0D).copy(alpha = 0.10f)
        )
    )
    return this
        .shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.12f),
            spotColor = Color.Black.copy(alpha = if (isDark) 0.45f else 0.12f)
        )
        .clip(shape)
        .background(brush)
        .border(1.dp, edge, shape)
}

/** 贴在玻璃卡片顶边内侧的一道细高光（同导航栏 innerHighlight） */
@Composable
private fun BoxScope.TotpGlassTopHighlight() {
    val isDark = LocalIsDarkTheme.current
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(horizontal = 28.dp)
            .fillMaxWidth()
            .height(1.dp)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = if (isDark) 0.35f else 0.85f),
                        Color.Transparent
                    )
                )
            )
    )
}

/** 筛选 chip 玻璃层：未选中为磨砂玻璃，选中为主题色玻璃（顶部高光渐变 + 高光描边） */
@Composable
private fun Modifier.totpGlassChip(selected: Boolean, selectedColor: Color): Modifier {
    val isDark = LocalIsDarkTheme.current
    val base = if (selected) {
        Brush.verticalGradient(
            listOf(selectedColor, selectedColor.copy(alpha = 0.90f))
        )
    } else if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF454545).copy(alpha = 0.62f),
                Color(0xFF2B2B2B).copy(alpha = 0.60f)
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.82f),
                Color(0xFFF1F1F1).copy(alpha = 0.72f)
            )
        )
    }
    val edge = Brush.verticalGradient(
        when {
            selected -> listOf(
                Color.White.copy(alpha = 0.55f),
                selectedColor.copy(alpha = 0.35f)
            )
            isDark -> listOf(
                Color.White.copy(alpha = 0.38f),
                Color.White.copy(alpha = 0.05f)
            )
            else -> listOf(
                Color.White.copy(alpha = 0.95f),
                Color(0xFF0D0D0D).copy(alpha = 0.10f)
            )
        }
    )
    return this
        .shadow(
            elevation = 3.dp,
            shape = TotpGlassChipShape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f),
            spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f)
        )
        .clip(TotpGlassChipShape)
        .background(base)
        .background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (isDark) 0.12f else 0.28f),
                    Color.Transparent
                )
            )
        )
        .border(1.dp, edge, TotpGlassChipShape)
}

/** 搜索框/输入框玻璃配色：半透明容器 + 顶部高光感描边，文字/标签沿用主题色 */
@Composable
private fun totpGlassFieldColors(): TextFieldColors {
    val isDark = LocalIsDarkTheme.current
    return OutlinedTextFieldDefaults.colors(
        focusedContainerColor = if (isDark) Color(0xFF383838).copy(alpha = 0.72f)
            else Color.White.copy(alpha = 0.78f),
        unfocusedContainerColor = if (isDark) Color(0xFF333333).copy(alpha = 0.58f)
            else Color.White.copy(alpha = 0.62f),
        focusedBorderColor = if (isDark) Color.White.copy(alpha = 0.45f)
            else Color(0xFF0D0D0D).copy(alpha = 0.28f),
        unfocusedBorderColor = if (isDark) Color.White.copy(alpha = 0.16f)
            else Color(0xFF0D0D0D).copy(alpha = 0.10f)
    )
}

/** 搜索框柔和投影（形状与框体一致） */
@Composable
private fun Modifier.totpGlassFieldShadow(shape: Shape): Modifier {
    val isDark = LocalIsDarkTheme.current
    return this.shadow(
        elevation = 5.dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f),
        spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f)
    )
}

@Composable
fun TotpSection(
    items: List<TotpItem>,
    plaintextDisplay: Boolean = false,
    copyRequiresAuth: Boolean = true,
    onSaveTotp: (PassNoteDto) -> Unit,
    onToggleFavorite: (TotpItem) -> Unit,
    onDeleteTotp: (Long) -> Unit,
    onCopyCode: (TotpItem, String) -> Unit
) {
    val haptics = rememberAppHaptics()
    var query by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf<String?>(null) }
    var sortMode by remember { mutableStateOf(0) } // 0 名称 1 最近使用 2 添加时间
    // 长按条目打开的操作面板（编辑/删除等）；点击不再弹详情页
    var detailId by remember { mutableStateOf<Long?>(null) }
    // 明文显示开启时点小眼睛临时隐藏的条目
    var hiddenIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var editor by rememberSaveable(stateSaver = TotpEditorStateSaver) {
        mutableStateOf<TotpEditorState?>(null)
    }
    // 编辑会话号：每次主动打开 +1 让表单全新；锁定/回收恢复时不变，表单原样回来
    var editorSession by rememberSaveable { mutableIntStateOf(0) }
    fun openEditor(state: TotpEditorState) {
        editorSession++
        editor = state
    }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // 验证码默认遮蔽：验证指纹/锁屏后显示 30 秒（id -> 显示截止时间）
    var revealedUntil by remember {
        mutableStateOf<Map<Long, Long>>(emptyMap())
    }
    var showScanner by remember { mutableStateOf(false) }
    var scanMessage by remember { mutableStateOf<String?>(null) }

    // 倒计时刷新：250ms tick 保证周期切换与进度条平滑
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(250L)
        }
    }

    val categories = remember(items) {
        items.flatMap { it.tags }.distinct().sorted()
    }
    val visible = remember(items, query, favoritesOnly, selectedCategory, sortMode) {
        val filtered = TotpLogic.visibleItems(items, query, favoritesOnly)
            .filter { selectedCategory == null || selectedCategory in it.tags }
        when (sortMode) {
            1 -> filtered.sortedByDescending { it.lastUsedAt }
            2 -> filtered.sortedByDescending { it.createdAt }
            else -> filtered.sortedBy { it.displayIssuer.lowercase() }
        }
    }
    val detailItem = detailId?.let { id -> items.find { it.id == id } }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索发行方、账号或标签") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = "搜索") },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空搜索")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .totpGlassFieldShadow(RoundedCornerShape(24.dp))
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TotpChip("全部", !favoritesOnly && selectedCategory == null) {
                    favoritesOnly = false
                    selectedCategory = null
                }
                TotpChip("★ 收藏", favoritesOnly) { favoritesOnly = !favoritesOnly }
                TotpChip(
                    when (sortMode) {
                        1 -> "排序：最近"
                        2 -> "排序：添加"
                        else -> "排序：名称"
                    },
                    false
                ) { sortMode = (sortMode + 1) % 3 }
                Text(
                    "共 ${items.size} 个",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
            if (categories.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    categories.take(6).forEach { category ->
                        TotpChip(category, selectedCategory == category) {
                            selectedCategory =
                                if (selectedCategory == category) null else category
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            when {
                items.isEmpty() -> TotpEmptyState(
                    title = "还没有动态密钥",
                    hint = "把两步验证（2FA）的密钥加密存放在这里，\n验证码按周期自动刷新",
                    actionLabel = "添加第一个动态密钥",
                    onAction = { openEditor(TotpEditorState.New) }
                )
                visible.isEmpty() -> TotpEmptyState(
                    title = if (query.isNotBlank()) {
                        "没有找到「${query.trim()}」"
                    } else {
                        "还没有收藏的动态密钥"
                    },
                    hint = "换个关键词，或查看全部",
                    actionLabel = "查看全部",
                    onAction = { query = ""; favoritesOnly = false }
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(visible, key = { it.id }) { item ->
                        TotpCard(
                            item = item,
                            nowMs = nowMs,
                            revealed = (plaintextDisplay && item.id !in hiddenIds) ||
                                nowMs < (revealedUntil[item.id] ?: 0L),
                            plaintextDisplay = plaintextDisplay,
                            copyRequiresAuth = copyRequiresAuth,
                            onReveal = {
                                revealedUntil = revealedUntil +
                                    (item.id to System.currentTimeMillis() + 30_000L)
                            },
                            onHide = {
                                revealedUntil = revealedUntil - item.id
                                if (plaintextDisplay) hiddenIds = hiddenIds + item.id
                            },
                            onShowAgain = { hiddenIds = hiddenIds - item.id },
                            onLongClick = { haptics.tick(); detailId = item.id },
                            onToggleFavorite = { onToggleFavorite(item) },
                            onCopyCode = { code -> haptics.tap(); onCopyCode(item, code) }
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FloatingActionButton(onClick = { showScanner = true }) {
                Icon(Icons.Rounded.QrCodeScanner, contentDescription = "扫码添加动态密钥")
            }
            FloatingActionButton(onClick = { openEditor(TotpEditorState.New) }) {
                Icon(Icons.Rounded.Add, contentDescription = "添加动态密钥")
            }
        }
        scanMessage?.let { msg ->
            Text(
                msg,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(bottom = 92.dp, start = 24.dp, end = 24.dp)
                    .totpGlass(RoundedCornerShape(14.dp), shadowElevation = 4.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }

    if (showScanner) {
        QrScannerSheet(
            onDismiss = { showScanner = false },
            onScanned = { text ->
                showScanner = false
                val migration = TotpLogic.parseMigrationUri(text)
                when {
                    migration.isNotEmpty() -> {
                        val now = System.currentTimeMillis()
                        migration.forEachIndexed { index, (payload, title) ->
                            val withIcon = payload.copy(
                                iconId = BrandIcons.matchIconName(payload.issuer)?.id
                                    ?: BrandIcons.match(title)?.id
                            )
                            onSaveTotp(
                                TotpLogic.toDto(
                                    TotpItem(
                                        id = now + index,
                                        title = title,
                                        payload = withIcon,
                                        createdAt = now + index,
                                        updatedAt = now
                                    )
                                )
                            )
                        }
                        scanMessage = "已扫码导入 ${migration.size} 个动态密钥"
                    }
                    else -> when (val result = TotpLogic.parseOtpAuthUri(text)) {
                        is TotpLogic.OtpAuthParseResult.Success -> {
                            val now = System.currentTimeMillis()
                            val payload = result.payload.copy(
                                iconId = BrandIcons.matchIconName(
                                    result.payload.issuer
                                )?.id ?: BrandIcons.match(result.suggestedTitle)?.id
                            )
                            onSaveTotp(
                                TotpLogic.toDto(
                                    TotpItem(
                                        id = now,
                                        title = result.suggestedTitle,
                                        payload = payload,
                                        createdAt = now,
                                        updatedAt = now
                                    )
                                )
                            )
                            scanMessage = "已扫码添加「${result.suggestedTitle}」"
                        }
                        is TotpLogic.OtpAuthParseResult.Failure ->
                            scanMessage = result.message
                    }
                }
            }
        )
    }

    detailItem?.let { item ->
        TotpDetailSheet(
            item = item,
            nowMs = nowMs,
            onDismiss = { detailId = null },
            onToggleFavorite = { onToggleFavorite(item) },
            onEdit = {
                detailId = null
                openEditor(TotpEditorState.Edit(item.id))
            },
            onDelete = {
                detailId = null
                onDeleteTotp(item.id)
            },
            onNextCounter = {
                onSaveTotp(
                    TotpLogic.toDto(
                        item.copy(
                            payload = item.payload.copy(
                                counter = item.payload.counter + 1
                            ),
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                )
            }
        )
    }

    when (val state = editor) {
        is TotpEditorState.New -> TotpEditorSheet(
            existing = null,
            session = editorSession,
            allItems = items,
            onDismiss = { editor = null },
            onSave = { dto ->
                editor = null
                onSaveTotp(dto)
            }
        )
        is TotpEditorState.Edit -> {
            val existing = items.find { it.id == state.itemId }
            if (existing != null) {
                TotpEditorSheet(
                    existing = existing,
                    session = editorSession,
                    allItems = items,
                    onDismiss = { editor = null },
                    onSave = { dto ->
                        editor = null
                        onSaveTotp(dto)
                    }
                )
            }
        }
        null -> Unit
    }
}

@Composable
private fun TotpChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(durationMillis = 180),
        label = "totp_chip_bg"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(durationMillis = 180),
        label = "totp_chip_text"
    )
    Box(
        modifier = Modifier
            .totpGlassChip(selected, bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TotpCard(
    item: TotpItem,
    nowMs: Long,
    revealed: Boolean,
    plaintextDisplay: Boolean,
    copyRequiresAuth: Boolean,
    onReveal: () -> Unit,
    onHide: () -> Unit,
    onShowAgain: () -> Unit,
    onLongClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCopyCode: (String) -> Unit,
    onNextCounter: () -> Unit = {}
) {
    val code = remember(item, nowMs / 1000L) { TotpLogic.codeAt(item, nowMs) }
    val remaining = TotpLogic.remainingSeconds(item.payload.periodSeconds, nowMs)
    val fraction = TotpLogic.remainingFraction(item.payload.periodSeconds, nowMs)
    val expiring = remaining <= 5
    val sensitiveGate = rememberSensitiveGate()

    fun copyCode() {
        val current = code ?: return
        if (copyRequiresAuth) {
            sensitiveGate("复制验证码") { onCopyCode(current) }
        } else {
            onCopyCode(current)
        }
    }
    Box(
        modifier = Modifier.fillMaxWidth()
            .totpGlass()
            // 点击条目不弹详情；长按打开编辑/删除等操作面板
            .combinedClickable(onClick = {}, onLongClick = onLongClick)
    ) {
        TotpGlassTopHighlight()
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandIconView(
                    title = item.displayIssuer,
                    fallbackColorHex = null,
                    size = 44.dp,
                    iconBase64 = item.payload.customIconBase64,
                    iconId = item.payload.iconId
                )
                Spacer(Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        item.displayIssuer,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        item.payload.account.ifBlank { "动态密钥" },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(40.dp)) {
                    Icon(
                        if (item.isFavorite) Icons.Rounded.Star
                        else Icons.Rounded.StarBorder,
                        contentDescription = if (item.isFavorite) "取消收藏" else "收藏",
                        tint = if (item.isFavorite) Color(0xFFFF9500)
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when {
                        code == null -> "密钥无效"
                        revealed -> TotpLogic.formatCode(code)
                        else -> "••• •••"
                    },
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (expiring && code != null) {
                        Color(0xFFD70015)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.weight(1f)
                        .clickable(enabled = code != null) { copyCode() }
                )
                Text(
                    "${remaining}s",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (expiring) Color(0xFFD70015)
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (code != null) {
                    IconButton(
                        onClick = {
                            when {
                                revealed -> onHide()
                                plaintextDisplay -> onShowAgain()
                                else -> sensitiveGate("查看验证码") { onReveal() }
                            }
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            if (revealed) Icons.Rounded.VisibilityOff
                            else Icons.Rounded.Visibility,
                            contentDescription = if (revealed) "隐藏验证码" else "查看验证码",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = { copyCode() },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "复制验证码",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = if (expiring) Color(0xFFFF3B30) else Color(0xFF0A84FF),
                trackColor = Color(0xFF0A84FF).copy(alpha = 0.15f)
            )
        }
    }
}

@Composable
private fun TotpEmptyState(
    title: String,
    hint: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(76.dp)
                .totpGlass(CircleShape, shadowElevation = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Timer,
                contentDescription = null,
                tint = Color(0xFF0A84FF),
                modifier = Modifier.size(36.dp)
            )
        }
        Spacer(Modifier.height(18.dp))
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            hint,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onAction, shape = RoundedCornerShape(16.dp)) {
            Text(actionLabel)
        }
    }
}

@Composable
private fun TotpDetailSheet(
    item: TotpItem,
    nowMs: Long,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onNextCounter: () -> Unit = {}
) {
    // 长按操作面板：只放信息与编辑/删除，不再显示验证码（点验证码复制、点小眼睛看明文）

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandIconView(
                    title = item.displayIssuer,
                    fallbackColorHex = null,
                    size = 48.dp,
                    iconBase64 = item.payload.customIconBase64,
                    iconId = item.payload.iconId
                )
                Spacer(Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.displayIssuer, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        item.payload.account.ifBlank { "动态密钥" },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        if (item.isFavorite) Icons.Rounded.Star
                        else Icons.Rounded.StarBorder,
                        contentDescription = if (item.isFavorite) "取消收藏" else "收藏",
                        tint = if (item.isFavorite) Color(0xFFFF9500)
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "${item.algorithm.key} · ${item.payload.digits} 位 · 周期 ${item.payload.periodSeconds} 秒",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (item.payload.note.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text("备注", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(item.payload.note, fontSize = 15.sp)
            }
            if (item.tags.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    item.tags.joinToString("  ") { "#$it" },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(22.dp))
            if (item.payload.type.equals("HOTP", ignoreCase = true)) {
                Button(
                    onClick = onNextCounter,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("下一个验证码（计数器 ${item.payload.counter} → ${item.payload.counter + 1}）") }
                Spacer(Modifier.height(12.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onEdit,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("编辑")
                }
                TextButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = null,
                        tint = Color(0xFFD70015),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("删除", color = Color(0xFFD70015))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TotpEditorSheet(
    existing: TotpItem?,
    session: Int = 0,
    allItems: List<TotpItem>,
    onDismiss: () -> Unit,
    onSave: (PassNoteDto) -> Unit
) {
    // 表单 rememberSaveable：切后台/锁定/进程回收后原样恢复（session 区分主动重开）
    val editorKey = (existing?.id ?: -1L) to session
    var title by rememberSaveable(editorKey) { mutableStateOf(existing?.title ?: "") }
    var issuer by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.issuer ?: "")
    }
    var account by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.account ?: "")
    }
    var secret by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.secret ?: "")
    }
    var algorithm by rememberSaveable(editorKey) {
        mutableStateOf(existing?.algorithm ?: TotpAlgorithm.SHA1)
    }
    var digits by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.digits ?: 6)
    }
    var periodText by rememberSaveable(editorKey) {
        mutableStateOf((existing?.payload?.periodSeconds ?: 30).toString())
    }
    var entryType by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.type?.uppercase() ?: "TOTP")
    }
    var counterText by rememberSaveable(editorKey) {
        mutableStateOf((existing?.payload?.counter ?: 0L).toString())
    }
    var note by rememberSaveable(editorKey) { mutableStateOf(existing?.payload?.note ?: "") }
    var tagsInput by rememberSaveable(editorKey) {
        mutableStateOf(existing?.tags?.joinToString("，") ?: "")
    }
    var uriInput by rememberSaveable(editorKey) { mutableStateOf("") }
    var iconId by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.iconId)
    }
    var customIconBase64 by rememberSaveable(editorKey) {
        mutableStateOf(existing?.payload?.customIconBase64)
    }
    var showIconPicker by remember(editorKey) { mutableStateOf(false) }
    var showEditorScanner by remember(editorKey) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val iconImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val input = context.contentResolver.openInputStream(uri)
                val bitmap = android.graphics.BitmapFactory.decodeStream(input)
                input?.close()
                if (bitmap != null) {
                    val scaled = android.graphics.Bitmap.createScaledBitmap(
                        bitmap, 192, 192, true
                    )
                    val out = java.io.ByteArrayOutputStream()
                    scaled.compress(
                        android.graphics.Bitmap.CompressFormat.PNG, 100, out
                    )
                    customIconBase64 = android.util.Base64.encodeToString(
                        out.toByteArray(), android.util.Base64.NO_WRAP
                    )
                    iconId = null
                }
            }
        }
    }
    var secretVisible by remember(editorKey) { mutableStateOf(false) }
    // 显示 TOTP 密钥的二次验证门控；动态码复制时效短，不验证
    val sensitiveGate = rememberSensitiveGate()
    var errorText by remember(editorKey) { mutableStateOf<String?>(null) }
    var duplicateWarned by remember(editorKey) { mutableStateOf(false) }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 700.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text(
                if (existing == null) "添加动态密钥" else "编辑动态密钥",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "密钥加密存储，解锁后才能查看验证码",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))

            if (existing == null) {
                OutlinedTextField(
                    value = uriInput,
                    onValueChange = { uriInput = it },
                    label = { Text("粘贴 otpauth:// 链接（二维码内容）") },
                    placeholder = { Text("otpauth://totp/...?secret=...") },
                    singleLine = false,
                    minLines = 2,
                    shape = RoundedCornerShape(16.dp),
                    colors = totpGlassFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = {
                        when (val result = TotpLogic.parseOtpAuthUri(uriInput)) {
                            is TotpLogic.OtpAuthParseResult.Failure ->
                                errorText = result.message
                            is TotpLogic.OtpAuthParseResult.Success -> {
                                title = result.suggestedTitle
                                issuer = result.payload.issuer
                                account = result.payload.account
                                secret = result.payload.secret
                                algorithm =
                                    TotpAlgorithm.fromKey(result.payload.algorithm)
                                digits = result.payload.digits
                                periodText = result.payload.periodSeconds.toString()
                        entryType = result.payload.type.uppercase()
                        counterText = result.payload.counter.toString()
                                errorText = null
                                duplicateWarned = false
                            }
                        }
                    },
                    enabled = uriInput.isNotBlank()
                ) {
                    Text("解析链接并填入下方")
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { showEditorScanner = true }) {
                    Icon(
                        Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("扫码填入")
                }
                Spacer(Modifier.height(8.dp))
            }

            // 图标选择：真实品牌 logo（编号随备份保存）或自定义图片
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandIconView(
                    title = issuer.ifBlank { title.ifBlank { "动态密钥" } },
                    fallbackColorHex = null,
                    size = 48.dp,
                    iconBase64 = customIconBase64,
                    iconId = iconId
                )
                Spacer(Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        when {
                            customIconBase64 != null -> "自定义图标"
                            iconId != null -> "图标 #$iconId · " +
                                (BrandIcons.byId(iconId)?.name ?: "")
                            else -> "按发行方自动匹配图标"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "编号随加密备份保存，导入后对应恢复",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { showIconPicker = true }) { Text("选择图标") }
            }
            Row {
                TextButton(onClick = { iconImageLauncher.launch("image/*") }) {
                    Text(if (customIconBase64 == null) "导入自定义图标" else "更换自定义图标")
                }
                if (customIconBase64 != null || iconId != null) {
                    TextButton(onClick = {
                        customIconBase64 = null
                        iconId = null
                    }) { Text("恢复自动匹配") }
                }
            }
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("标题 *") },
                placeholder = { Text("如：GitHub") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = issuer,
                onValueChange = { issuer = it },
                label = { Text("发行方 / 应用名称") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = account,
                onValueChange = { account = it },
                label = { Text("账号标识") },
                placeholder = { Text("邮箱或用户名") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it; duplicateWarned = false },
                label = { Text("密钥（Base32）*") },
                placeholder = { Text("如 JBSWY3DPEHPK3PXP，可带空格分组") },
                singleLine = false,
                visualTransformation = if (secretVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            if (secretVisible) {
                                secretVisible = false
                            } else {
                                sensitiveGate("查看密钥") { secretVisible = true }
                            }
                        }
                    ) {
                        Icon(
                            if (secretVisible) Icons.Rounded.VisibilityOff
                            else Icons.Rounded.Visibility,
                            contentDescription = if (secretVisible) "隐藏密钥" else "显示密钥"
                        )
                    }
                },
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))

            Text("类型", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("TOTP" to "TOTP 时间型", "HOTP" to "HOTP 计数器", "STEAM" to "Steam")
                    .forEach { (key, label) ->
                        TotpChip(label, entryType == key) { entryType = key }
                    }
            }
            if (entryType == "HOTP") {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = counterText,
                    onValueChange = { counterText = it.filter { c -> c.isDigit() } },
                    label = { Text("计数器") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = totpGlassFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(12.dp))
            Text("算法", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TotpAlgorithm.entries.forEach { algo ->
                    TotpChip(algo.key, algorithm == algo) { algorithm = algo }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("位数", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TotpChip("6 位", digits == 6) { digits = 6 }
                TotpChip("8 位", digits == 8) { digits = 8 }
            }
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = periodText,
                onValueChange = { periodText = it.filter { ch -> ch.isDigit() } },
                label = { Text("周期（秒）") },
                placeholder = { Text("30") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注（可选）") },
                singleLine = false,
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                label = { Text("标签（逗号分隔，可选）") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = totpGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )

            errorText?.let { error ->
                Spacer(Modifier.height(12.dp))
                Text(error, fontSize = 14.sp, color = Color(0xFFD70015))
            }

            Spacer(Modifier.height(22.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("取消")
                }
                Button(
                    onClick = {
                        val payload = TotpPayload(
                            issuer = issuer.trim().ifBlank { title.trim() },
                            account = account.trim(),
                            secret = TotpLogic.normalizeSecret(secret),
                            algorithm = algorithm.key,
                            digits = digits,
                            periodSeconds = periodText.toIntOrNull() ?: -1,
                            note = note.trim(),
                            type = entryType,
                            counter = counterText.toLongOrNull() ?: 0L,
                            iconId = iconId ?: BrandIcons.matchIconName(
                                issuer.trim().ifBlank { title.trim() }
                            )?.id,
                            customIconBase64 = customIconBase64
                        )
                        val effectiveTitle =
                            title.trim().ifBlank { payload.issuer }
                        val errors = TotpLogic.validate(effectiveTitle, payload)
                        if (errors.isNotEmpty()) {
                            errorText = errors.joinToString("\n")
                            return@Button
                        }
                        val duplicate = TotpLogic.findDuplicate(
                            allItems, payload, excludeId = existing?.id
                        )
                        if (duplicate != null && !duplicateWarned) {
                            duplicateWarned = true
                            errorText = "已存在相同发行方+账号+密钥的动态密钥" +
                                "「${duplicate.displayIssuer}」，再次点击确认保存将重复添加"
                            return@Button
                        }
                        val now = System.currentTimeMillis()
                        val item = TotpItem(
                            id = existing?.id ?: now,
                            title = effectiveTitle,
                            payload = payload,
                            isFavorite = existing?.isFavorite ?: false,
                            tags = VaultListLogic.parseTagsInput(tagsInput),
                            createdAt = existing?.createdAt ?: now,
                            updatedAt = now,
                            lastUsedAt = existing?.lastUsedAt ?: 0L,
                            schemaVersion = existing?.schemaVersion ?: 1
                        )
                        onSave(TotpLogic.toDto(item))
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (duplicateWarned) "仍要保存" else "确认保存")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showIconPicker) {
        var pickerQuery by remember { mutableStateOf("") }
        val pickerContext = androidx.compose.ui.platform.LocalContext.current
        val pickerBrands = remember(pickerQuery) {
            val q = pickerQuery.trim().lowercase()
            if (q.isEmpty()) {
                BrandIcons.ALL
            } else {
                BrandIcons.ALL.filter { brand ->
                    brand.name.lowercase().contains(q) ||
                        brand.id.toString() == q ||
                        brand.aliases.any { it.lowercase().contains(q) }
                }
            }
        }
        // v2.2.0 图标包图标：与内置图标一起搜索，选中后以自定义图标存入条目
        val pickerImported = remember(pickerQuery) {
            val q = pickerQuery.trim().lowercase()
            com.ricardo.mengfuqiao.data.icons.IconPackStore.list(pickerContext)
                .filter { icon ->
                    q.isEmpty() || icon.name.lowercase().contains(q) ||
                        icon.aliases.any { it.lowercase().contains(q) }
                }
        }
        TopSheet(onDismissRequest = { showIconPicker = false }) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("选择图标", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = pickerQuery,
                    onValueChange = { pickerQuery = it },
                    placeholder = { Text("搜索品牌或编号，如 Binance / 1003") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = totpGlassFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.height(420.dp)
                ) {
                    gridItems(pickerImported) { icon ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .totpGlass(RoundedCornerShape(16.dp), shadowElevation = 3.dp)
                                .clickable {
                                    val b64 = com.ricardo.mengfuqiao.data.icons
                                        .IconPackStore.base64Of(pickerContext, icon)
                                    if (b64 != null) {
                                        customIconBase64 = b64
                                        iconId = null
                                        if (title.isBlank()) title = icon.name
                                        if (issuer.isBlank()) issuer = icon.name
                                    }
                                    showIconPicker = false
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            BrandIconView(
                                title = icon.name,
                                fallbackColorHex = null,
                                size = 46.dp,
                                iconBase64 = remember(icon.relativePath) {
                                    com.ricardo.mengfuqiao.data.icons
                                        .IconPackStore.base64Of(pickerContext, icon)
                                }
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "${icon.name} · 图标包",
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    gridItems(pickerBrands) { brand ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .totpGlass(RoundedCornerShape(16.dp), shadowElevation = 3.dp)
                                .clickable {
                                iconId = brand.id
                                customIconBase64 = null
                                if (title.isBlank()) title = brand.name
                                if (issuer.isBlank()) issuer = brand.name
                                showIconPicker = false
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            BrandIconView(
                                title = brand.name,
                                fallbackColorHex = null,
                                size = 46.dp,
                                iconId = brand.id
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "${brand.name} · #${brand.id}",
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { showIconPicker = false }) {
                        Text("取消")
                    }
                }
            }
        }
    }

    if (showEditorScanner) {
        QrScannerSheet(
            onDismiss = { showEditorScanner = false },
            onScanned = { text ->
                showEditorScanner = false
                uriInput = text
                when (val result = TotpLogic.parseOtpAuthUri(text)) {
                    is TotpLogic.OtpAuthParseResult.Success -> {
                        title = result.suggestedTitle
                        issuer = result.payload.issuer
                        account = result.payload.account
                        secret = result.payload.secret
                        algorithm = TotpAlgorithm.fromKey(result.payload.algorithm)
                        digits = result.payload.digits
                        periodText = result.payload.periodSeconds.toString()
                        iconId = BrandIcons.matchIconName(
                            result.payload.issuer
                        )?.id ?: BrandIcons.match(result.suggestedTitle)?.id
                        errorText = null
                        duplicateWarned = false
                    }
                    is TotpLogic.OtpAuthParseResult.Failure ->
                        errorText = result.message
                }
            }
        )
    }
}
