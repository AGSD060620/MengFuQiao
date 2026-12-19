package com.ricardo.mengfuqiao.ui.passwords

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.ui.components.TopSheet

/**
 * 密码页：卡片只显示图标 + 标签（公司/应用名），不显示账号密码；
 * 点击卡片才在详情里显示账号和密码。
 */
@Composable
fun PasswordListScreen(
    notes: List<PassNoteDto>,
    visiblePasswordIds: Set<Long>,
    allowPasswordCopy: Boolean,
    onTogglePasswordVisibility: (Long) -> Unit,
    onEditNote: (Long) -> Unit,
    onAddWithBrand: (BrandIcon?) -> Unit,
    onCopyAccount: (String) -> Unit,
    onCopyPassword: (String) -> Unit
) {
    var detailNote by remember { mutableStateOf<PassNoteDto?>(null) }
    var showBrandPicker by remember { mutableStateOf(false) }

    // 液态玻璃底：彩色光晕渐变，卡片半透明磨砂浮在其上
    Box(
        modifier = Modifier.fillMaxSize().background(
            Brush.linearGradient(
                listOf(Color(0xFFFFFFFF), Color(0xFFF4F4F4), Color(0xFFEDEDED))
            )
        )
    ) {
        if (notes.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("还没有保存的密码", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("点右下角 + 选择应用图标添加", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(notes, key = { it.id }) { note ->
                    Card(
                        modifier = Modifier
                            .clickable { detailNote = note }
                            .border(
                                1.dp,
                                Brush.linearGradient(listOf(Color.White.copy(alpha = 0.9f), Color.White.copy(alpha = 0.25f))),
                                RoundedCornerShape(20.dp)
                            ),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.45f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            BrandIconView(title = note.title, fallbackColorHex = note.color, iconBase64 = note.iconBase64)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = note.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = note.category,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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

    detailNote?.let { note ->
        val passwordVisible = note.id in visiblePasswordIds
        TopSheet(onDismissRequest = { detailNote = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandIconView(title = note.title, fallbackColorHex = note.color, size = 44.dp, iconBase64 = note.iconBase64)
                    Spacer(Modifier.size(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(note.title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(note.category, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { detailNote = null; onEditNote(note.id) }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "编辑")
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text("账号", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        note.account.ifBlank { "（未填写）" },
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (note.account.isNotBlank()) {
                        IconButton(onClick = { onCopyAccount(note.account) }) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "复制账号")
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text("密码", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            note.password.isNullOrBlank() -> "（未填写）"
                            passwordVisible -> note.password
                            else -> "••••••••"
                        },
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (!note.password.isNullOrBlank()) {
                        IconButton(onClick = { onTogglePasswordVisibility(note.id) }) {
                            Icon(
                                if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                            )
                        }
                        if (allowPasswordCopy) {
                            IconButton(onClick = { onCopyPassword(note.password) }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "复制密码")
                            }
                        }
                    }
                }
                if (!note.extra.isNullOrBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Text("附加信息", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(note.extra, fontSize = 15.sp)
                }
                Spacer(Modifier.height(28.dp))
            }
        }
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
                            BrandIconView(title = brand.name, fallbackColorHex = null, size = 46.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                brand.name,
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
