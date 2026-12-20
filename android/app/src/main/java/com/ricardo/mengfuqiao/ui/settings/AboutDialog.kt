package com.ricardo.mengfuqiao.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ricardo.mengfuqiao.ui.components.LaClaveModalContainer
import com.ricardo.mengfuqiao.ui.components.MengFuQiaoLogo
import com.ricardo.mengfuqiao.ui.components.jellyClickable
import com.ricardo.mengfuqiao.ui.theme.LaClaveBoldWeight
import com.ricardo.mengfuqiao.ui.theme.LocalLaClaveDimens

@Composable
fun AboutDialog(
    isOpen: Boolean,
    isDark: Boolean,
    appVersion: String,
    @Suppress("UNUSED_PARAMETER") onShowAlert: (String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onBeforeExternalJump: () -> Unit,
    onDismiss: () -> Unit
) {
    LaClaveModalContainer(
        isDark = isDark,
        visible = isOpen,
        onDismiss = onDismiss,
        widthFraction = 0.85f,
        maxWidth = 340.dp,
        cornerRadius = 24.dp,
        contentPadding = 25.dp,
        verticalPadding = 30.dp
    ) {
        val dimens = LocalLaClaveDimens.current
        val primaryText = if (isDark) MaterialTheme.colorScheme.onSurface else Color.Black
        val mutedText = if (isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF5D5D5D)

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(width = 128.dp, height = 96.dp)
                    .glassPanel(
                        isDark = isDark,
                        shape = RoundedCornerShape(28.dp),
                        elevation = 8.dp,
                        brush = glassCardBrush(isDark)
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlassTopHighlight(
                    isDark = isDark,
                    horizontalPadding = 28.dp,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
                MengFuQiaoLogo(
                    color = primaryText,
                    modifier = Modifier.size(width = 96.dp, height = 68.dp)
                )
            }
            Text(
                text = "梦浮桥",
                fontSize = dimens.text3xl,
                fontWeight = FontWeight.Bold,
                letterSpacing = 3.sp,
                color = primaryText
            )
            Text(
                text = "密码密钥管理器 · 纯本地加密保险库",
                fontSize = dimens.textSm,
                color = mutedText,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Version: $appVersion",
                fontSize = dimens.textSm,
                fontWeight = LaClaveBoldWeight,
                color = mutedText
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "指纹与锁屏密码解锁 · AES-256-GCM 字段加密\n零网络权限 · 数据只存本机 · 手动加密备份",
                fontSize = dimens.textXs,
                lineHeight = dimens.textXs * 1.6f,
                textAlign = TextAlign.Center,
                color = mutedText
            )
            Text(
                text = "端到端本地加密 · 安全保护",
                fontSize = dimens.textSm,
                color = mutedText,
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                text = "作者：依布拉音 · Muse（AI 协作者）",
                fontSize = dimens.textSm,
                fontWeight = LaClaveBoldWeight,
                color = primaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                text = "基于 nexen33/LaClaveApp 修改，遵循 CC BY-NC 4.0",
                fontSize = 11.sp,
                color = mutedText.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        Spacer(Modifier.height(22.dp))

        val closeShape = RoundedCornerShape(16.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = 6.dp,
                    shape = closeShape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f),
                    spotColor = Color.Black.copy(alpha = if (isDark) 0.40f else 0.10f)
                )
                .clip(closeShape)
                .background(
                    glassButtonBrush(
                        if (isDark) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            Color(0xFFE5E5E5)
                        }
                    )
                )
                .border(1.dp, glassEdgeBrush(isDark), closeShape)
                .jellyClickable(enabled = isOpen, onClick = onDismiss),
            contentAlignment = Alignment.Center
        ) {
            GlassTopHighlight(
                isDark = isDark,
                horizontalPadding = 16.dp,
                modifier = Modifier.align(Alignment.TopCenter)
            )
            Text(
                text = "关闭",
                fontSize = dimens.textSm,
                fontWeight = LaClaveBoldWeight,
                color = primaryText,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
    }
}
