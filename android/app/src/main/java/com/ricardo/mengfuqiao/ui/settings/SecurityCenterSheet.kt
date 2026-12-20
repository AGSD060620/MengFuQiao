package com.ricardo.mengfuqiao.ui.settings

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
    // TopSheet 底面为不透明 surface，卡片用更实的玻璃卡配方（同设置弹窗）
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val outlineSubtle = if (isDark) {
        Color.White.copy(alpha = 0.09f)
    } else {
        Color(0xFF0D0D0D).copy(alpha = 0.07f)
    }
    val scoreColor = when {
        report.score >= 90 -> Color(0xFF34C759)
        report.score >= 75 -> Color(0xFF30B0C7)
        report.score >= 60 -> Color(0xFFFF9500)
        report.score >= 40 -> Color(0xFFFF6B35)
        else -> Color(0xFFFF3B30)
    }

    var targetFraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(report.score) {
        targetFraction = (report.score.coerceIn(0, 100)) / 100f
    }
    val animatedSweep by animateFloatAsState(
        targetValue = targetFraction * 360f,
        animationSpec = tween(durationMillis = 700, easing = FastOutSlowInEasing),
        label = "security_score_sweep"
    )
    val trackColor = scoreColor.copy(alpha = 0.16f)

    TopSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
                                " · 创建于 " + SimpleDateFormat(
                                    "yyyy-MM-dd", Locale.CHINA
                                ).format(Date(vaultCreatedAt))
                            } else {
                                ""
                            },
                        fontSize = 12.5.sp,
                        color = muted
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(glassCardBrush(isDark))
                        .border(1.dp, glassEdgeBrush(isDark), CircleShape)
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭")
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // 动态环形评分卡（真实规则扣分，见 SecurityAudit 扣分表）
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassPanel(
                            isDark = isDark,
                            shape = RoundedCornerShape(24.dp),
                            elevation = 10.dp,
                            brush = glassCardBrush(isDark)
                        )
                        .padding(18.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(80.dp)
                    ) {
                        Canvas(modifier = Modifier.size(80.dp)) {
                            val strokePx = 7.dp.toPx()
                            val inset = strokePx / 2f
                            val arcSize = Size(size.width - strokePx, size.height - strokePx)
                            val topLeft = Offset(inset, inset)
                            drawArc(
                                color = trackColor,
                                startAngle = -90f,
                                sweepAngle = 360f,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                            drawArc(
                                color = scoreColor,
                                startAngle = -90f,
                                sweepAngle = animatedSweep,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = strokePx, cap = StrokeCap.Round)
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                report.score.toString(),
                                fontSize = 25.sp,
                                fontWeight = FontWeight.Bold,
                                color = scoreColor
                            )
                            Text("分", fontSize = 10.5.sp, color = muted)
                        }
                    }
                    Spacer(Modifier.size(16.dp))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = scoreColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.size(6.dp))
                            Text(
                                "安全评级：${report.gradeLabel}",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            if (report.issues.isEmpty()) {
                                "未检出安全问题，继续保持"
                            } else {
                                "检出 ${report.issues.size} 项待处理：" +
                                    "弱 ${report.weakCount} · " +
                                    "重复 ${report.reusedEntryCount} · " +
                                    "旧 ${report.oldCount}"
                            },
                            fontSize = 13.sp,
                            color = muted
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "评分由真实检测规则实时计算",
                            fontSize = 11.5.sp,
                            color = muted.copy(alpha = 0.85f)
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text("检测项", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = muted)
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glassPanel(
                            isDark = isDark,
                            shape = RoundedCornerShape(24.dp),
                            elevation = 8.dp,
                            brush = glassCardBrush(isDark)
                        )
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    report.checks.forEachIndexed { idx, check ->
                        if (idx > 0) {
                            HorizontalDivider(color = outlineSubtle)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp)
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
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        Brush.verticalGradient(
                                            colors = listOf(
                                                tint.copy(alpha = if (isDark) 0.26f else 0.18f),
                                                tint.copy(alpha = if (isDark) 0.14f else 0.09f)
                                            )
                                        )
                                    )
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color.White.copy(
                                                    alpha = if (isDark) 0.28f else 0.65f
                                                ),
                                                tint.copy(alpha = if (isDark) 0.22f else 0.16f)
                                            )
                                        ),
                                        shape = RoundedCornerShape(10.dp)
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    tint = tint,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.size(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    check.label,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(check.detail, fontSize = 12.5.sp, color = muted)
                            }
                        }
                    }
                }

                if (report.issues.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    Text(
                        "待处理问题（点按可跳转编辑）",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = muted
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassPanel(
                                isDark = isDark,
                                shape = RoundedCornerShape(24.dp),
                                elevation = 8.dp,
                                brush = glassCardBrush(isDark)
                            )
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        report.issues.forEachIndexed { idx, issue ->
                            if (idx > 0) {
                                HorizontalDivider(color = outlineSubtle)
                            }
                            val severityColor = when (issue.severity) {
                                SecuritySeverity.HIGH -> Color(0xFFFF3B30)
                                SecuritySeverity.MEDIUM -> Color(0xFFFF9500)
                                SecuritySeverity.LOW -> muted
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (issue.entryId != null) {
                                            Modifier.clickable {
                                                onOpenEntry(issue.entryId)
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(vertical = 11.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(severityColor)
                                )
                                Spacer(Modifier.size(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        issue.kind.label,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = severityColor
                                    )
                                    Text(issue.message, fontSize = 12.5.sp, color = muted)
                                }
                                if (issue.entryId != null) {
                                    Icon(
                                        Icons.Rounded.ChevronRight,
                                        contentDescription = "处理",
                                        tint = muted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text("最近安全事件", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = muted)
                Spacer(Modifier.height(3.dp))
                Text(
                    "只记录事件与计数，不记录密码等秘密内容；仅保留最近 500 条",
                    fontSize = 11.5.sp,
                    color = muted.copy(alpha = 0.85f)
                )
                Spacer(Modifier.height(8.dp))
                if (events.isEmpty()) {
                    Text("暂无安全事件记录", fontSize = 13.sp, color = muted)
                } else {
                    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glassPanel(
                                isDark = isDark,
                                shape = RoundedCornerShape(24.dp),
                                elevation = 8.dp,
                                brush = glassCardBrush(isDark)
                            )
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        events.take(30).forEachIndexed { idx, event ->
                            if (idx > 0) {
                                HorizontalDivider(color = outlineSubtle)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        event.type?.label ?: event.typeName,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (event.detail.isNotBlank()) {
                                        Text(
                                            event.detail,
                                            fontSize = 12.sp,
                                            color = muted
                                        )
                                    }
                                }
                                Text(
                                    fmt.format(Date(event.createdAt)),
                                    fontSize = 11.5.sp,
                                    color = muted
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
