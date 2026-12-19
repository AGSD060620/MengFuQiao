package com.ricardo.mengfuqiao.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Web
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.autofill.AssociationFilter
import com.ricardo.mengfuqiao.core.autofill.AssociationLogic
import com.ricardo.mengfuqiao.core.autofill.AssociationRecord
import com.ricardo.mengfuqiao.core.autofill.UriNormalizer
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.ui.components.TopSheet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 阶段7 应用关联管理（「我 → 自动填充 → 应用关联管理」）：
 * 按应用/网址分组查看关联账号（含多账号、自动记忆标记、最近匹配），
 * 支持搜索筛选、新增/编辑（改目标或所属账号）/解除关联，
 * 以及批量解除自动记忆关联。关联数据仍存 vault_entry_uris 密文+盲索引。
 */

private sealed interface AssociationEditorState {
    data object New : AssociationEditorState
    data class Edit(val record: AssociationRecord) : AssociationEditorState
}

@Composable
fun AssociationManagerSheet(
    notes: List<PassNoteDto>,
    associations: List<AssociationRecord>,
    onDismiss: () -> Unit,
    onAdd: (entryId: Long, rawInput: String, forceType: Int?) -> Unit,
    onUpdate: (uriId: Long, entryId: Long, rawInput: String, forceType: Int?) -> Unit,
    onRemove: (uriId: Long) -> Unit,
    onClearAutoLearned: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(AssociationFilter.ALL) }
    var editor by remember { mutableStateOf<AssociationEditorState?>(null) }
    var confirmRemoveId by remember { mutableStateOf<Long?>(null) }
    var confirmClearAuto by remember { mutableStateOf(false) }

    val notesById = remember(notes) { notes.associateBy { it.id } }
    val summary = remember(associations) { AssociationLogic.summary(associations) }
    val groups = remember(associations, filter, query, notesById) {
        AssociationLogic.filterGroups(
            AssociationLogic.groupByTarget(associations), filter, query, notesById
        )
    }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 720.dp)
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("应用关联管理", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${summary.totalRecords} 条关联 · ${summary.totalTargets} 个应用/网址" +
                            if (summary.multiAccountTargets > 0) {
                                " · ${summary.multiAccountTargets} 个多账号"
                            } else {
                                ""
                            },
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索应用、网址、标题或账号") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = "搜索") },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清空搜索")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssocChip("全部", filter == AssociationFilter.ALL) {
                    filter = AssociationFilter.ALL
                }
                AssocChip("应用", filter == AssociationFilter.APP) {
                    filter = AssociationFilter.APP
                }
                AssocChip("网址", filter == AssociationFilter.WEB) {
                    filter = AssociationFilter.WEB
                }
                AssocChip("自动记忆", filter == AssociationFilter.AUTO_LEARNED) {
                    filter = AssociationFilter.AUTO_LEARNED
                }
                AssocChip("多账号", filter == AssociationFilter.MULTI_ACCOUNT) {
                    filter = AssociationFilter.MULTI_ACCOUNT
                }
            }
            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier.fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
            ) {
                when {
                    associations.isEmpty() -> Text(
                        "还没有任何关联。添加关联后，在对应应用或网站登录时" +
                            "可直接选择账号填充；同一应用可关联多个账号。",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                    groups.isEmpty() -> Text(
                        "没有符合条件的关联，换个关键词或筛选试试。",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                    else -> groups.forEach { group ->
                        Column(
                            modifier = Modifier.fillMaxWidth()
                                .padding(vertical = 8.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(16.dp)
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier.size(36.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Color(0xFF9575CD).copy(alpha = 0.15f)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        if (group.isApp) Icons.Rounded.Apps
                                        else Icons.Rounded.Web,
                                        contentDescription = null,
                                        tint = Color(0xFF9575CD),
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Spacer(Modifier.size(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        AssociationLogic.displayLabel(group.uri),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        buildString {
                                            append(if (group.isApp) "应用" else "网址")
                                            if (group.isMultiAccount) {
                                                append(" · ${group.records.size} 个账号")
                                            }
                                            if (group.lastMatchedAt > 0L) {
                                                append(
                                                    " · 最近匹配 " +
                                                        formatAssocDate(group.lastMatchedAt)
                                                )
                                            }
                                        },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            group.records.forEach { record ->
                                val note = notesById[record.entryId]
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(top = 10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            note?.title ?: "已删除条目",
                                            fontSize = 14.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            buildString {
                                                append(note?.account?.ifBlank { "（未填写账号）" }
                                                    ?: "")
                                                append(
                                                    if (record.isAutoLearned) {
                                                        " · 自动记忆"
                                                    } else {
                                                        " · 手动关联"
                                                    }
                                                )
                                                if (record.isInsecureHttp) {
                                                    append(" · 明文 HTTP")
                                                }
                                            },
                                            fontSize = 12.sp,
                                            color = if (record.isInsecureHttp) {
                                                Color(0xFFD70015)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            editor = AssociationEditorState.Edit(record)
                                        },
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Edit,
                                            contentDescription = "编辑关联",
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    if (confirmRemoveId == record.uriId) {
                                        TextButton(
                                            onClick = {
                                                confirmRemoveId = null
                                                onRemove(record.uriId)
                                            }
                                        ) {
                                            Text("确认解除？", color = Color(0xFFD70015))
                                        }
                                    } else {
                                        IconButton(
                                            onClick = { confirmRemoveId = record.uriId },
                                            modifier = Modifier.size(38.dp)
                                        ) {
                                            Icon(
                                                Icons.Rounded.LinkOff,
                                                contentDescription = "解除关联",
                                                tint = Color(0xFFD70015),
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { editor = AssociationEditorState.New },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text("添加关联")
            }
            if (summary.autoLearnedRecords > 0) {
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        if (confirmClearAuto) {
                            confirmClearAuto = false
                            onClearAutoLearned()
                        } else {
                            confirmClearAuto = true
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = null,
                        tint = Color(0xFFD70015),
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        if (confirmClearAuto) {
                            "确认解除全部 ${summary.autoLearnedRecords} 条自动记忆关联？"
                        } else {
                            "解除全部自动记忆关联（${summary.autoLearnedRecords} 条）"
                        },
                        color = Color(0xFFD70015)
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
    }

    when (val state = editor) {
        is AssociationEditorState.New -> AssociationEditorSheet(
            notes = notes,
            associations = associations,
            existing = null,
            onDismiss = { editor = null },
            onSave = { entryId, raw, forceType ->
                editor = null
                onAdd(entryId, raw, forceType)
            }
        )
        is AssociationEditorState.Edit -> AssociationEditorSheet(
            notes = notes,
            associations = associations,
            existing = state.record,
            onDismiss = { editor = null },
            onSave = { entryId, raw, forceType ->
                editor = null
                onUpdate(state.record.uriId, entryId, raw, forceType)
            }
        )
        null -> Unit
    }
}

@Composable
private fun AssocChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceContainer
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            label,
            fontSize = 14.sp,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun formatAssocDate(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ms))

@Composable
private fun AssociationEditorSheet(
    notes: List<PassNoteDto>,
    associations: List<AssociationRecord>,
    existing: AssociationRecord?,
    onDismiss: () -> Unit,
    onSave: (entryId: Long, rawInput: String, forceType: Int?) -> Unit
) {
    var selectedEntryId by remember(existing?.uriId) {
        mutableStateOf(existing?.entryId ?: notes.firstOrNull()?.id)
    }
    var forceType by remember(existing?.uriId) {
        mutableStateOf(existing?.uriType ?: UriNormalizer.URI_TYPE_APP)
    }
    var input by remember(existing?.uriId) {
        mutableStateOf(
            existing?.let { record ->
                if (record.isApp) {
                    UriNormalizer.extractPackageName(record.uri) ?: record.uri
                } else {
                    record.uri
                }
            } ?: ""
        )
    }
    var accountQuery by remember(existing?.uriId) { mutableStateOf("") }
    var errorText by remember(existing?.uriId) { mutableStateOf<String?>(null) }

    val visibleNotes = remember(notes, accountQuery) {
        val q = accountQuery.trim().lowercase()
        if (q.isEmpty()) {
            notes
        } else {
            notes.filter {
                it.title.lowercase().contains(q) || it.account.lowercase().contains(q)
            }
        }
    }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 700.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text(
                if (existing == null) "添加关联" else "编辑关联",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "同一应用/网址可关联多个账号，填充时选择使用哪个",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))

            Text("关联到账号", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (notes.size > 6) {
                OutlinedTextField(
                    value = accountQuery,
                    onValueChange = { accountQuery = it },
                    placeholder = { Text("搜索账号") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
            }
            if (visibleNotes.isEmpty()) {
                Text(
                    "没有可选账号，请先在密码页添加账号",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            visibleNotes.take(30).forEach { note ->
                val selected = selectedEntryId == note.id
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .clickable { selectedEntryId = note.id }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            note.title,
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            note.account.ifBlank { "（未填写账号）" },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (selected) {
                        Text(
                            "已选",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            Text("关联类型", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssocChip("应用", forceType == UriNormalizer.URI_TYPE_APP) {
                    forceType = UriNormalizer.URI_TYPE_APP
                }
                AssocChip("网址", forceType == UriNormalizer.URI_TYPE_WEB) {
                    forceType = UriNormalizer.URI_TYPE_WEB
                }
            }
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = {
                    Text(
                        if (forceType == UriNormalizer.URI_TYPE_APP) {
                            "应用包名"
                        } else {
                            "网址 / 域名"
                        }
                    )
                },
                placeholder = {
                    Text(
                        if (forceType == UriNormalizer.URI_TYPE_APP) {
                            "如 com.tencent.mm"
                        } else {
                            "如 example.com 或 https://example.com"
                        }
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            if (forceType == UriNormalizer.URI_TYPE_WEB &&
                input.trim().startsWith("http://", ignoreCase = true)
            ) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "明文 HTTP 站点：填充时将有安全警告，请确认站点可信",
                    fontSize = 12.sp,
                    color = Color(0xFFD70015)
                )
            }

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
                        val entryId = selectedEntryId
                        if (entryId == null) {
                            errorText = "请先选择账号"
                            return@Button
                        }
                        when (val result = AssociationLogic.validate(
                            input, entryId, associations,
                            excludeUriId = existing?.uriId,
                            forceType = forceType
                        )) {
                            is AssociationLogic.ValidationResult.Invalid ->
                                errorText = result.message
                            is AssociationLogic.ValidationResult.Valid ->
                                onSave(entryId, input.trim(), forceType)
                        }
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
