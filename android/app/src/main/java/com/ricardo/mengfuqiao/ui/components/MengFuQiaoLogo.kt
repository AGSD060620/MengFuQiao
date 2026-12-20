package com.ricardo.mengfuqiao.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * 梦浮桥线条 logo：圆形钥匙孔 + 弧线桥面 + 梯形桥墩。
 * 按用户展示图比例绘制，颜色由调用方按主题传入（深色白线 / 浅色黑线）。
 */
@Composable
fun MengFuQiaoLogo(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = w * 0.055f
        val stroke = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
        val cx = w / 2f

        // 圆形钥匙孔（上部）
        val circleRadius = w * 0.155f
        val circleCenter = Offset(cx, h * 0.26f)
        drawCircle(
            color = color,
            radius = circleRadius,
            center = circleCenter,
            style = stroke
        )

        // 梯形桥墩：上窄下宽，顶边与圆下部相接
        val trapezoid = Path().apply {
            moveTo(cx - w * 0.085f, h * 0.40f)
            lineTo(cx - w * 0.145f, h * 0.80f)
            quadraticBezierTo(cx - w * 0.15f, h * 0.86f, cx - w * 0.09f, h * 0.86f)
            lineTo(cx + w * 0.09f, h * 0.86f)
            quadraticBezierTo(cx + w * 0.15f, h * 0.86f, cx + w * 0.145f, h * 0.80f)
            lineTo(cx + w * 0.085f, h * 0.40f)
        }
        drawPath(path = trapezoid, color = color, style = stroke)

        // 弧线桥面：横跨梯形中部，两端下垂
        val bridge = Path().apply {
            moveTo(w * 0.04f, h * 0.78f)
            quadraticBezierTo(cx, h * 0.46f, w * 0.96f, h * 0.78f)
        }
        drawPath(path = bridge, color = color, style = stroke)
    }
}
