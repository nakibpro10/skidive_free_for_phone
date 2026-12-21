package com.example.screen

import kotlin.math.min
import kotlin.math.roundToInt

data class PixelPoint(val x: Int, val y: Int)
data class GridPoint(val x: Double, val y: Double)
data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    fun contains(px: Int, py: Int): Boolean = px in left..right && py in top..bottom
}

object GridGeometry {
    const val GRID_MAX = 1000.0
    const val MAX_FRAME_SIDE = 1280
    const val ZOOM_OUTPUT_SIZE = 768

    fun gridToPixel(gx: Double, gy: Double, width: Int, height: Int): Result<PixelPoint> {
        if (gx < 0.0 || gx > GRID_MAX || gy < 0.0 || gy > GRID_MAX || gx.isNaN() || gy.isNaN()) {
            return Result.failure(
                IllegalArgumentException("Coordinates ($gx, $gy) are outside the 0–1000 grid.")
            )
        }
        val px = (gx / GRID_MAX * (width - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, (width - 1).coerceAtLeast(0))
        val py = (gy / GRID_MAX * (height - 1).coerceAtLeast(0)).roundToInt().coerceIn(0, (height - 1).coerceAtLeast(0))
        return Result.success(PixelPoint(px, py))
    }

    fun pixelToGrid(px: Int, py: Int, width: Int, height: Int): GridPoint {
        val gx = if (width > 1) (px.toDouble() / (width - 1) * GRID_MAX).coerceIn(0.0, GRID_MAX) else 0.0
        val gy = if (height > 1) (py.toDouble() / (height - 1) * GRID_MAX).coerceIn(0.0, GRID_MAX) else 0.0
        return GridPoint(gx, gy)
    }

    fun scaledFrameSize(srcWidth: Int, srcHeight: Int, maxSide: Int = MAX_FRAME_SIDE): Pair<Int, Int> {
        val longer = maxOf(srcWidth, srcHeight)
        if (longer <= maxSide || longer <= 0) return srcWidth.coerceAtLeast(1) to srcHeight.coerceAtLeast(1)
        val scale = maxSide.toDouble() / longer.toDouble()
        val w = (srcWidth * scale).roundToInt().coerceAtLeast(1)
        val h = (srcHeight * scale).roundToInt().coerceAtLeast(1)
        return w to h
    }

    /** Computes square crop around (centerX, centerY) of size max(min(w,h)/4, 300), kept inside bounds. */
    fun zoomCropRect(centerX: Int, centerY: Int, width: Int, height: Int): IntRect {
        val shorter = min(width, height)
        val side = maxOf(shorter / 4, 300).coerceAtMost(shorter)
        var left = centerX - side / 2
        var top = centerY - side / 2
        if (left < 0) left = 0
        if (top < 0) top = 0
        if (left + side > width) left = (width - side).coerceAtLeast(0)
        if (top + side > height) top = (height - side).coerceAtLeast(0)
        return IntRect(left, top, (left + side).coerceAtMost(width), (top + side).coerceAtMost(height))
    }

    fun cropGridToScreenPixel(cropGx: Double, cropGy: Double, cropRect: IntRect): Result<PixelPoint> {
        val local = gridToPixel(cropGx, cropGy, cropRect.width, cropRect.height).getOrElse {
            return Result.failure(it)
        }
        return Result.success(PixelPoint(cropRect.left + local.x, cropRect.top + local.y))
    }
}
