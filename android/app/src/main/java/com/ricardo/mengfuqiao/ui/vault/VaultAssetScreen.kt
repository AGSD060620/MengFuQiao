package com.ricardo.mengfuqiao.ui.vault

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.StickyNote2
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.ricardo.mengfuqiao.ui.theme.LocalIsDarkTheme
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.vault.AssetField
import com.ricardo.mengfuqiao.data.vault.AssetItem
import com.ricardo.mengfuqiao.data.vault.AssetLogic
import com.ricardo.mengfuqiao.data.vault.AssetPayload
import com.ricardo.mengfuqiao.data.vault.AssetTemplates
import com.ricardo.mengfuqiao.data.vault.AssetType
import com.ricardo.mengfuqiao.data.vault.ExpiryInfo
import com.ricardo.mengfuqiao.data.vault.ExpiryStatus
import com.ricardo.mengfuqiao.data.vault.TotpItem
import com.ricardo.mengfuqiao.data.vault.VaultListLogic
import com.ricardo.mengfuqiao.ui.components.TopSheet
import com.ricardo.mengfuqiao.ui.components.rememberSensitiveGate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 保险库页（阶段5 第二页）：银行卡 / 证件 / 安全笔记 / Wi-Fi / 软件许可证 /
 * 自定义资产。转盘分块：同一模块（类型）条目放一块，自定义资产按名字（trim 后相同）放一块；点一块在下方显示该块账号密码；
 * 图标取名字前两字做文字图标（无品牌图标时统一如此）。列表只显示图标+标题+类型+脱敏摘要（解锁后内存生成）；
 * 敏感字段默认脱敏、点击显示；复制走 60 秒自动清除剪贴板；
 * 到期提醒为本地计算列表角标，不申请通知权限。
 */

fun assetTypeIcon(type: AssetType): ImageVector = when (type) {
    AssetType.BANK_CARD -> Icons.Rounded.CreditCard
    AssetType.IDENTITY -> Icons.Rounded.Badge
    AssetType.SECURE_NOTE -> Icons.Rounded.StickyNote2
    AssetType.WIFI -> Icons.Rounded.Wifi
    AssetType.LICENSE -> Icons.Rounded.VpnKey
    AssetType.CUSTOM -> Icons.Rounded.Category
}

private fun parseColorHex(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }
        .getOrDefault(Color(0xFF5D5D5D))

private sealed interface AssetEditorState {
    data class New(val type: AssetType) : AssetEditorState
    data class Edit(val assetId: Long) : AssetEditorState
}

private enum class VaultSection { ASSETS, TOTP }


/**
 * 磨砂玻璃质感（与底部 LiquidGlassTabBar 同一套手法）：
 * 半透明上亮下沉渐变底 + 顶部高光渐变描边 + 柔和投影；
 * 深色 #454545→#262626 半透明、浅色白→#F1F1F1 半透明，文字沿用主题色保证可读。
 * 圆角统一：卡片/面板 20dp、搜索框 24dp、筛选 chips 18dp、输入框 16dp。
 */
private val AssetGlassCardShape = RoundedCornerShape(20.dp)
private val AssetGlassChipShape = RoundedCornerShape(18.dp)

@Composable
private fun Modifier.assetGlass(
    shape: Shape = AssetGlassCardShape,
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
private fun BoxScope.AssetGlassTopHighlight() {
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
private fun Modifier.assetGlassChip(selected: Boolean, selectedColor: Color): Modifier {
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
            shape = AssetGlassChipShape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f),
            spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f)
        )
        .clip(AssetGlassChipShape)
        .background(base)
        .background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (isDark) 0.12f else 0.28f),
                    Color.Transparent
                )
            )
        )
        .border(1.dp, edge, AssetGlassChipShape)
}

