package com.example.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.abs

data class EncodedFrame(
    val bitmap: Bitmap,
    val base64Jpeg: String,
    val width: Int,
    val height: Int,
    val captureMs: Long,
    val capturedAtMs: Long,
    val isLight: Boolean
)

object FrameDiff {
    const val CHANNEL_THRESHOLD = 24
    const val FRAME_CHANGE_FRACTION = 0.0005 // 0.05 %
    const val WATCH_CHANGE_FRACTION = 0.002   // 0.2 %
    const val SAMPLE_STEP = 4

    /**
     * Pure JVM-testable pixel change fraction.
     * Excludes optional excludeRects (e.g., floating bubble, pointer fade) and optional top/bottom strips.
     */
    fun changedFraction(
        prevPixels: IntArray,
        currPixels: IntArray,
        width: Int,
        height: Int,
        excludeTopPx: Int = 0,
        excludeBottomPx: Int = 0,
        excludeRects: List<IntRect> = emptyList(),
        step: Int = SAMPLE_STEP,
        threshold: Int = CHANNEL_THRESHOLD
    ): Double {
        if (prevPixels.size != currPixels.size || width <= 0 || height <= 0) return 1.0
        val yStart = excludeTopPx.coerceIn(0, height)
        val yEnd = (height - excludeBottomPx.coerceAtLeast(0)).coerceIn(yStart, height)
        var total = 0
        var changed = 0
        var y = yStart
        while (y < yEnd) {
            val rowOffset = y * width
            var x = 0
            while (x < width) {
                var excluded = false
                for (r in excludeRects) {
                    if (r.contains(x, y)) {
                        excluded = true
                        break
                    }
                }
                if (!excluded) {
                    total++
                    val idx = rowOffset + x
                    val c1 = prevPixels[idx]
                    val c2 = currPixels[idx]
                    val dr = abs(((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF))
                    val dg = abs(((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF))
                    val db = abs((c1 and 0xFF) - (c2 and 0xFF))
                    if (dr > threshold || dg > threshold || db > threshold) {
                        changed++
                    }
                }
                x += step
            }
            y += step
        }
        return if (total == 0) 0.0 else changed.toDouble() / total.toDouble()
    }

    fun hasScreenChanged(
        prevPixels: IntArray,
        currPixels: IntArray,
        width: Int,
        height: Int,
        excludeRects: List<IntRect> = emptyList()
    ): Boolean = changedFraction(
        prevPixels = prevPixels,
        currPixels = currPixels,
        width = width,
        height = height,
        excludeRects = excludeRects
    ) > FRAME_CHANGE_FRACTION
}

object FrameEncoder {

    fun scaleBitmap(source: Bitmap): Bitmap {
        val (tw, th) = GridGeometry.scaledFrameSize(source.width, source.height)
        return if (tw == source.width && th == source.height) {
            source.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            Bitmap.createScaledBitmap(source, tw, th, true).let {
                if (it.isMutable && it.config == Bitmap.Config.ARGB_8888) it
                else it.copy(Bitmap.Config.ARGB_8888, true)
            }
        }
    }

    fun extractPixels(bitmap: Bitmap): IntArray {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels
    }

    fun encodeFrame(
        source: Bitmap,
        drawGrid: Boolean,
        captureMs: Long,
        isLight: Boolean,
        quality: Int = 75
    ): EncodedFrame {
        val scaled = scaleBitmap(source)
        if (drawGrid) {
            drawCoordinateGrid(scaled)
        }
        val base64 = bitmapToBase64Jpeg(scaled, quality)
        return EncodedFrame(
            bitmap = scaled,
            base64Jpeg = base64,
            width = scaled.width,
            height = scaled.height,
            captureMs = captureMs,
            capturedAtMs = System.currentTimeMillis(),
            isLight = isLight
        )
    }

    fun createZoomImage(
        fullBitmap: Bitmap,
        screenPointX: Int,
        screenPointY: Int
    ): Pair<IntRect, String> {
        val cropRect = GridGeometry.zoomCropRect(
            screenPointX, screenPointY, fullBitmap.width, fullBitmap.height
        )
        val cropped = Bitmap.createBitmap(
            fullBitmap,
            cropRect.left,
            cropRect.top,
            cropRect.width.coerceAtLeast(1),
            cropRect.height.coerceAtLeast(1)
        )
        val outSize = GridGeometry.ZOOM_OUTPUT_SIZE
        val scaled = Bitmap.createScaledBitmap(cropped, outSize, outSize, true)
            .copy(Bitmap.Config.ARGB_8888, true)
        if (cropped !== scaled) cropped.recycle()

        drawCoordinateGrid(scaled)

        // Draw red crosshair at tapped/guessed point inside the crop
        val canvas = Canvas(scaled)
        val relX = ((screenPointX - cropRect.left).toFloat() / cropRect.width.coerceAtLeast(1)) * outSize
        val relY = ((screenPointY - cropRect.top).toFloat() / cropRect.height.coerceAtLeast(1)) * outSize
        val crosshairOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(190, 0, 0, 0)
            strokeWidth = 6f
            style = Paint.Style.STROKE
        }
        val crosshairRed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(239, 68, 68)
            strokeWidth = 3f
            style = Paint.Style.STROKE
        }
        val arm = 36f
        val r = 16f
        canvas.drawLine(relX - arm, relY, relX + arm, relY, crosshairOutline)
        canvas.drawLine(relX, relY - arm, relX, relY + arm, crosshairOutline)
        canvas.drawCircle(relX, relY, r, crosshairOutline)
        canvas.drawLine(relX - arm, relY, relX + arm, relY, crosshairRed)
        canvas.drawLine(relX, relY - arm, relX, relY + arm, crosshairRed)
        canvas.drawCircle(relX, relY, r, crosshairRed)

        val b64 = bitmapToBase64Jpeg(scaled, 80)
        scaled.recycle()
        return cropRect to b64
    }

