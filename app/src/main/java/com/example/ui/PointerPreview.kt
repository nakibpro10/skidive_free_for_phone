package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.data.PointerLook

@Composable
fun PointerLookPreviewRow(look: PointerLook, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PointerPreviewSquare(look = look, bgColor = Color(0xFFF6F7FA), borderColor = Color(0xFFDCE2EC))
        PointerPreviewSquare(look = look, bgColor = Color(0xFF1C1E26), borderColor = Color(0xFF283042))
    }
}

@Composable
private fun PointerPreviewSquare(
    look: PointerLook,
    bgColor: Color,
    borderColor: Color
) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(44.dp)) {
            val ox = size.width * 0.24f
            val oy = size.height * 0.14f
            val h = size.height * 0.72f
            val w = size.width * 0.50f

            val path = Path().apply {
                moveTo(ox, oy)
                lineTo(ox + w, oy + h * 0.62f)
                lineTo(ox + w * 0.48f, oy + h * 0.66f)
                lineTo(ox + w * 0.66f, oy + h * 0.96f)
                lineTo(ox + w * 0.44f, oy + h)
                lineTo(ox + w * 0.28f, oy + h * 0.71f)
                lineTo(ox, oy + h * 0.88f)
                close()
            }

            // Glow
            look.glowColor?.let { glow ->
                drawPath(
                    path = path,
                    color = Color(glow).copy(alpha = 0.4f),
                    style = Stroke(width = 6.dp.toPx())
                )
            }

            // Fill
            if (look.isClassic) {
                drawPath(path = path, color = Color.White)
                drawPath(path = path, color = Color.Black, style = Stroke(width = 1.5.dp.toPx()))
            } else {
                val brush = Brush.linearGradient(
                    colors = listOf(Color(look.tipColor), Color(look.tailColor)),
                    start = Offset(ox, oy),
                    end = Offset(ox + w, oy + h)
                )
                drawPath(path = path, brush = brush)
                drawPath(path = path, color = Color.White, style = Stroke(width = 1.5.dp.toPx()))
            }

            // Sparkles for Skydive look
            if (look.hasSparkles) {
                drawSparkle(
                    center = Offset(ox + w * 0.95f, oy + h * 0.14f),
                    radius = size.minDimension * 0.12f,
                    color = Color(look.tipColor)
                )
                drawSparkle(
                    center = Offset(ox + w * 1.18f, oy + h * 0.36f),
                    radius = size.minDimension * 0.075f,
                    color = Color(look.tailColor)
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSparkle(
    center: Offset,
    radius: Float,
    color: Color
) {
    val inner = radius * 0.32f
    val p = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + inner, center.y - inner)
        lineTo(center.x + radius, center.y)
        lineTo(center.x + inner, center.y + inner)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - inner, center.y + inner)
        lineTo(center.x - radius, center.y)
        lineTo(center.x - inner, center.y - inner)
        close()
    }
    drawPath(p, color = color)
}
