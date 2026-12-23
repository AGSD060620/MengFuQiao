package com.ricardo.mengfuqiao.ui.passwords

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.ricardo.mengfuqiao.ui.theme.LocalIsDarkTheme
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.core.crypto.PasswordHistoryDto
import com.ricardo.mengfuqiao.data.vault.CategoryInfo
import com.ricardo.mengfuqiao.data.vault.VaultFilter
import com.ricardo.mengfuqiao.data.vault.VaultListLogic
import com.ricardo.mengfuqiao.data.vault.VaultSortMode
import com.ricardo.mengfuqiao.ui.components.TopSheet
import com.ricardo.mengfuqiao.ui.components.rememberSensitiveGate

/**
 * 密码页（阶段4 完整功能）：搜索 / 收藏 / 最近使用 / 分类 / 标签 / 排序 /
 * 多账号切换 / 详情显示隐藏与复制（60 秒自动清除）/ 编辑删除 / 空状态。
 * 卡片只显示图标 + 标题，不显示账号密码；点击卡片才在详情里显示。
 * 同标题（trim 后相同）的多条在过滤后合并为一张堆叠卡，点开先列账号再进详情。
 * 搜索与筛选均在解锁态内存中对已解密列表运算，明文不落盘。
 */

/**
 * 磨砂玻璃质感（与底部 LiquidGlassTabBar 同一套手法）：
 * 半透明上亮下沉渐变底 + 顶部高光渐变描边 + 柔和投影；
 * 深色 #454545→#262626 半透明、浅色白→#F1F1F1 半透明，文字沿用主题色保证可读。
 * 圆角统一：卡片/面板 20dp、搜索框 24dp、筛选 chips 18dp、输入框 16dp。
 */
private val PwGlassCardShape = RoundedCornerShape(20.dp)
private val PwGlassChipShape = RoundedCornerShape(18.dp)

@Composable
private fun Modifier.pwGlass(
    shape: Shape = PwGlassCardShape,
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
private fun BoxScope.PwGlassTopHighlight() {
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
private fun Modifier.pwGlassChip(selected: Boolean, selectedColor: Color): Modifier {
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
            shape = PwGlassChipShape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f),
            spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f)
        )
        .clip(PwGlassChipShape)
        .background(base)
        .background(
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = if (isDark) 0.12f else 0.28f),
                    Color.Transparent
                )
            )
        )
        .border(1.dp, edge, PwGlassChipShape)
}

/** 搜索框/输入框玻璃配色：半透明容器 + 顶部高光感描边，文字/标签沿用主题色 */
@Composable
private fun pwGlassFieldColors(): TextFieldColors {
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
private fun Modifier.pwGlassFieldShadow(shape: Shape): Modifier {
    val isDark = LocalIsDarkTheme.current
    return this.shadow(
        elevation = 5.dp,
        shape = shape,
        clip = false,
        ambientColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f),
        spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f)
    )
}

private enum class ListSheet { NONE, CATEGORY, TAG, SORT, MANAGE_CATEGORY, BATCH_CATEGORY }