/** 搜索框/输入框玻璃配色：半透明容器 + 顶部高光感描边，文字/标签沿用主题色 */
@Composable
private fun assetGlassFieldColors(): TextFieldColors {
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
private fun Modifier.assetGlassFieldShadow(shape: Shape): Modifier {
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
fun VaultAssetScreen(
    assets: List<AssetItem>,
    allowCopy: Boolean,
    onSaveAsset: (PassNoteDto) -> Unit,
    onToggleFavorite: (AssetItem) -> Unit,
    onDeleteAsset: (Long) -> Unit,
    onCopyField: (AssetItem, String, String) -> Unit,
    // 阶段6 动态密钥（第二页内独立列表）
    totps: List<TotpItem> = emptyList(),
    totpPlaintextDisplay: Boolean = false,
    totpCopyRequiresAuth: Boolean = true,
    onSaveTotp: (PassNoteDto) -> Unit = {},
    onToggleFavoriteTotp: (TotpItem) -> Unit = {},
    onDeleteTotp: (Long) -> Unit = {},
    onCopyTotpCode: (TotpItem, String) -> Unit = { _, _ -> }
) {
    var section by remember { mutableStateOf(VaultSection.ASSETS) }
    var query by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf<AssetType?>(null) }
    var favoritesOnly by remember { mutableStateOf(false) }
    var detailId by remember { mutableStateOf<Long?>(null) }
    // 同名堆叠展开的项目名（trim 后标题）；null 表示未展开
    var stackTitle by remember { mutableStateOf<String?>(null) }
    var showTypePicker by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<AssetEditorState?>(null) }

    val visible = remember(assets, query, typeFilter, favoritesOnly) {
        AssetLogic.visibleAssets(assets, query, typeFilter, favoritesOnly)
    }
    // 转盘分块：同一模块（类型）放一块；自定义资产名字相同放一块
    // （空名自定义各自独立，避免无名条目被误堆在一起）
    val wheelGroups = remember(visible) {
        visible.groupBy { asset ->
            if (asset.type == AssetType.CUSTOM) {
                "custom:" + asset.title.trim().ifBlank { "\u0000blank-${asset.id}" }
            } else {
                "type:" + asset.type.name
            }
        }.map { (key, members) ->
            val first = members.first()
            VaultWheelGroup(
                key = key,
                label = if (first.type == AssetType.CUSTOM) {
                    first.title.trim().ifBlank { "未命名" }
                } else {
                    first.type.label
                },
                type = first.type,
                members = members
            )
        }
    }
    var selectedWheelKey by remember { mutableStateOf<String?>(null) }
    val selectedGroup = wheelGroups.firstOrNull { it.key == selectedWheelKey }
        ?: wheelGroups.firstOrNull()
    val today = remember { AssetLogic.todayEpochDay() }
    val detailAsset = detailId?.let { id -> assets.find { it.id == id } }

    Box(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(
                    "若梦",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    "资产 ${assets.size} 项 · 动态密钥 ${totps.size} 个",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // 阶段6：保险库资产 / 动态密钥 分段切换（动态密钥独立列表不混杂）
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .assetGlass(shadowElevation = 5.dp)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    VaultSection.ASSETS to "保险库资产",
                    VaultSection.TOTP to "动态密钥"
                ).forEach { (target, label) ->
                    val selected = section == target
                    Box(
                        modifier = Modifier.weight(1f)
                            .then(
                                if (selected) {
                                    // 选中指示器：比底更实的玻璃胶囊（同导航栏 indicator）
                                    Modifier.assetGlass(
                                        RoundedCornerShape(16.dp),
                                        shadowElevation = 5.dp,
                                        alphaScale = 1.25f
                                    )
                                } else {
                                    Modifier.clip(RoundedCornerShape(16.dp))
                                }
                            )
                            .clickable { section = target }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            fontSize = 14.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
            if (section == VaultSection.TOTP) {
                TotpSection(
                    items = totps,
                    plaintextDisplay = totpPlaintextDisplay,
                    copyRequiresAuth = totpCopyRequiresAuth,
                    onSaveTotp = onSaveTotp,
                    onToggleFavorite = onToggleFavoriteTotp,
                    onDeleteTotp = onDeleteTotp,
                    onCopyCode = onCopyTotpCode
                )
            } else {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索标题、类型或内容") },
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
                colors = assetGlassFieldColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    .assetGlassFieldShadow(RoundedCornerShape(24.dp))
            )

            Row(
                modifier = Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssetFilterChip("全部", typeFilter == null && !favoritesOnly) {
                    typeFilter = null; favoritesOnly = false
                }
                AssetFilterChip("★ 收藏", favoritesOnly) {
                    favoritesOnly = !favoritesOnly
                }
                AssetType.entries.forEach { type ->
                    AssetFilterChip(type.label, typeFilter == type) {
                        typeFilter = if (typeFilter == type) null else type
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            when {
                assets.isEmpty() -> AssetEmptyState(
                    title = "保险库还是空的",
                    hint = "把银行卡、证件、安全笔记、Wi-Fi 密码和软件许可证\n加密存放在这里，只有解锁后才能查看",
                    actionLabel = "添加第一项资产",
                    onAction = { showTypePicker = true }
                )
                visible.isEmpty() && query.isNotBlank() -> AssetEmptyState(
                    title = "没有找到「${query.trim()}」",
                    hint = "换个关键词试试，或清空搜索查看全部",
                    actionLabel = "清空搜索",
                    onAction = { query = "" }
                )
                visible.isEmpty() -> AssetEmptyState(
                    title = if (favoritesOnly) "还没有收藏的资产" else "该类型下暂无资产",
                    hint = "切换筛选，或点右下角 + 添加资产",
                    actionLabel = "查看全部",
                    onAction = { typeFilter = null; favoritesOnly = false }
                )
                else -> Column(
                    modifier = Modifier.fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 92.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    VaultWheel(
                        groups = wheelGroups,
                        selectedKey = selectedGroup?.key,
                        onSelect = { selectedWheelKey = it }
                    )
                    Spacer(Modifier.height(14.dp))
                    selectedGroup?.let { group ->
                        VaultWheelPanel(
                            group = group,
                            todayEpochDay = today,
                            allowCopy = allowCopy,
                            onOpenMember = { detailId = it.id },
                            onToggleFavorite = onToggleFavorite,
                            onCopyField = onCopyField
                        )
                    }
                }
            }
            }
        }

        if (section == VaultSection.ASSETS) {
            FloatingActionButton(
                onClick = { showTypePicker = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "添加资产")
            }
        }
    }

    // ---- 类型选择 ----
    if (showTypePicker) {
        TopSheet(onDismissRequest = { showTypePicker = false }) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("添加资产", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "所有内容加密存储，解锁后才能查看",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                AssetType.entries.forEach { type ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .assetGlass(shadowElevation = 3.dp)
                            .clickable {
                                showTypePicker = false
                                editor = AssetEditorState.New(type)
                            }
                            .padding(vertical = 12.dp, horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssetTypeBadge(type, size = 44)
                        Spacer(Modifier.size(14.dp))
                        Column {
                            Text(type.label, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Text(
                                assetTypeHint(type),
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    // ---- 同名堆叠展开：该项目全部条目，点单条进原有详情 ----
    stackTitle?.let { title ->
        val members = visible.filter { it.title.trim() == title }
        LaunchedEffect(title, members.isEmpty()) {
            if (members.isEmpty()) stackTitle = null
        }
        if (members.isNotEmpty()) {
            AssetStackSheet(
                title = title,
                members = members,
                todayEpochDay = today,
                onDismiss = { stackTitle = null },
                onOpenMember = { asset ->
                    stackTitle = null
                    detailId = asset.id
                },
                onToggleFavorite = onToggleFavorite
            )
        }
    }

    // ---- 详情 ----
    detailAsset?.let { asset ->
        AssetDetailSheet(
            asset = asset,
            todayEpochDay = today,
            allowCopy = allowCopy,
            onDismiss = { detailId = null },
            onToggleFavorite = { onToggleFavorite(asset) },
            onEdit = {
                detailId = null
                editor = AssetEditorState.Edit(asset.id)
            },
            onDelete = {
                detailId = null
                onDeleteAsset(asset.id)
            },
            onCopyField = { label, value -> onCopyField(asset, label, value) }
        )
    }

    // ---- 编辑器 ----
    when (val state = editor) {
        is AssetEditorState.New -> AssetEditorSheet(
            type = state.type,
            existing = null,
            onDismiss = { editor = null },
            onSave = { dto ->
                editor = null
                onSaveAsset(dto)
            }
        )
        is AssetEditorState.Edit -> {
            val existing = assets.find { it.id == state.assetId }
            if (existing != null) {
                AssetEditorSheet(
                    type = existing.type,
                    existing = existing,
                    onDismiss = { editor = null },
                    onSave = { dto ->
                        editor = null
                        onSaveAsset(dto)
                    }
                )
            }
        }
        null -> Unit
    }
}

private fun assetTypeHint(type: AssetType): String = when (type) {
    AssetType.BANK_CARD -> "卡号、有效期、CVV"
    AssetType.IDENTITY -> "身份证、护照、驾照等"
    AssetType.SECURE_NOTE -> "任意私密文本"
    AssetType.WIFI -> "网络名称与密码"
    AssetType.LICENSE -> "软件激活密钥"
    AssetType.CUSTOM -> "自定义字段，自由组合"
}

/** 文字图标柔和配色组（浅色底/字、深色底/字），按名字哈希稳定取一组 */
private data class AssetIconPalette(
    val lightBg: Color, val lightFg: Color,
    val darkBg: Color, val darkFg: Color
)

private val assetIconPalettes = listOf(
    AssetIconPalette(Color(0xFFDCE9FD), Color(0xFF2456A6), Color(0xFF24365C), Color(0xFFA9C6F5)), // 蓝
    AssetIconPalette(Color(0xFFD8F0EE), Color(0xFF0F6B63), Color(0xFF173F3B), Color(0xFF8FD8CF)), // 青
    AssetIconPalette(Color(0xFFDFF3DC), Color(0xFF2E7D32), Color(0xFF23402A), Color(0xFFA5D6A7)), // 绿
    AssetIconPalette(Color(0xFFFDF0D5), Color(0xFF9A6206), Color(0xFF4A3814), Color(0xFFF5CF8A)), // 琥珀
    AssetIconPalette(Color(0xFFFEE7D6), Color(0xFFB25000), Color(0xFF4D2E17), Color(0xFFF7B98A)), // 橙
    AssetIconPalette(Color(0xFFFDE0E4), Color(0xFFB03050), Color(0xFF4D2230), Color(0xFFF4A9BB)), // 玫红
    AssetIconPalette(Color(0xFFE9E2FB), Color(0xFF5E35B1), Color(0xFF35255C), Color(0xFFC3B2F2)), // 紫
    AssetIconPalette(Color(0xFFE0E4FB), Color(0xFF3949AB), Color(0xFF272E5C), Color(0xFFAAB4EE)), // 靛
    AssetIconPalette(Color(0xFFD9F2FB), Color(0xFF0277BD), Color(0xFF173E54), Color(0xFF8FD3F4)), // 天蓝
    AssetIconPalette(Color(0xFFFBE3F1), Color(0xFFAD2A7B), Color(0xFF4D2240), Color(0xFFF2A8D3))  // 粉
)

/**
 * 资产文字图标：取名字前两个字（字母/数字/汉字，跳过符号与空格），
 * 圆角方块 + 两字；名字为空回退类型首字，单字名字只显示单字。
 * 资产无品牌图标时统一用它（含自定义资产，替代灰色通用图标）；
 * 配色按名字哈希取柔和色组，深浅色随当前主题背景亮度适配。
 */
@Composable
private fun AssetTextIcon(title: String, type: AssetType, size: Int = 48) {
    val trimmed = title.trim()
    val initials = remember(trimmed, type) {
        // 按码点取前两个字母/数字/汉字（跳过符号、空格，兼容代理对）
        val picked = StringBuilder()
        var index = 0
        var count = 0
        while (index < trimmed.length && count < 2) {
            val codePoint = Character.codePointAt(trimmed, index)
            if (Character.isLetterOrDigit(codePoint)) {
                picked.appendCodePoint(codePoint)
                count++
            }
            index += Character.charCount(codePoint)
        }
        if (picked.isEmpty()) type.label.take(1) else picked.toString()
    }
    val palette = remember(trimmed, type) {
        val seed = trimmed.ifBlank { type.label }
        assetIconPalettes[Math.floorMod(seed.hashCode(), assetIconPalettes.size)]
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bg = if (dark) palette.darkBg else palette.lightBg
    val fg = if (dark) palette.darkFg else palette.lightFg
    Box(
        modifier = Modifier.size(size.dp)
            .clip(RoundedCornerShape((size * 0.3f).dp))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.18f), RoundedCornerShape((size * 0.3f).dp)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            initials,
            fontSize = (size * 0.36f).sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun AssetTypeBadge(type: AssetType, size: Int = 48) {
    Box(
        modifier = Modifier.size(size.dp)
            .clip(CircleShape)
            .background(parseColorHex(type.colorHex).copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            assetTypeIcon(type),
            contentDescription = type.label,
            tint = parseColorHex(type.colorHex),
            modifier = Modifier.size((size * 0.5f).dp)
        )
    }
}

@Composable
private fun AssetFilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .assetGlassChip(selected, MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun AssetCard(
    asset: AssetItem,
    todayEpochDay: Long,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    val expiry = remember(asset, todayEpochDay) {
        AssetLogic.expiryInfo(asset, todayEpochDay)
    }
    Box(
        modifier = Modifier.fillMaxWidth()
            .assetGlass()
            .clickable(onClick = onClick)
    ) {
        AssetGlassTopHighlight()
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssetTextIcon(asset.title, asset.type)
            Spacer(Modifier.size(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    asset.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${asset.type.label} · ${AssetLogic.summary(asset)}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (expiry.badgeText != null) {
                    Spacer(Modifier.height(4.dp))
                    AssetExpiryBadge(expiry)
                }
            }
            IconButton(onClick = onToggleFavorite, modifier = Modifier.size(40.dp)) {
                Icon(
                    if (asset.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = if (asset.isFavorite) "取消收藏" else "收藏",
                    tint = if (asset.isFavorite) Color(0xFFFF9500)
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun AssetExpiryBadge(expiry: ExpiryInfo) {
    val badge = expiry.badgeText ?: return
    val expired = expiry.status == ExpiryStatus.EXPIRED
    Text(
        badge,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = if (expired) Color(0xFFD70015) else Color(0xFFB25000),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (expired) Color(0xFFFF3B30).copy(alpha = 0.12f)
                else Color(0xFFFF9500).copy(alpha = 0.15f)
            )
            .border(
                0.75.dp,
                (if (expired) Color(0xFFFF3B30) else Color(0xFFFF9500))
                    .copy(alpha = 0.35f),
                RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

/**
 * 同名堆叠项：错位层影 + 数量角标，只占列表一条；
 * 点击展开该项目全部条目。收藏状态只作指示（任一条收藏即亮星），
 * 具体收藏/详情操作在展开列表的单条上进行。
 */
@Composable
private fun AssetStackCard(
    group: List<AssetItem>,
    todayEpochDay: Long,
    onClick: () -> Unit
) {
    val representative = group.first()
    val title = representative.title.trim()
    val typeLabels = remember(group) {
        group.map { it.type.label }.distinct().joinToString(" / ")
    }
    // 组内最紧迫的到期提醒（已过期优先，其次天数最少）
    val expiry = remember(group, todayEpochDay) {
        group.map { AssetLogic.expiryInfo(it, todayEpochDay) }
            .filter { it.badgeText != null }
            .minWithOrNull(
                compareBy<ExpiryInfo> { if (it.status == ExpiryStatus.EXPIRED) 0 else 1 }
                    .thenBy { it.daysLeft ?: Long.MAX_VALUE }
            )
    }
    val anyFavorite = group.any { it.isFavorite }
    val layerShape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 8.dp)
    ) {
        // 错位层影：两层卡片向右下错开，透出堆叠感
        Box(
            modifier = Modifier.matchParentSize()
                .offset(x = 8.dp, y = 8.dp)
                .assetGlass(layerShape, shadowElevation = 0.dp, alphaScale = 0.7f)
        )
        Box(
            modifier = Modifier.matchParentSize()
                .offset(x = 4.dp, y = 4.dp)
                .assetGlass(layerShape, shadowElevation = 0.dp, alphaScale = 0.85f)
        )
        Box(
            modifier = Modifier.fillMaxWidth()
                .assetGlass(layerShape)
                .clickable(onClick = onClick)
        ) {
            AssetGlassTopHighlight()
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    AssetTextIcon(title, representative.type)
                    // 数量角标
                    Box(
                        modifier = Modifier.align(Alignment.TopEnd)
                            .offset(x = 7.dp, y = (-7).dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .border(
                                1.5.dp,
                                MaterialTheme.colorScheme.surfaceContainerLow,
                                RoundedCornerShape(999.dp)
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (group.size > 99) "99+" else group.size.toString(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.size(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${group.size} 项 · $typeLabels",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (expiry != null) {
                        Spacer(Modifier.height(4.dp))
                        AssetExpiryBadge(expiry)
                    }
                }
                if (anyFavorite) {
                    Icon(
                        Icons.Rounded.Star,
                        contentDescription = "含收藏条目",
                        tint = Color(0xFFFF9500),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.size(4.dp))
                }
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "展开全部条目",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

/** 堆叠展开：该项目全部条目列表，点单条进原有详情（敏感验证不变） */
@Composable
private fun AssetStackSheet(
    title: String,
    members: List<AssetItem>,
    todayEpochDay: Long,
    onDismiss: () -> Unit,
    onOpenMember: (AssetItem) -> Unit,
    onToggleFavorite: (AssetItem) -> Unit
) {
    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssetTextIcon(title, members.first().type, size = 52)
                Spacer(Modifier.size(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        title,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "共 ${members.size} 项 · 点击查看单条详情",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            members.forEach { asset ->
                AssetCard(
                    asset = asset,
                    todayEpochDay = todayEpochDay,
                    onClick = { onOpenMember(asset) },
                    onToggleFavorite = { onToggleFavorite(asset) }
                )
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}


/** 转盘一块：同一模块，或同名自定义资产 */
private data class VaultWheelGroup(
    val key: String,
    val label: String,
    val type: AssetType,
    val members: List<AssetItem>
)

/**
 * 保险库转盘：环形分块（内外两圈，中间留空显示选中块），
 * 每块一个模块/同名自定义资产；点块选中，可拖动旋转转盘。
 * 块上显示名字前两字 + 条数；选中块外扩高亮。
 */
@Composable
private fun VaultWheel(
    groups: List<VaultWheelGroup>,
    selectedKey: String?,
    onSelect: (String) -> Unit
) {
    var rotation by remember { mutableFloatStateOf(0f) }
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDarkTheme.current
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        val wheelSize = minOf(maxWidth, 350.dp)
        val sizePx = with(density) { wheelSize.toPx() }
        val center = sizePx / 2f
        val outerR = sizePx * 0.47f
        val innerR = sizePx * 0.27f
        val ringMidR = (outerR + innerR) / 2f
        val ringWidth = outerR - innerR
        val count = groups.size.coerceAtLeast(1)
        val sweep = 360f / count
        val gap = if (count > 1) minOf(3f, sweep * 0.12f) else 0f

        fun segmentAt(offset: Offset): Int? {
            val dx = offset.x - center
            val dy = offset.y - center
            val dist = hypot(dx, dy)
            if (dist < innerR * 0.92f || dist > outerR * 1.04f) return null
            var angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
            angle = (angle - rotation + 90f) % 360f
            if (angle < 0f) angle += 360f
            return (angle / sweep).toInt().coerceIn(0, count - 1)
        }

        Box(
            modifier = Modifier.size(wheelSize)
                .pointerInput(groups, rotation) {
                    detectTapGestures { offset ->
                        segmentAt(offset)?.let { idx ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSelect(groups[idx].key)
                        }
                    }
                }
                .pointerInput(groups) {
                    var lastAngle = 0f
                    detectDragGestures(
                        onDragStart = { offset ->
                            lastAngle = Math.toDegrees(
                                atan2(
                                    (offset.y - center).toDouble(),
                                    (offset.x - center).toDouble()
                                )
                            ).toFloat()
                        },
                        onDrag = { change, _ ->
                            val angle = Math.toDegrees(
                                atan2(
                                    (change.position.y - center).toDouble(),
                                    (change.position.x - center).toDouble()
                                )
                            ).toFloat()
                            var delta = angle - lastAngle
                            if (delta > 180f) delta -= 360f
                            if (delta < -180f) delta += 360f
                            val oldRotation = rotation
                            rotation = (rotation + delta) % 360f
                            // 转过一块边界时震动一下，并选中转到顶部的块
                            if (count > 1) {
                                fun topIndex(rot: Float): Int {
                                    var a = (-rot) % 360f
                                    if (a < 0f) a += 360f
                                    return (a / sweep).toInt().coerceIn(0, count - 1)
                                }
                                val newTop = topIndex(rotation)
                                if (newTop != topIndex(oldRotation)) {
                                    haptic.performHapticFeedback(
                                        HapticFeedbackType.TextHandleMove
                                    )
                                    onSelect(groups[newTop].key)
                                }
                            }
                            lastAngle = angle
                            change.consume()
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // 底环（玻璃感轨道）
                drawCircle(
                    color = if (isDark) Color.White.copy(alpha = 0.06f)
                    else Color.Black.copy(alpha = 0.05f),
                    radius = ringMidR,
                    center = Offset(center, center),
                    style = Stroke(width = ringWidth)
                )
                groups.forEachIndexed { index, group ->
                    val selected = group.key == selectedKey
                    val palette = assetIconPalettes[
                        Math.floorMod(group.label.hashCode(), assetIconPalettes.size)
                    ]
                    val base = if (isDark) palette.darkFg else palette.lightFg
                    val expand = if (selected) sizePx * 0.018f else 0f
                    drawArc(
                        color = base.copy(alpha = if (selected) 0.95f else 0.55f),
                        startAngle = -90f + rotation + index * sweep + gap / 2f,
                        sweepAngle = sweep - gap,
                        useCenter = false,
                        topLeft = Offset(center - ringMidR - expand, center - ringMidR - expand),
                        size = Size((ringMidR + expand) * 2f, (ringMidR + expand) * 2f),
                        style = Stroke(
                            width = ringWidth + expand * 1.4f,
                            cap = StrokeCap.Butt
                        )
                    )
                }
                // 内外圈描边
                listOf(outerR, innerR).forEach { r ->
                    drawCircle(
                        color = if (isDark) Color.White.copy(alpha = 0.28f)
                        else Color.Black.copy(alpha = 0.16f),
                        radius = r,
                        center = Offset(center, center),
                        style = Stroke(width = 1.5f)
                    )
                }
            }
            // 块标签：名字前两字 + 条数，沿环定位
            groups.forEachIndexed { index, group ->
                val midAngle = Math.toRadians(
                    (-90f + rotation + index * sweep + sweep / 2f).toDouble()
                )
                val lx = center + ringMidR * cos(midAngle).toFloat()
                val ly = center + ringMidR * sin(midAngle).toFloat()
                val selected = group.key == selectedKey
                Column(
                    modifier = Modifier.offset(
                        x = with(density) { (lx - sizePx * 0.11f).toDp() },
                        y = with(density) { (ly - sizePx * 0.075f).toDp() }
                    ).size(
                        width = wheelSize * 0.22f,
                        height = wheelSize * 0.15f
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        group.label.take(2),
                        fontSize = if (selected) 16.sp else 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1
                    )
                    Text(
                        "${group.members.size} 项",
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.9f),
                        maxLines = 1
                    )
                }
            }
            // 中心：选中块名称与条数
            val selectedGroup = groups.firstOrNull { it.key == selectedKey }
            Column(
                modifier = Modifier.align(Alignment.Center)
                    .size(wheelSize * 0.46f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (selectedGroup != null) {
                    AssetTextIcon(selectedGroup.label, selectedGroup.type, size = 44)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        selectedGroup.label,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        "${selectedGroup.members.size} 项 · 点块切换",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * 转盘选中块面板：该块全部条目的账号密码列表。
 * 非敏感字段直接显示；敏感字段默认遮蔽，显示/复制走指纹/锁屏验证。
 * 点条目标题进原有详情（编辑/删除/收藏）。
 */
@Composable
private fun VaultWheelPanel(
    group: VaultWheelGroup,
    todayEpochDay: Long,
    allowCopy: Boolean,
    onOpenMember: (AssetItem) -> Unit,
    onToggleFavorite: (AssetItem) -> Unit,
    onCopyField: (AssetItem, String, String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                group.label,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                "共 ${group.members.size} 项",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(10.dp))
        group.members.forEach { asset ->
            VaultWheelMemberCard(
                asset = asset,
                groupLabel = group.label,
                todayEpochDay = todayEpochDay,
                allowCopy = allowCopy,
                onOpen = { onOpenMember(asset) },
                onToggleFavorite = { onToggleFavorite(asset) },
                onCopyField = { label, value -> onCopyField(asset, label, value) }
            )
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun VaultWheelMemberCard(
    asset: AssetItem,
    groupLabel: String,
    todayEpochDay: Long,
    allowCopy: Boolean,
    onOpen: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCopyField: (String, String) -> Unit
) {
    val sensitiveGate = rememberSensitiveGate()
    var revealedKeys by remember(asset.id) { mutableStateOf<Set<String>>(emptySet()) }
    val expiry = remember(asset, todayEpochDay) {
        AssetLogic.expiryInfo(asset, todayEpochDay)
    }
    val visibleFields = asset.payload.fields.filter { it.value.isNotBlank() }
    Box(
        modifier = Modifier.fillMaxWidth().assetGlass()
    ) {
        AssetGlassTopHighlight()
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssetTextIcon(asset.title, asset.type, size = 40)
                Spacer(Modifier.size(12.dp))
                Column(
                    modifier = Modifier.weight(1f).clickable(onClick = onOpen)
                ) {
                    Text(
                        asset.title.ifBlank { groupLabel },
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${asset.type.label} · ${AssetLogic.summary(asset)}",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(38.dp)) {
                    Icon(
                        if (asset.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (asset.isFavorite) "取消收藏" else "收藏",
                        tint = if (asset.isFavorite) Color(0xFFFF9500)
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "查看详情",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(21.dp).clickable(onClick = onOpen)
                )
            }
            if (expiry.badgeText != null) {
                Spacer(Modifier.height(6.dp))
                AssetExpiryBadge(expiry)
            }
            visibleFields.forEach { field ->
                val revealed = !field.sensitive || field.key in revealedKeys
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        field.label,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.size(width = 76.dp, height = 20.dp)
                    )
                    Text(
                        text = when {
                            revealed -> field.value
                            field.key == "cardNumber" ->
                                AssetLogic.maskCardNumber(field.value)
                            else -> AssetLogic.maskValue(field.value)
                        },
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (field.sensitive) {
                        IconButton(
                            onClick = {
                                if (field.key in revealedKeys) {
                                    revealedKeys = revealedKeys - field.key
                                } else {
                                    sensitiveGate("查看${field.label}") {
                                        revealedKeys = revealedKeys + field.key
                                    }
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                if (revealed) Icons.Rounded.VisibilityOff
                                else Icons.Rounded.Visibility,
                                contentDescription = if (revealed) "隐藏" else "显示",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    if (!field.sensitive || allowCopy) {
                        IconButton(
                            onClick = {
                                if (field.sensitive) {
                                    sensitiveGate("复制${field.label}") {
                                        onCopyField(field.label, field.value)
                                    }
                                } else {
                                    onCopyField(field.label, field.value)
                                }
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = "复制${field.label}",
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssetEmptyState(
    title: String,
    hint: String,
    actionLabel: String?,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier.size(76.dp)
                .assetGlass(CircleShape, shadowElevation = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.Shield,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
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
        if (actionLabel != null) {
            Spacer(Modifier.height(20.dp))
            Button(onClick = onAction, shape = RoundedCornerShape(16.dp)) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun AssetDetailSheet(
    asset: AssetItem,
    todayEpochDay: Long,
    allowCopy: Boolean,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopyField: (String, String) -> Unit
) {
    // 敏感字段显示/复制的二次验证门控（指纹或锁屏密码）
    val sensitiveGate = rememberSensitiveGate()
    var revealedKeys by remember(asset.id) { mutableStateOf<Set<String>>(emptySet()) }
    val expiry = remember(asset, todayEpochDay) {
        AssetLogic.expiryInfo(asset, todayEpochDay)
    }
    val visibleFields = asset.payload.fields.filter { it.value.isNotBlank() }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssetTextIcon(asset.title, asset.type, size = 52)
                Spacer(Modifier.size(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(asset.title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        asset.type.label,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        if (asset.isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (asset.isFavorite) "取消收藏" else "收藏",
                        tint = if (asset.isFavorite) Color(0xFFFF9500)
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            expiry.badgeText?.let { badge ->
                Spacer(Modifier.height(12.dp))
                Text(
                    "⚠ $badge",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (expiry.status == ExpiryStatus.EXPIRED) {
                        Color(0xFFD70015)
                    } else {
                        Color(0xFFB25000)
                    }
                )
            }

            Spacer(Modifier.height(16.dp))
            if (visibleFields.isEmpty()) {
                Text(
                    "暂无字段内容",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (visibleFields.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .assetGlass(shadowElevation = 4.dp)
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    visibleFields.forEachIndexed { index, field ->
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant
                            .copy(alpha = 0.55f)
                    )
                }
                val revealed = !field.sensitive || field.key in revealedKeys
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(
                        field.label,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = when {
                                revealed -> field.value
                                field.key == "cardNumber" ->
                                    AssetLogic.maskCardNumber(field.value)
                                else -> AssetLogic.maskValue(field.value)
                            },
                            fontSize = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (field.sensitive) {
                            IconButton(
                                onClick = {
                                    if (field.key in revealedKeys) {
                                        // 隐藏不需要验证
                                        revealedKeys = revealedKeys - field.key
                                    } else {
                                        sensitiveGate("查看${field.label}") {
                                            revealedKeys = revealedKeys + field.key
                                        }
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    if (revealed) Icons.Rounded.VisibilityOff
                                    else Icons.Rounded.Visibility,
                                    contentDescription = if (revealed) "隐藏" else "显示",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (!field.sensitive || allowCopy) {
                            IconButton(
                                onClick = {
                                    if (field.sensitive) {
                                        sensitiveGate("复制${field.label}") {
                                            onCopyField(field.label, field.value)
                                        }
                                    } else {
                                        onCopyField(field.label, field.value)
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ContentCopy,
                                    contentDescription = "复制${field.label}",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
                    }
                }
            }

            if (asset.tags.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    asset.tags.joinToString("  ") { "#$it" },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                buildString {
                    if (asset.createdAt > 0L) append("创建于 ${formatDate(asset.createdAt)}")
                    asset.updatedAt?.let {
                        if (isNotEmpty()) append(" · ")
                        append("更新于 ${formatDate(it)}")
                    }
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(20.dp))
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

private fun formatDate(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

@Composable
private fun AssetEditorSheet(
    type: AssetType,
    existing: AssetItem?,
    onDismiss: () -> Unit,
    onSave: (PassNoteDto) -> Unit
) {
    val editorKey = existing?.id ?: -type.ordinal.toLong() - 1L
    var title by remember(editorKey) { mutableStateOf(existing?.title ?: "") }
    var fields by remember(editorKey) {
        mutableStateOf(
            when {
                existing != null ->
                    AssetTemplates.mergeWithTemplate(type, existing.payload).fields
                type == AssetType.CUSTOM ->
                    listOf(AssetField("custom_0", "", "", sensitive = false))
                else -> AssetTemplates.emptyPayload(type).fields
            }
        )
    }
    var tagsInput by remember(editorKey) {
        mutableStateOf(existing?.tags?.joinToString("，") ?: "")
    }
    var errorText by remember(editorKey) { mutableStateOf<String?>(null) }
    val sensitiveGate = rememberSensitiveGate()
    var revealedKeys by remember(editorKey) { mutableStateOf<Set<String>>(emptySet()) }
    val templates = remember(type) { AssetTemplates.of(type).associateBy { it.key } }

    fun updateField(index: Int, transform: (AssetField) -> AssetField) {
        fields = fields.mapIndexed { i, f -> if (i == index) transform(f) else f }
    }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 名字可改，文字图标随输入实时预览；为空时回退类型首字
                AssetTextIcon(title, type, size = 44)
                Spacer(Modifier.size(12.dp))
                Text(
                    if (existing == null) "添加${type.label}" else "编辑${type.label}",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.height(18.dp))

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(if (type == AssetType.CUSTOM) "名字 *" else "标题 *") },
                placeholder = { Text("如：${titleHint(type)}") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = assetGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))

            fields.forEachIndexed { index, field ->
                val tpl = templates[field.key]
                if (type == AssetType.CUSTOM) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = field.label,
                            onValueChange = { v -> updateField(index) { it.copy(label = v) } },
                            label = { Text("字段名") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = assetGlassFieldColors(),
                            modifier = Modifier.weight(0.4f)
                        )
                        Spacer(Modifier.size(10.dp))
                        OutlinedTextField(
                            value = field.value,
                            onValueChange = { v -> updateField(index) { it.copy(value = v) } },
                            label = { Text("内容") },
                            singleLine = false,
                            visualTransformation = if (
                                field.sensitive && field.key !in revealedKeys
                            ) {
                                PasswordVisualTransformation()
                            } else {
                                VisualTransformation.None
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = assetGlassFieldColors(),
                            modifier = Modifier.weight(0.6f)
                        )
                        if (field.sensitive) {
                            val customRevealed = field.key in revealedKeys
                            IconButton(
                                onClick = {
                                    if (customRevealed) {
                                        revealedKeys = revealedKeys - field.key
                                    } else {
                                        sensitiveGate("查看${field.label.ifBlank { "敏感字段" }}") {
                                            revealedKeys = revealedKeys + field.key
                                        }
                                    }
                                },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    if (customRevealed) Icons.Rounded.VisibilityOff
                                    else Icons.Rounded.Visibility,
                                    contentDescription = if (customRevealed) "隐藏" else "显示",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = { fields = fields.filterIndexed { i, _ -> i != index } },
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "删除字段",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "敏感字段（默认脱敏）",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = field.sensitive,
                            onCheckedChange = { v ->
                                if (!v && field.value.isNotBlank() &&
                                    field.key !in revealedKeys
                                ) {
                                    // 关闭敏感标记即明文显示，先验证
                                    sensitiveGate("查看${field.label.ifBlank { "敏感字段" }}") {
                                        updateField(index) { it.copy(sensitive = false) }
                                    }
                                } else {
                                    updateField(index) { it.copy(sensitive = v) }
                                }
                            }
                        )
                    }
                } else {
                    val revealed = field.key in revealedKeys
                    OutlinedTextField(
                        value = field.value,
                        onValueChange = { v -> updateField(index) { it.copy(value = v) } },
                        label = {
                            Text(field.label + if (tpl?.required == true) " *" else "")
                        },
                        placeholder = {
                            tpl?.hint?.takeIf { it.isNotEmpty() }?.let { Text(it) }
                        },
                        singleLine = tpl?.multiline != true,
                        minLines = if (tpl?.multiline == true) 4 else 1,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when (field.key) {
                                "cardNumber", "cvv", "pin" -> KeyboardType.Number
                                else -> KeyboardType.Text
                            }
                        ),
                        visualTransformation = if (field.sensitive && !revealed) {
                            PasswordVisualTransformation()
                        } else {
                            VisualTransformation.None
                        },
                        trailingIcon = {
                            if (field.sensitive) {
                                IconButton(
                                    onClick = {
                                        if (revealed) {
                                            revealedKeys = revealedKeys - field.key
                                        } else {
                                            sensitiveGate("查看${field.label}") {
                                                revealedKeys = revealedKeys + field.key
                                            }
                                        }
                                    }
                                ) {
                                    Icon(
                                        if (revealed) Icons.Rounded.VisibilityOff
                                        else Icons.Rounded.Visibility,
                                        contentDescription = if (revealed) "隐藏" else "显示"
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(16.dp),
                        colors = assetGlassFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(14.dp))
            }

            if (type == AssetType.CUSTOM) {
                TextButton(
                    onClick = {
                        fields = fields + AssetField(
                            key = "custom_${System.currentTimeMillis()}",
                            label = "",
                            value = "",
                            sensitive = false
                        )
                    }
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("添加字段")
                }
                Spacer(Modifier.height(6.dp))
            }

            OutlinedTextField(
                value = tagsInput,
                onValueChange = { tagsInput = it },
                label = { Text("标签（逗号分隔，可选）") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = assetGlassFieldColors(),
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
                        val payload = AssetPayload(fields)
                        val errors = AssetLogic.validate(type, title, payload)
                        if (errors.isNotEmpty()) {
                            errorText = errors.joinToString("\n")
                            return@Button
                        }
                        val now = System.currentTimeMillis()
                        val asset = AssetItem(
                            id = existing?.id ?: now,
                            type = type,
                            title = title.trim(),
                            payload = AssetLogic.cleanedPayload(type, payload),
                            isFavorite = existing?.isFavorite ?: false,
                            tags = VaultListLogic.parseTagsInput(tagsInput),
                            createdAt = existing?.createdAt ?: now,
                            updatedAt = now,
                            lastUsedAt = existing?.lastUsedAt ?: 0L,
                            schemaVersion = existing?.schemaVersion ?: 1
                        )
                        onSave(AssetLogic.toDto(asset))
                    },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("确认保存")
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun titleHint(type: AssetType): String = when (type) {
    AssetType.BANK_CARD -> "招商银行储蓄卡"
    AssetType.IDENTITY -> "我的身份证"
    AssetType.SECURE_NOTE -> "重要备忘"
    AssetType.WIFI -> "家里 Wi-Fi"
    AssetType.LICENSE -> "Office 许可证"
    AssetType.CUSTOM -> "我的资产"
}