    fun drawCoordinateGrid(bitmap: Bitmap) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(82, 255, 255, 255)
            strokeWidth = 1.2f
            style = Paint.Style.STROKE
        }
        val shadowLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(55, 0, 0, 0)
            strokeWidth = 2.2f
            style = Paint.Style.STROKE
        }
        val textSize = (minOf(w, h) * 0.025f).coerceIn(13f, 22f)
        val strokeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(220, 0, 0, 0)
            this.textSize = textSize
            style = Paint.Style.STROKE
            strokeWidth = 4f
            isFakeBoldText = true
        }
        val fillText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(235, 255, 255, 255)
            this.textSize = textSize
            style = Paint.Style.FILL
            isFakeBoldText = true
        }
        val bounds = Rect()

        for (step in 100..900 step 100) {
            val fx = w * (step / 1000f)
            val fy = h * (step / 1000f)
            canvas.drawLine(fx, 0f, fx, h, shadowLinePaint)
            canvas.drawLine(fx, 0f, fx, h, linePaint)
            canvas.drawLine(0f, fy, w, fy, shadowLinePaint)
            canvas.drawLine(0f, fy, w, fy, linePaint)

            val label = step.toString()
            fillText.getTextBounds(label, 0, label.length, bounds)
            val topX = (fx - bounds.width() / 2f).coerceIn(4f, w - bounds.width() - 4f)
            val topY = bounds.height() + 6f
            canvas.drawText(label, topX, topY, strokeText)
            canvas.drawText(label, topX, topY, fillText)

            val leftX = 6f
            val leftY = (fy + bounds.height() / 2f).coerceIn(bounds.height() + 4f, h - 4f)
            canvas.drawText(label, leftX, leftY, strokeText)
            canvas.drawText(label, leftX, leftY, fillText)
        }
    }

    fun bitmapToBase64Jpeg(bitmap: Bitmap, quality: Int = 75): String {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }
}
