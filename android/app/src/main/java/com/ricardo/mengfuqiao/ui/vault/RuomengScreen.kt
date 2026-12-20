package com.ricardo.mengfuqiao.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.crypto.PassNoteDto
import com.ricardo.mengfuqiao.data.vault.TotpItem

/**
 * 若梦页（v2.1.4 起只保留动态密钥）。
 *
 * 原保险库资产 UI（转盘/资产列表/新建编辑入口）已按用户要求删除：
 * 资产类内容改在浮生页记录。数据层不删——已有资产条目
 * （银行卡/证件/安全笔记/Wi-Fi/许可证/自定义资产）仍保留在保险库与
 * 加密备份中，导入/恢复/合并/校验和完全兼容，只是不再展示、不再新建，
 * 导出备份时仍会一并带出，不会丢数据。
 */
@Composable
fun RuomengScreen(
    totps: List<TotpItem>,
    totpPlaintextDisplay: Boolean = false,
    totpCopyRequiresAuth: Boolean = true,
    onSaveTotp: (PassNoteDto) -> Unit,
    onToggleFavoriteTotp: (TotpItem) -> Unit,
    onDeleteTotp: (Long) -> Unit,
    onCopyTotpCode: (TotpItem, String) -> Unit
) {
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
                    "动态密钥 ${totps.size} 个",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TotpSection(
                items = totps,
                plaintextDisplay = totpPlaintextDisplay,
                copyRequiresAuth = totpCopyRequiresAuth,
                onSaveTotp = onSaveTotp,
                onToggleFavorite = onToggleFavoriteTotp,
                onDeleteTotp = onDeleteTotp,
                onCopyCode = onCopyTotpCode
            )
        }
    }
}