@Composable
fun PasswordListScreen(
    notes: List<PassNoteDto>,
    categories: List<CategoryInfo>,
    visiblePasswordIds: Set<Long>,
    allowPasswordCopy: Boolean,
    sortMode: VaultSortMode,
    onSetPasswordVisible: (Long, Boolean) -> Unit,
    onEditNote: (Long) -> Unit,
    onAddWithBrand: (BrandIcon?) -> Unit,
    onAddWithImportedIcon: (String, String, String?) -> Unit = { _, _, _ -> },
    onCopyAccount: (PassNoteDto) -> Unit,
    onCopyPassword: (PassNoteDto) -> Unit,
    onToggleFavorite: (PassNoteDto) -> Unit,
    onDeleteNote: (Long) -> Unit,
    onSortModeChange: (VaultSortMode) -> Unit,
    onCreateCategory: (String) -> Unit,
    onRenameCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    onBatchChangeCategory: (Set<Long>, String) -> Unit = { _, _ -> },
    // 阶段6 密码历史
    onRestoreHistory: (PassNoteDto, PasswordHistoryDto) -> Unit = { _, _ -> },
    onDeleteHistory: (PassNoteDto, PasswordHistoryDto) -> Unit = { _, _ -> },
    onClearHistory: (PassNoteDto) -> Unit = {},
    onCopyHistory: (PassNoteDto, PasswordHistoryDto) -> Unit = { _, _ -> }
) {
    // 查看/复制明文密码的二次验证门控（指纹或锁屏密码）
    val sensitiveGate = rememberSensitiveGate()
    var detailNoteId by remember { mutableStateOf<Long?>(null) }
    // 当前展开的堆叠卡分组键（同标题合并）；null 表示未展开
    var stackKey by remember { mutableStateOf<String?>(null) }
    var showBrandPicker by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<VaultFilter>(VaultFilter.All) }
    var sheet by remember { mutableStateOf(ListSheet.NONE) }
    // 批量改分类多选：长按卡片或点「批量改分类」进入；堆叠卡点开逐条选
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    fun toggleSelected(id: Long) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }
    fun exitSelectionMode() {
        selectionMode = false
        selectedIds = emptySet()
    }

    val visibleNotes = remember(notes, query, filter, sortMode) {
        VaultListLogic.visibleNotes(notes, query, filter, sortMode)
    }
    // 分组在搜索/筛选/排序之后进行：堆叠成员即当前可见的同名条目，
    // 堆叠在网格中的位置由其首个成员在排序结果中的位置决定。
    val stacks = remember(visibleNotes) { groupNoteStacks(visibleNotes) }
    val openStack = stackKey?.let { key -> stacks.firstOrNull { it.key == key } }
    // 展开期间成员全部离开当前筛选（如收藏页取消收藏）时自动收起，避免残留状态
    LaunchedEffect(stackKey, openStack) {
        if (stackKey != null && openStack == null) stackKey = null
    }
    val allTags = remember(notes) { VaultListLogic.allTags(notes) }
    val categoryNames = remember(notes, categories) {
        (categories.map { it.name } + notes.map { it.category }).distinct()
    }
    val detailNote = detailNoteId?.let { id -> notes.find { it.id == id } }
    // 条目被删/导入替换后清理失效选择，避免批量操作带上不存在的 id
    LaunchedEffect(notes) {
        val aliveIds = notes.mapTo(HashSet()) { it.id }
        if (selectedIds.any { it !in aliveIds }) {
            selectedIds = selectedIds.intersect(aliveIds)
        }
        if (notes.isEmpty() && selectionMode) exitSelectionMode()
    }

    // 阶段10：ChatGPT 风格纯色底（深色深灰/浅色白），跟随主题，不再硬编码浅色渐变
    Box(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // ---- 顶部导航标题 ----
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Text(
                    "浮生",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    when {
                        selectionMode -> "已选 ${selectedIds.size} 条 · 点卡片选择，堆叠卡点开逐条选"
                        notes.isEmpty() -> "本地加密保存，纯离线"
                        else -> "共 ${notes.size} 条 · 本地加密保存"
                    },
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            // ---- 搜索框（标题/账号/分类/标签模糊搜索，内存过滤）----
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索标题、账号、分类或标签") },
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
                colors = pwGlassFieldColors(),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    .pwGlassFieldShadow(RoundedCornerShape(24.dp))
            )

            // ---- 筛选 / 排序入口 ----
            Row(
                modifier = Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    label = "全部",
                    selected = filter == VaultFilter.All,
                    onClick = { filter = VaultFilter.All }
                )
                FilterChip(
                    label = "★ 收藏",
                    selected = filter == VaultFilter.Favorites,
                    onClick = { filter = VaultFilter.Favorites }
                )
                FilterChip(
                    label = "最近使用",
                    selected = filter == VaultFilter.Recent,
                    onClick = {
                        filter = VaultFilter.Recent
                        // 最近筛选默认按最近使用排序（排序芯片会同步显示）
                        onSortModeChange(VaultSortMode.RECENT)
                    }
                )
                FilterChip(
                    label = (filter as? VaultFilter.Category)?.let { "分类：${it.name}" }
                        ?: "分类 ▾",
                    selected = filter is VaultFilter.Category,
                    onClick = { sheet = ListSheet.CATEGORY }
                )
                FilterChip(
                    label = (filter as? VaultFilter.Tag)?.let { "标签：${it.name}" }
                        ?: "标签 ▾",
                    selected = filter is VaultFilter.Tag,
                    onClick = { sheet = ListSheet.TAG }
                )
                FilterChip(
                    label = "排序：${sortMode.label} ▾",
                    selected = false,
                    onClick = { sheet = ListSheet.SORT }
                )
                FilterChip(
                    label = "分类管理",
                    selected = false,
                    onClick = { sheet = ListSheet.MANAGE_CATEGORY }
                )
                if (notes.isNotEmpty()) {
                    FilterChip(
                        label = if (selectionMode) "退出多选" else "批量改分类",
                        selected = selectionMode,
                        onClick = {
                            if (selectionMode) exitSelectionMode()
                            else selectionMode = true
                        }
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            if (selectionMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .pwGlass(shadowElevation = 4.dp)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        "已选 ${selectedIds.size} 条",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            selectedIds = selectedIds +
                                visibleNotes.map { it.id }.toSet()
                        },
                        enabled = visibleNotes.isNotEmpty()
                    ) { Text("全选当前") }
                    TextButton(
                        onClick = { selectedIds = emptySet() },
                        enabled = selectedIds.isNotEmpty()
                    ) { Text("清空") }
                    Button(
                        onClick = { sheet = ListSheet.BATCH_CATEGORY },
                        enabled = selectedIds.isNotEmpty()
                    ) { Text("改分类") }
                }
                Spacer(Modifier.height(10.dp))
            }

            when {
                notes.isEmpty() -> EmptyState(
                    title = "还没有保存的密码",
                    hint = "点右下角 + 选择应用图标添加第一条账号",
                    actionLabel = null,
                    onAction = {}
                )
                visibleNotes.isEmpty() && query.isNotBlank() -> EmptyState(
                    title = "没有找到「${query.trim()}」",
                    hint = "换个关键词试试，或清空搜索查看全部",
                    actionLabel = "清空搜索",
                    onAction = { query = "" }
                )
                visibleNotes.isEmpty() -> EmptyState(
                    title = when (filter) {
                        VaultFilter.Favorites -> "还没有收藏的账号"
                        VaultFilter.Recent -> "还没有最近使用的账号"
                        is VaultFilter.Category -> "「${(filter as VaultFilter.Category).name}」分类下暂无账号"
                        is VaultFilter.Tag -> "标签「${(filter as VaultFilter.Tag).name}」下暂无账号"
                        VaultFilter.All -> "暂无账号"
                    },
                    hint = when (filter) {
                        VaultFilter.Favorites -> "在卡片或详情里点星标即可收藏常用账号"
                        VaultFilter.Recent -> "复制或查看过密码的账号会出现在这里"
                        else -> "可以切换筛选，或点右下角 + 添加账号"
                    },
                    actionLabel = "查看全部",
                    onAction = { filter = VaultFilter.All }
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(stacks, key = { it.key }) { stack ->
                        NoteStackCard(
                            stack = stack,
                            selectionMode = selectionMode,
                            selectedCount = stack.members.count {
                                it.id in selectedIds
                            },
                            onClick = {
                                when {
                                    selectionMode && stack.members.size > 1 ->
                                        stackKey = stack.key
                                    selectionMode ->
                                        toggleSelected(stack.representative.id)
                                    stack.members.size > 1 ->
                                        stackKey = stack.key
                                    else ->
                                        detailNoteId = stack.representative.id
                                }
                            },
                            onLongClick = {
                                if (!selectionMode) {
                                    selectionMode = true
                                    if (stack.members.size > 1) {
                                        stackKey = stack.key
                                    } else {
                                        selectedIds =
                                            selectedIds + stack.representative.id
                                    }
                                } else if (stack.members.size > 1) {
                                    // 多选时长按堆叠卡：整组全选/取消
                                    val memberIds =
                                        stack.members.map { it.id }.toSet()
                                    selectedIds =
                                        if (memberIds.all { it in selectedIds }) {
                                            selectedIds - memberIds
                                        } else {
                                            selectedIds + memberIds
                                        }
                                } else {
                                    toggleSelected(stack.representative.id)
                                }
                            },
                            onStarClick = {
                                if (stack.members.size > 1) {
                                    // 堆叠星标代表整组：任一已收藏则点击取消全部，
                                    // 全部未收藏则点击收藏全部（只动状态不一致的成员）
                                    val target = !stack.members.any { it.isFavorite }
                                    stack.members
                                        .filter { it.isFavorite != target }
                                        .forEach(onToggleFavorite)
                                } else {
                                    onToggleFavorite(stack.representative)
                                }
                            }
                        )
                    }
                }
            }
        }

        if (!selectionMode) {
            FloatingActionButton(
                onClick = { showBrandPicker = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "添加密码")
            }
        }
    }

    // ---- 堆叠展开：该项目下全部（当前筛选内）账号，点选进原有详情 ----
    openStack?.let { stack ->
        AccountStackSheet(
            stack = stack,
            selectionMode = selectionMode,
            selectedIds = selectedIds,
            onDismiss = { stackKey = null },
            onSelect = { member ->
                stackKey = null
                detailNoteId = member.id
            },
            onToggleFavorite = onToggleFavorite,
            onToggleSelected = { member -> toggleSelected(member.id) },
            onToggleSelectAll = {
                val memberIds = stack.members.map { it.id }.toSet()
                selectedIds = if (memberIds.all { it in selectedIds }) {
                    selectedIds - memberIds
                } else {
                    selectedIds + memberIds
                }
            }
        )
    }

    // ---- 详情（多账号切换 / 收藏 / 标签 / 显示隐藏 / 复制 / 编辑 / 删除）----
    detailNote?.let { note ->
        val passwordVisible = note.id in visiblePasswordIds
        val siblings = VaultListLogic.siblings(notes, note)
        TopSheet(onDismissRequest = { detailNoteId = null }) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandIconView(
                        title = note.title,
                        fallbackColorHex = note.color,
                        size = 44.dp,
                        iconBase64 = note.iconBase64,
                        iconId = note.iconId
                    )
                    Spacer(Modifier.size(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(note.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            note.category,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onToggleFavorite(note) }) {
                        Icon(
                            if (note.isFavorite) Icons.Rounded.Star
                            else Icons.Rounded.StarBorder,
                            contentDescription = if (note.isFavorite) "取消收藏" else "收藏",
                            tint = if (note.isFavorite) Color(0xFFFF9500)
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { detailNoteId = null; onEditNote(note.id) }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "编辑")
                    }
                }

                if (siblings.size > 1) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        "该应用有 ${siblings.size} 个账号",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        siblings.forEach { sibling ->
                            FilterChip(
                                label = sibling.account.ifBlank { "账号 ${sibling.id}" },
                                selected = sibling.id == note.id,
                                onClick = { detailNoteId = sibling.id }
                            )
                        }
                    }
                }

                if (note.tags.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        note.tags.forEach { tag ->
                            FilterChip(
                                label = "#$tag",
                                selected = false,
                                onClick = {
                                    filter = VaultFilter.Tag(tag)
                                    detailNoteId = null
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pwGlass(shadowElevation = 4.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text("账号", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            note.account.ifBlank { "（未填写）" },
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        if (note.account.isNotBlank()) {
                            IconButton(onClick = { onCopyAccount(note) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "复制账号", modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                    Text("密码", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                note.password.isNullOrBlank() -> "（未填写）"
                                passwordVisible -> note.password
                                else -> "••••••••••••"
                            },
                            fontSize = 15.5.sp,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = if (passwordVisible) 0.8.sp else 1.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        if (!note.password.isNullOrBlank()) {
                            IconButton(
                                onClick = {
                                    if (passwordVisible) {
                                        // 隐藏不需要验证
                                        onSetPasswordVisible(note.id, false)
                                    } else {
                                        sensitiveGate("查看密码") {
                                            onSetPasswordVisible(note.id, true)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    if (passwordVisible) Icons.Rounded.VisibilityOff
                                    else Icons.Rounded.Visibility,
                                    contentDescription =
                                        if (passwordVisible) "隐藏密码" else "显示密码",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            if (allowPasswordCopy) {
                                IconButton(
                                    onClick = {
                                        sensitiveGate("复制密码") { onCopyPassword(note) }
                                    }
                                ) {
                                    Icon(
                                        Icons.Rounded.ContentCopy,
                                        contentDescription = "复制密码",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (!note.extra.isNullOrBlank()) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                        Text(
                            "附加信息",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(note.extra, fontSize = 14.5.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 4.dp)
                ) {
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        "复制的内容将在 60 秒后自动从剪贴板清除",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // 阶段6：密码历史（加密留存，恢复时当前密码自动留存）
                PasswordHistorySection(
                    note = note,
                    allowCopy = allowPasswordCopy,
                    onRestore = { entry -> onRestoreHistory(note, entry) },
                    onDelete = { entry -> onDeleteHistory(note, entry) },
                    onClear = { onClearHistory(note) },
                    onCopy = { entry -> onCopyHistory(note, entry) }
                )

                Spacer(Modifier.height(20.dp))
                TextButton(
                    onClick = {
                        detailNoteId = null
                        onDeleteNote(note.id)
                    }
                ) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text("删除此账号", color = MaterialTheme.colorScheme.error)
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }

    // ---- 分类 / 标签 / 排序选择 ----
    when (sheet) {
        ListSheet.CATEGORY -> TopSheet(onDismissRequest = { sheet = ListSheet.NONE }) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("按分类筛选", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                if (categoryNames.isEmpty()) {
                    Text(
                        "暂无分类，可在「分类管理」中新建",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (categoryNames.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .pwGlass(shadowElevation = 4.dp)
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        categoryNames.forEachIndexed { index, name ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant
                                        .copy(alpha = 0.55f)
                                )
                            }
                            val count = notes.count { it.category == name }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        filter = VaultFilter.Category(name)
                                        sheet = ListSheet.NONE
                                    }
                                    .padding(vertical = 12.dp)
                            ) {
                                Text(name, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                Text(
                                    "$count 条",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        ListSheet.TAG -> TopSheet(onDismissRequest = { sheet = ListSheet.NONE }) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("按标签筛选", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                if (allTags.isEmpty()) {
                    Text(
                        "暂无标签，在编辑账号时填写标签后会出现在这里",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (allTags.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .pwGlass(shadowElevation = 4.dp)
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        allTags.forEachIndexed { index, tag ->
                            if (index > 0) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant
                                        .copy(alpha = 0.55f)
                                )
                            }
                            val count = notes.count { n ->
                                n.tags.any { it.equals(tag, ignoreCase = true) }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        filter = VaultFilter.Tag(tag)
                                        sheet = ListSheet.NONE
                                    }
                                    .padding(vertical = 12.dp)
                            ) {
                                Text("#$tag", fontSize = 16.sp, modifier = Modifier.weight(1f))
                                Text(
                                    "$count 条",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        ListSheet.SORT -> TopSheet(onDismissRequest = { sheet = ListSheet.NONE }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("排序方式", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .pwGlass(shadowElevation = 4.dp)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    VaultSortMode.entries.forEachIndexed { index, mode ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant
                                    .copy(alpha = 0.55f)
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    onSortModeChange(mode)
                                    sheet = ListSheet.NONE
                                }
                                .padding(vertical = 12.dp)
                        ) {
                            Text(mode.label, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            if (mode == sortMode) Text("✓", fontSize = 16.sp)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        ListSheet.MANAGE_CATEGORY -> CategoryManagerSheet(
            categoryNames = categoryNames,
            notes = notes,
            onDismiss = { sheet = ListSheet.NONE },
            onCreateCategory = onCreateCategory,
            onRenameCategory = { old, new ->
                onRenameCategory(old, new)
                if ((filter as? VaultFilter.Category)?.name == old) {
                    filter = VaultFilter.Category(new.trim())
                }
            },
            onDeleteCategory = { name ->
                onDeleteCategory(name)
                if ((filter as? VaultFilter.Category)?.name == name) {
                    filter = VaultFilter.All
                }
            }
        )
        ListSheet.BATCH_CATEGORY -> BatchCategorySheet(
            categoryNames = (categoryNames + "未分类").distinct(),
            notes = notes,
            selectedCount = selectedIds.size,
            onDismiss = { sheet = ListSheet.NONE },
            onConfirm = { targetCategory ->
                onBatchChangeCategory(selectedIds, targetCategory)
                sheet = ListSheet.NONE
                exitSelectionMode()
            }
        )
        ListSheet.NONE -> Unit
    }

    if (showBrandPicker) {
        var brandQuery by remember { mutableStateOf("") }
        val brandPickerContext = androidx.compose.ui.platform.LocalContext.current
        val filteredBrands = remember(brandQuery) {
            val q = brandQuery.trim().lowercase()
            if (q.isEmpty()) BrandIcons.ALL else BrandIcons.ALL.filter { brand ->
                brand.name.lowercase().contains(q) ||
                    brand.id.toString() == q ||
                    brand.aliases.any { it.lowercase().contains(q) }
            }
        }
        val filteredImported = remember(brandQuery) {
            val q = brandQuery.trim().lowercase()
            com.ricardo.mengfuqiao.data.icons.IconPackStore.list(brandPickerContext)
                .filter { icon ->
                    q.isEmpty() || icon.name.lowercase().contains(q) ||
                        icon.aliases.any { it.lowercase().contains(q) }
                }
        }
        TopSheet(onDismissRequest = { showBrandPicker = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text("选择应用或公司", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = brandQuery,
                    onValueChange = { brandQuery = it },
                    placeholder = { Text("搜索品牌或编号，如 微信 / 1004") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = pwGlassFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.height(420.dp)
                ) {
                    items(filteredImported) { icon ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .pwGlass(RoundedCornerShape(16.dp), shadowElevation = 3.dp)
                                .clickable {
                                    showBrandPicker = false
                                    onAddWithImportedIcon(
                                        icon.name, icon.category,
                                        com.ricardo.mengfuqiao.data.icons.IconPackStore
                                            .base64Of(brandPickerContext, icon)
                                    )
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            BrandIconView(
                                title = icon.name, fallbackColorHex = null, size = 46.dp,
                                iconBase64 = remember(icon.relativePath) {
                                    com.ricardo.mengfuqiao.data.icons.IconPackStore
                                        .base64Of(brandPickerContext, icon)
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
                    items(filteredBrands) { brand ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .pwGlass(RoundedCornerShape(16.dp), shadowElevation = 3.dp)
                                .clickable {
                                    showBrandPicker = false
                                    onAddWithBrand(brand)
                                }
                                .padding(horizontal = 4.dp, vertical = 10.dp)
                        ) {
                            BrandIconView(title = brand.name, fallbackColorHex = null, size = 46.dp, iconId = brand.id)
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
                    TextButton(onClick = { showBrandPicker = false }) { Text("取消") }
                    TextButton(onClick = {
                        showBrandPicker = false
                        onAddWithBrand(null)
                    }) { Text("自定义添加") }
                }
            }
        }
    }
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(durationMillis = 180),
        label = "pw_chip_bg"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(durationMillis = 180),
        label = "pw_chip_text"
    )
    Box(
        modifier = Modifier
            .pwGlassChip(selected, bgColor)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun EmptyState(
    title: String,
    hint: String,
    actionLabel: String?,
    onAction: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .pwGlass(CircleShape, shadowElevation = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (title.startsWith("没有找到")) Icons.Rounded.SearchOff else Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            hint,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null) {
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/** 分类管理：新建 / 重命名 / 删除（删除后条目归入未分类） */
@Composable
private fun CategoryManagerSheet(
    categoryNames: List<String>,
    notes: List<PassNoteDto>,
    onDismiss: () -> Unit,
    onCreateCategory: (String) -> Unit,
    onRenameCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }
    var confirmingDelete by remember { mutableStateOf<String?>(null) }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text("分类管理", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    placeholder = { Text("新分类名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = pwGlassFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.size(10.dp))
                Button(
                    onClick = {
                        if (newName.isNotBlank()) {
                            onCreateCategory(newName.trim())
                            newName = ""
                        }
                    }
                ) { Text("新建") }
            }
            Spacer(Modifier.height(10.dp))
            if (categoryNames.isEmpty()) {
                Text(
                    "暂无分类",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
            categoryNames.forEach { name ->
                val count = notes.count { it.category == name }
                when {
                    renaming == name -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    ) {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = pwGlassFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { renaming = null }) { Text("取消") }
                        TextButton(onClick = {
                            if (renameText.isNotBlank()) {
                                onRenameCategory(name, renameText.trim())
                            }
                            renaming = null
                        }) { Text("保存") }
                    }
                    confirmingDelete == name -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                    ) {
                        Text(
                            "删除「$name」？其中 $count 条将归入未分类",
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { confirmingDelete = null }) { Text("取消") }
                        TextButton(onClick = {
                            onDeleteCategory(name)
                            confirmingDelete = null
                        }) {
                            Text("删除", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    else -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            .pwGlass(shadowElevation = 3.dp)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(name, fontSize = 16.sp)
                            Text(
                                "$count 条",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = {
                            renaming = name
                            renameText = name
                            confirmingDelete = null
                        }) { Text("重命名") }
                        if (name != "未分类") {
                            TextButton(onClick = {
                                confirmingDelete = name
                                renaming = null
                            }) {
                                Text("删除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

/**
 * 阶段6 密码历史区：默认折叠、条目默认遮蔽；显示/复制/恢复/删除/清空。
 * 恢复与清空为两步确认（恢复本身可逆：当前密码会先留存进历史）。
 */
@Composable
private fun PasswordHistorySection(
    note: PassNoteDto,
    allowCopy: Boolean,
    onRestore: (PasswordHistoryDto) -> Unit,
    onDelete: (PasswordHistoryDto) -> Unit,
    onClear: () -> Unit,
    onCopy: (PasswordHistoryDto) -> Unit
) {
    val sensitiveGate = rememberSensitiveGate()
    var expanded by remember(note.id) { mutableStateOf(false) }
    var revealedIds by remember(note.id) { mutableStateOf<Set<Long>>(emptySet()) }
    var confirmRestoreId by remember(note.id) { mutableStateOf<Long?>(null) }
    var confirmClear by remember(note.id) { mutableStateOf(false) }
    val history = note.passwordHistory

    Spacer(Modifier.height(18.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(vertical = 4.dp)
    ) {
        Text(
            "密码历史（${history.size}）",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Text(
            if (expanded) "收起" else "查看",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.primary
        )
    }
    if (!expanded) return
    if (history.isEmpty()) {
        Text(
            "暂无历史密码。修改密码后，旧密码会自动加密留存到这里。",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    history.forEach { entry ->
        val revealed = entry.id in revealedIds
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .pwGlass(shadowElevation = 3.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                    .format(java.util.Date(entry.changedAt)) + " 替换",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (revealed) entry.password else "••••••••",
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        if (revealed) {
                            // 隐藏不需要验证
                            revealedIds = revealedIds - entry.id
                        } else {
                            sensitiveGate("查看历史密码") {
                                revealedIds = revealedIds + entry.id
                            }
                        }
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        if (revealed) Icons.Rounded.VisibilityOff
                        else Icons.Rounded.Visibility,
                        contentDescription = if (revealed) "隐藏历史密码" else "显示历史密码",
                        modifier = Modifier.size(19.dp)
                    )
                }
                if (allowCopy) {
                    IconButton(
                        onClick = {
                            sensitiveGate("复制历史密码") { onCopy(entry) }
                        },
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "复制历史密码",
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
                TextButton(
                    onClick = {
                        if (confirmRestoreId == entry.id) {
                            confirmRestoreId = null
                            onRestore(entry)
                        } else {
                            confirmRestoreId = entry.id
                        }
                    }
                ) {
                    Text(if (confirmRestoreId == entry.id) "确认恢复？" else "恢复")
                }
                IconButton(
                    onClick = { onDelete(entry) },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = "删除这条历史",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
    TextButton(
        onClick = {
            if (confirmClear) {
                confirmClear = false
                onClear()
            } else {
                confirmClear = true
            }
        }
    ) {
        Text(
            if (confirmClear) "确认清空全部历史？" else "清空密码历史",
            color = MaterialTheme.colorScheme.error,
            fontSize = 13.sp
        )
    }
}

/**
 * 同名堆叠分组：标题 trim 后相同的条目视为同一项目的多账号。
 * 空标题不合并（各成一组），避免无名条目被误堆到一起。
 */
private data class NoteStack(
    val key: String,
    val members: List<PassNoteDto>
) {
    /** 代表条目：排序后首个成员，决定堆叠卡的图标与位置 */
    val representative: PassNoteDto get() = members.first()
    val isStacked: Boolean get() = members.size > 1
}

private fun stackKeyOf(note: PassNoteDto): String {
    val title = note.title.trim()
    return if (title.isEmpty()) "u:${note.id}" else "t:$title"
}

/**
 * 在已过滤、已排序的可见列表上分组：groupBy 保留首现顺序，
 * 故堆叠位置跟随排序结果，成员顺序即排序后的顺序。
 */
private fun groupNoteStacks(visibleNotes: List<PassNoteDto>): List<NoteStack> =
    visibleNotes.groupBy { stackKeyOf(it) }
        .map { (key, members) -> NoteStack(key, members) }

/** 堆叠卡后方露出的一层错位边框（仅顶部露出，左右内缩保持与单卡居中对齐） */
@Composable
private fun StackLayer(modifier: Modifier, containerAlpha: Float) {
    Box(
        modifier = modifier.pwGlass(
            shadowElevation = 0.dp,
            alphaScale = 0.45f + 0.55f * containerAlpha
        )
    )
}

/**
 * 网格卡片：单条与原样式一致；多条同名时主卡上方错位露出
 * 1 层（2 个账号）或 2 层（3 个及以上）边框形成堆叠感，
 * 标题下「N 个账号」改为 primaryContainer 胶囊角标强化提示。
 * 主卡下移的 10dp 由内容顶部内边距等量回收，堆叠卡与单卡等高、图标同高。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteStackCard(
    stack: NoteStack,
    onClick: () -> Unit,
    onStarClick: () -> Unit,
    selectionMode: Boolean = false,
    selectedCount: Int = 0,
    onLongClick: () -> Unit = {}
) {
    val note = stack.representative
    val stacked = stack.isStacked
    // 堆叠星标：组内任一已收藏即点亮（点击统一切换整组，见调用处）
    val anyFavorite = stack.members.any { it.isFavorite }
    val displayTitle = if (stacked) note.title.trim() else note.title
    Box(modifier = Modifier.fillMaxWidth()) {
        if (stacked) {
            if (stack.members.size > 2) {
                StackLayer(
                    modifier = Modifier.matchParentSize()
                        .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
                    containerAlpha = 0.45f
                )
            }
            StackLayer(
                modifier = Modifier.matchParentSize()
                    .padding(start = 7.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
                containerAlpha = 0.7f
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (stacked) 10.dp else 0.dp)
                .pwGlass()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick
                )
        ) {
            PwGlassTopHighlight()
            Box(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(
                            top = if (stacked) 8.dp else 18.dp,
                            bottom = 14.dp, start = 8.dp, end = 8.dp
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    BrandIconView(
                        title = displayTitle,
                        fallbackColorHex = note.color,
                        iconBase64 = note.iconBase64,
                        iconId = note.iconId
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = displayTitle,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(2.dp))
                    // 固定副标题区高度，胶囊角标与普通副标题的卡片等高
                    Box(
                        modifier = Modifier.height(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (stacked) {
                            Box(
                                modifier = Modifier
                                    .pwGlass(RoundedCornerShape(10.dp), shadowElevation = 2.dp)
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${stack.members.size} 个账号",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1
                                )
                            }
                        } else {
                            Text(
                                text = when {
                                    selectionMode && stacked ->
                                        "已选 $selectedCount/${stack.members.size} · 点开逐条选"
                                    selectionMode ->
                                        if (selectedCount > 0) "已选择" else note.category
                                    note.tags.isNotEmpty() ->
                                        note.tags.joinToString(" · ") { "#$it" }
                                    else -> note.category
                                },
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (selectionMode) {
                    val fullySelected = selectedCount == stack.members.size &&
                        selectedCount > 0
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(
                                if (fullySelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainer
                                        .copy(alpha = 0.85f)
                                }
                            )
                            .border(
                                1.dp,
                                if (selectedCount > 0) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            fullySelected -> Icon(
                                Icons.Rounded.Check,
                                contentDescription = "已全选",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            selectedCount > 0 -> Text(
                                "$selectedCount",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                if (!selectionMode) Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .clickable { onStarClick() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (anyFavorite) Icons.Rounded.Star
                        else Icons.Rounded.StarBorder,
                        contentDescription = when {
                            stacked && anyFavorite -> "取消收藏全部账号"
                            stacked -> "收藏全部账号"
                            anyFavorite -> "取消收藏"
                            else -> "收藏"
                        },
                        tint = if (anyFavorite) Color(0xFFFF9500)
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * 堆叠展开列表：列出该项目在当前搜索/筛选下的全部账号（仅账号名，
 * 不显示密码），点选进入原有详情（查看/复制/编辑与敏感验证不变）；
 * 每行星标单独切换该账号收藏。
 */
@Composable
private fun AccountStackSheet(
    stack: NoteStack,
    onDismiss: () -> Unit,
    onSelect: (PassNoteDto) -> Unit,
    onToggleFavorite: (PassNoteDto) -> Unit,
    selectionMode: Boolean = false,
    selectedIds: Set<Long> = emptySet(),
    onToggleSelected: (PassNoteDto) -> Unit = {},
    onToggleSelectAll: () -> Unit = {}
) {
    val representative = stack.representative
    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandIconView(
                    title = representative.title.trim(),
                    fallbackColorHex = representative.color,
                    size = 44.dp,
                    iconBase64 = representative.iconBase64,
                    iconId = representative.iconId
                )
                Spacer(Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        representative.title.trim(),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (selectionMode) {
                            "已选 ${stack.members.count { it.id in selectedIds }}" +
                                "/${stack.members.size} 个账号 · 点选逐条选择"
                        } else {
                            "${stack.members.size} 个账号 · 点选账号查看详情"
                        },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onToggleSelectAll) {
                        Text(
                            if (stack.members.all { it.id in selectedIds }) {
                                "取消全选本组"
                            } else {
                                "全选本组"
                            }
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(14.dp))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
                    .pwGlass(shadowElevation = 4.dp)
            ) {
                stack.members.forEachIndexed { index, member ->
                    if (index > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant
                                .copy(alpha = 0.55f),
                            modifier = Modifier.padding(start = 64.dp)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                if (selectionMode) onToggleSelected(member)
                                else onSelect(member)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        BrandIconView(
                            title = member.title.trim(),
                            fallbackColorHex = member.color,
                            size = 38.dp,
                            iconBase64 = member.iconBase64,
                            iconId = member.iconId
                        )
                        Spacer(Modifier.size(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                member.account.ifBlank { "账号 ${member.id}" },
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                (listOf(member.category) +
                                    member.tags.map { "#$it" })
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (selectionMode) {
                            val checked = member.id in selectedIds
                            Box(
                                modifier = Modifier.size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (checked) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme
                                                .surfaceContainer
                                                .copy(alpha = 0.85f)
                                        }
                                    )
                                    .border(
                                        1.dp,
                                        if (checked) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme
                                                .outlineVariant
                                        },
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (checked) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = "已选择",
                                        tint = MaterialTheme.colorScheme
                                            .onPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        } else {
                            IconButton(
                                onClick = { onToggleFavorite(member) },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    if (member.isFavorite) Icons.Rounded.Star
                                    else Icons.Rounded.StarBorder,
                                    contentDescription =
                                        if (member.isFavorite) "取消收藏" else "收藏",
                                    tint = if (member.isFavorite) Color(0xFFFF9500)
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                        .copy(alpha = 0.55f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Icon(
                                Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    if (selectionMode) {
                        "选好后点「改分类」，可一次改这一部分账号"
                    } else {
                        "查看或复制密码仍需指纹或锁屏验证"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * 批量改分类：从已有分类中选择，或输入新分类名后一次应用到全部已选条目。
 * 「保险库」是资产/动态密钥的系统分类名，不允许用作浮生分类，避免条目被隐藏。
 */
@Composable
private fun BatchCategorySheet(
    categoryNames: List<String>,
    notes: List<PassNoteDto>,
    selectedCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var pickedCategory by remember { mutableStateOf<String?>(null) }
    var newCategoryName by remember { mutableStateOf("") }
    val targetCategory = newCategoryName.trim().ifBlank { pickedCategory.orEmpty() }
    val reservedName = targetCategory == "保险库"

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text("批量改分类", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                "将已选 $selectedCount 条改为所选分类；也可以在下面新建分类。",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            if (categoryNames.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .pwGlass(shadowElevation = 4.dp)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    categoryNames.forEachIndexed { index, name ->
                        if (index > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant
                                    .copy(alpha = 0.55f)
                            )
                        }
                        val count = notes.count { it.category == name }
                        val picked = newCategoryName.isBlank() &&
                            pickedCategory == name
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    pickedCategory = name
                                    newCategoryName = ""
                                }
                                .padding(vertical = 12.dp)
                        ) {
                            Text(
                                name,
                                fontSize = 16.sp,
                                fontWeight = if (picked) {
                                    FontWeight.SemiBold
                                } else {
                                    FontWeight.Normal
                                },
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "$count 条",
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant
                            )
                            if (picked) {
                                Spacer(Modifier.size(8.dp))
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "已选择",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            OutlinedTextField(
                value = newCategoryName,
                onValueChange = { newCategoryName = it },
                placeholder = { Text("或输入新分类名称") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = pwGlassFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            if (reservedName) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "「保险库」是系统保留名称，请换一个分类名",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { onConfirm(targetCategory) },
                enabled = targetCategory.isNotBlank() && !reservedName &&
                    selectedCount > 0,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (targetCategory.isBlank()) {
                        "请选择分类"
                    } else {
                        "将 $selectedCount 条改为「$targetCategory」"
                    }
                )
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}
