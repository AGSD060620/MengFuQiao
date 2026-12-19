package com.ricardo.mengfuqiao.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.core.security.SecurityCheckStatus
import com.ricardo.mengfuqiao.core.security.SecurityEventRecord
import com.ricardo.mengfuqiao.core.security.SecurityReport
import com.ricardo.mengfuqiao.core.security.SecuritySeverity
import com.ricardo.mengfuqiao.ui.components.TopSheet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 阶段9 安全中心（「我 → 安全中心」）：评分与检测结果全部来自真实数据
 * （SecurityAudit 解锁态内存检测）；问题条目可点按跳转对应记录逐项处理；
 * 安全事件只显示事件类型/计数/时间，不含任何秘密内容。
 */
@Composable
fun SecurityCenterSheet(
    report: SecurityReport,
    events: List<SecurityEventRecord>,
    vaultCreatedAt: Long,
    onDismiss: () -> Unit,
    onOpenEntry: (Long) -> Unit,
    onOpened: () -> Unit
) {
    LaunchedEffect(Unit) { onOpened() }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val scoreColor = when {
        report.score >= 90 -> Color(0xFF34C759)
        report.score >= 75 -> Color(0xFF30B0C7)
        report.score >= 60 -> Color(0xFFFF9500)
        report.score >= 40 -> Color(0xFFFF6B35)
        else -> Color(0xFFFF3B30)
    }

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .heightIn(max = 760.dp)
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("安全中心", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "账号 ${report.loginCount} · 资产 ${report.assetCount} · " +
                            "动态密钥 ${report.totpCount}" +
                            if (vaultCreatedAt > 0L) {
                                " · 保险库创建于 " + SimpleDateFormat(
                                    "yyyy-MM-dd", Locale.CHINA
                                ).format(Date(vaultCreatedAt))
                            } else {
                                ""
                            },
                        fontSize = 13.sp, color = muted
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // 评分（真实规则扣分，见 SecurityAudit 扣分表）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(18.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(76.dp)
                            .clip(CircleShape)
                            .border(5.dp, scoreColor, CircleShape)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                report.score.toString(),
                                fontSize = 26.sp, fontWeight = FontWeight.Bold,
                                color = scoreColor
                            )
                            Text("分", fontSize = 11.sp, color = muted)
                        }
                    }
                    Spacer(Modifier.size(16.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Shield, contentDescription = null,
                                tint = scoreColor, modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(
                                "安全评级：${report.gradeLabel}",
                                fontSize = 17.sp, fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (report.issues.isEmpty()) {
                                "未检出安全问题，继续保持"
                            } else {
                                "检出 ${report.issues.size} 项待处理：" +
                                    "弱密码 ${report.weakCount} · " +
                                    "重复 ${report.reusedEntryCount} · " +
                                    "长期未更新 ${report.oldCount}"
                            },
                            fontSize = 13.sp, color = muted
                        )
                        Text(
                            "评分由真实检测规则计算，不含虚构数据",
                            fontSize = 12.sp, color = muted
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text("检测项", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                report.checks.forEach { check ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp)
                    ) {
                        val (icon, tint) = when (check.status) {
                            SecurityCheckStatus.GOOD ->
                                Icons.Rounded.CheckCircle to Color(0xFF34C759)
                            SecurityCheckStatus.WARN ->
                                Icons.Rounded.Warning to Color(0xFFFF9500)
                            SecurityCheckStatus.BAD ->
                                Icons.Rounded.Error to Color(0xFFFF3B30)
                            SecurityCheckStatus.INFO ->
                                Icons.Rounded.Info to muted
                        }
                        Icon(
                            icon, contentDescription = null, tint = tint,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.size(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                check.label, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(check.detail, fontSize = 13.sp, color = muted)
                        }
                    }
                }

                if (report.issues.isNotEmpty()) {
                    Spacer(Modifier.height(18.dp))
                    Text(
                        "待处理问题（点按记录可跳转编辑）",
                        fontSize = 16.sp, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(8.dp))
                    report.issues.forEach { issue ->
                        val severityColor = when (issue.severity) {
                            SecuritySeverity.HIGH -> Color(0xFFFF3B30)
                            SecuritySeverity.MEDIUM -> Color(0xFFFF9500)
                            SecuritySeverity.LOW -> muted
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .then(
                                    if (issue.entryId != null) {
                                        Modifier.clickable {
                                            onOpenEntry(issue.entryId)
                                        }
                                    } else {
                                        Modifier
                                    }
                                )
                                .padding(vertical = 9.dp, horizontal = 4.dp)
                        ) {
                            Box(
                                modifier = Modifier.size(9.dp).clip(CircleShape)
                                    .background(severityColor)
                            )
                            Spacer(Modifier.size(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    issue.kind.label, fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = severityColor
                                )
                                Text(issue.message, fontSize = 13.sp, color = muted)
                            }
                            if (issue.entryId != null) {
                                Text("处理 ›", fontSize = 13.sp, color = muted)
                            }
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text("最近安全事件", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "只记录事件与计数，不记录密码等秘密内容；仅保留最近 500 条",
                    fontSize = 12.sp, color = muted
                )
                Spacer(Modifier.height(8.dp))
                if (events.isEmpty()) {
                    Text("暂无安全事件记录", fontSize = 13.sp, color = muted)
                } else {
                    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                    events.take(30).forEach { event ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    event.type?.label ?: event.typeName,
                                    fontSize = 14.sp
                                )
                                if (event.detail.isNotBlank()) {
                                    Text(
                                        event.detail, fontSize = 12.sp, color = muted
                                    )
                                }
                            }
                            Text(
                                fmt.format(Date(event.createdAt)),
                                fontSize = 12.sp, color = muted
                            )
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
