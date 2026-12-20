package com.ricardo.mengfuqiao.ui.passwords

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * 搜索与筛选均在解锁态内存中对已解密列表运算，明文不落盘。
 */
private enum class ListSheet { NONE, CATEGORY, TAG, SORT, MANAGE_CATEGORY }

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
    onCopyAccount: (PassNoteDto) -> Unit,
    onCopyPassword: (PassNoteDto) -> Unit,
    onToggleFavorite: (PassNoteDto) -> Unit,
    onDeleteNote: (Long) -> Unit,
    onSortModeChange: (VaultSortMode) -> Unit,
    onCreateCategory: (String) -> Unit,
    onRenameCategory: (String, String) -> Unit,
    onDeleteCategory: (String) -> Unit,
    // 阶段6 密码历史
    onRestoreHistory: (PassNoteDto, PasswordHistoryDto) -> Unit = { _, _ -> },
    onDeleteHistory: (PassNoteDto, PasswordHistoryDto) -> Unit = { _, _ -> },
    onClearHistory: (PassNoteDto) -> Unit = {},
    onCopyHistory: (PassNoteDto, PasswordHistoryDto) -> Unit = { _, _ -> }
) {
    // 查看/复制明文密码的二次验证门控（指纹或锁屏密码）
    val sensitiveGate = rememberSensitiveGate()
    var detailNoteId by remember { mutableStateOf<Long?>(null) }
    var showBrandPicker by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<VaultFilter>(VaultFilter.All) }
    var sheet by remember { mutableStateOf(ListSheet.NONE) }

    val visibleNotes = remember(notes, query, filter, sortMode) {
        VaultListLogic.visibleNotes(notes, query, filter, sortMode)
    }
    val groupSizes = remember(notes) { VaultListLogic.groupSizes(notes) }
    val allTags = remember(notes) { VaultListLogic.allTags(notes) }
    val categoryNames = remember(notes, categories) {
        (categories.map { it.name } + notes.map { it.category }).distinct()
    }
    val detailNote = detailNoteId?.let { id -> notes.find { it.id == id } }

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
                    if (notes.isEmpty()) "本地加密保存，纯离线"
                    else "共 ${notes.size} 条 · 本地加密保存",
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
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    focusedBorderColor = MaterialTheme.colorScheme.outline,
                    unfocusedBorderColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
            )

            // ---- 筛选 / 排序入口 ----
            Row(
                modifier = Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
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
            }
            Spacer(Modifier.height(10.dp))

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
                    items(visibleNotes, key = { it.id }) { note ->
                        val accountCount =
                            groupSizes[VaultListLogic.groupKey(note)] ?: 1
                        Card(
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { detailNoteId = note.id }
                                .border(
                                    0.75.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                                    RoundedCornerShape(20.dp)
                                ),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(top = 18.dp, bottom = 14.dp, start = 8.dp, end = 8.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    BrandIconView(
                                        title = note.title,
                                        fallbackColorHex = note.color,
                                        iconBase64 = note.iconBase64,
                                        iconId = note.iconId
                                    )
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = note.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = when {
                                            accountCount > 1 -> "$accountCount 个账号"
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
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable { onToggleFavorite(note) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (note.isFavorite) Icons.Rounded.Star
                                        else Icons.Rounded.StarBorder,
                                        contentDescription =
                                            if (note.isFavorite) "取消收藏" else "收藏",
                                        tint = if (note.isFavorite) Color(0xFFFF9500)
                                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showBrandPicker = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "添加密码")
        }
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
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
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
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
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
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .border(
                            0.75.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                            RoundedCornerShape(18.dp)
                        )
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
                categoryNames.forEach { name ->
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
                allTags.forEach { tag ->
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
                Spacer(Modifier.height(16.dp))
            }
        }
        ListSheet.SORT -> TopSheet(onDismissRequest = { sheet = ListSheet.NONE }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text("排序方式", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                VaultSortMode.entries.forEach { mode ->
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
        ListSheet.NONE -> Unit
    }

    if (showBrandPicker) {
        TopSheet(onDismissRequest = { showBrandPicker = false }) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
                Text("选择应用或公司", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.height(420.dp)
                ) {
                    items(BrandIcons.ALL) { brand ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.clickable {
                                showBrandPicker = false
                                onAddWithBrand(brand)
                            }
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
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
        animationSpec = tween(durationMillis = 180),
        label = "pw_chip_border"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(durationMillis = 180),
        label = "pw_chip_text"
    )
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .border(0.75.dp, borderColor, RoundedCornerShape(18.dp))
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
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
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
                    shape = RoundedCornerShape(14.dp),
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
                            shape = RoundedCornerShape(14.dp),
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
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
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
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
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
