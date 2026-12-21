package com.example.access

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import com.example.data.PointerLook
import com.example.screen.IntRect
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class BubbleRingState { LISTENING, ACTING, THINKING, MUTED }

class FloatingBubbleOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onStopClicked: () -> Unit,
    private val onMuteClicked: () -> Unit,
    private val onOpenAppClicked: () -> Unit,
    private val onPositionSaved: (Float, Float) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rootView: BubblePillView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var keepScreenOn = false
    private var currentRect: IntRect? = null
    private var isActingOrSpeaking = false
    private var isMuted = false
    private var ringState = BubbleRingState.LISTENING

    fun getCurrentRect(): IntRect? = currentRect

    @SuppressLint("ClickableViewAccessibility")
    fun show(xFrac: Float, yFrac: Float, keepScreenOn: Boolean) {
        this.keepScreenOn = keepScreenOn
        mainHandler.post {
            if (rootView != null) {
                updateFlags()
                return@post
            }
            val density = context.resources.displayMetrics.density
            val bounds = windowManager.currentWindowMetrics.bounds
            val pillW = (144 * density).toInt()
            val pillH = (52 * density).toInt()

            val view = BubblePillView(context, density) { action ->
                when (action) {
                    BubbleAction.STOP -> onStopClicked()
                    BubbleAction.MUTE -> onMuteClicked()
                    BubbleAction.OPEN -> onOpenAppClicked()
                }
            }
            view.setState(ringState, isActingOrSpeaking, isMuted)

            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                (if (keepScreenOn) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0)

            val initX = ((bounds.width() - pillW) * xFrac).toInt().coerceIn(0, (bounds.width() - pillW).coerceAtLeast(0))
            val initY = ((bounds.height() - pillH) * yFrac).toInt().coerceIn(0, (bounds.height() - pillH).coerceAtLeast(0))

            val params = WindowManager.LayoutParams(
                pillW,
                pillH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = initX
                y = initY
            }

            var startRawX = 0f
            var startRawY = 0f
            var startParamX = 0
            var startParamY = 0
            var dragging = false
            val touchSlop = (8 * density)

            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startRawX = event.rawX
                        startRawY = event.rawY
                        startParamX = params.x
                        startParamY = params.y
                        dragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - startRawX
                        val dy = event.rawY - startRawY
                        if (!dragging && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                            dragging = true
                        }
                        if (dragging) {
                            val b = windowManager.currentWindowMetrics.bounds
                            params.x = (startParamX + dx.toInt()).coerceIn(0, (b.width() - pillW).coerceAtLeast(0))
                            params.y = (startParamY + dy.toInt()).coerceIn(0, (b.height() - pillH).coerceAtLeast(0))
                            runCatching { windowManager.updateViewLayout(v, params) }
                            updateRect(params, pillW, pillH)
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (dragging) {
                            val b = windowManager.currentWindowMetrics.bounds
                            val maxW = (b.width() - pillW).coerceAtLeast(1)
                            val maxH = (b.height() - pillH).coerceAtLeast(1)
                            params.x = if (params.x + pillW / 2 < b.width() / 2) 0 else maxW
                            runCatching { windowManager.updateViewLayout(v, params) }
                            updateRect(params, pillW, pillH)
                            onPositionSaved(params.x.toFloat() / maxW, params.y.toFloat() / maxH)
                        } else {
                            view.handleTapAt(event.x)
                        }
                        true
                    }
                    else -> false
                }
            }

            runCatching {
                windowManager.addView(view, params)
                rootView = view
                layoutParams = params
                updateRect(params, pillW, pillH)
            }
        }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        keepScreenOn = enabled
        mainHandler.post { updateFlags() }
    }

    fun updateState(ring: BubbleRingState, actingOrSpeaking: Boolean, muted: Boolean) {
        ringState = ring
        isActingOrSpeaking = actingOrSpeaking
        isMuted = muted
        mainHandler.post {
            rootView?.setState(ring, actingOrSpeaking, muted)
        }
    }

    fun hide() {
        mainHandler.post {
            rootView?.let { v -> runCatching { windowManager.removeView(v) } }
            rootView = null
            layoutParams = null
            currentRect = null
        }
    }

    private fun updateFlags() {
        val view = rootView ?: return
        val params = layoutParams ?: return
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (keepScreenOn) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun updateRect(params: WindowManager.LayoutParams, w: Int, h: Int) {
        currentRect = IntRect(params.x, params.y, params.x + w, params.y + h)
    }

    private enum class BubbleAction { STOP, MUTE, OPEN }

    private class BubblePillView(
        context: Context,
        private val density: Float,
        private val onAction: (BubbleAction) -> Unit
    ) : View(context) {
        private var ring = BubbleRingState.LISTENING
        private var actingOrSpeaking = false
        private var muted = false

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(217, 30, 35, 48) // #1E2330 @ 85%
            style = Paint.Style.FILL
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
        }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            strokeCap = Paint.Cap.ROUND
            color = Color.WHITE
        }
        private val btnBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(45, 255, 255, 255)
        }
        private val rectF = RectF()

        fun setState(ring: BubbleRingState, actingOrSpeaking: Boolean, muted: Boolean) {
            this.ring = ring
            this.actingOrSpeaking = actingOrSpeaking
            this.muted = muted
            invalidate()
        }

        fun handleTapAt(x: Float) {
            val third = width / 3f
            when {
                x < third -> onAction(BubbleAction.STOP)
                x < third * 2f -> onAction(BubbleAction.MUTE)
                else -> onAction(BubbleAction.OPEN)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val pad = 2f * density
            rectF.set(pad, pad, width - pad, height - pad)
            val corner = rectF.height() / 2f
            canvas.drawRoundRect(rectF, corner, corner, bgPaint)

            ringPaint.color = when (ring) {
                BubbleRingState.LISTENING -> Color.rgb(34, 197, 94)
                BubbleRingState.ACTING -> Color.rgb(56, 189, 248)
                BubbleRingState.THINKING -> Color.rgb(245, 158, 11)
                BubbleRingState.MUTED -> Color.rgb(100, 116, 139)
            }
            canvas.drawRoundRect(rectF, corner, corner, ringPaint)

            val cy = height / 2f
            val r = 17f * density
            val x1 = width / 6f
            val x2 = width / 2f
            val x3 = width * 5f / 6f

            // Stop button
            btnBgPaint.color = if (actingOrSpeaking) Color.argb(230, 239, 68, 68) else Color.argb(45, 255, 255, 255)
            canvas.drawCircle(x1, cy, r, btnBgPaint)
            val sq = 5.5f * density
            iconPaint.color = Color.WHITE
            canvas.drawRoundRect(x1 - sq, cy - sq, x1 + sq, cy + sq, 2f * density, 2f * density, iconPaint)

            // Mic button
            btnBgPaint.color = if (muted) Color.argb(110, 100, 116, 139) else Color.argb(45, 255, 255, 255)
            canvas.drawCircle(x2, cy, r, btnBgPaint)
            val mw = 3.5f * density
            val mh = 5.5f * density
            iconPaint.color = Color.WHITE
            canvas.drawRoundRect(x2 - mw, cy - mh - 1f * density, x2 + mw, cy + mh - 2f * density, mw, mw, iconPaint)
            strokePaint.color = Color.WHITE
            canvas.drawArc(x2 - 6.5f * density, cy - 3f * density, x2 + 6.5f * density, cy + 5.5f * density, 0f, 180f, false, strokePaint)
            canvas.drawLine(x2, cy + 5.5f * density, x2, cy + 8.5f * density, strokePaint)
            if (muted) {
                strokePaint.color = Color.rgb(248, 113, 113)
                canvas.drawLine(x2 - 7.5f * density, cy - 7.5f * density, x2 + 7.5f * density, cy + 7.5f * density, strokePaint)
            }

            // Open app button (sky blue sparkle arrow)
            btnBgPaint.color = Color.argb(55, 56, 189, 248)
            canvas.drawCircle(x3, cy, r, btnBgPaint)
            val p = Path().apply {
                moveTo(x3 - 5f * density, cy - 6f * density)
                lineTo(x3 + 6f * density, cy - 1f * density)
                lineTo(x3 + 1f * density, cy + 1f * density)
                lineTo(x3 - 1f * density, cy + 6f * density)
                close()
            }
            iconPaint.color = Color.rgb(56, 189, 248)
            canvas.drawPath(p, iconPaint)
        }
    }
}

class PointerOverlay(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var view: PointerCanvasView? = null
    private var lastPointerRect: IntRect? = null
    private var fadeClearTimeMs = 0L

    fun getExcludeRectIfVisible(): IntRect? {
        return if (System.currentTimeMillis() < fadeClearTimeMs) lastPointerRect else null
    }

    fun showIfNeeded() {
        mainHandler.post {
            if (view != null) return@post
            val v = PointerCanvasView(context)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            )
            runCatching {
                windowManager.addView(v, params)
                view = v
            }
        }
    }

    fun animateTap(
        x: Float,
        y: Float,
        look: PointerLook,
        speed: Float,
        glideMultiplier: Float,
        longPress: Boolean
    ) {
        showIfNeeded()
        val d = context.resources.displayMetrics.density
        val pad = (44 * d).toInt()
        lastPointerRect = IntRect((x - pad).toInt(), (y - pad).toInt(), (x + pad).toInt(), (y + pad).toInt())
        val glideMs = if (glideMultiplier <= 0f) 0L else ((300f / speed.coerceIn(0.25f, 3f)) * glideMultiplier).toLong()
        fadeClearTimeMs = System.currentTimeMillis() + glideMs + 1350L
        mainHandler.post {
            view?.moveAndRipple(x, y, look, glideMs, longPress)
        }
    }

    fun animateSwipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        look: PointerLook,
        durationMs: Long
    ) {
        showIfNeeded()
        val d = context.resources.displayMetrics.density
        val pad = (40 * d).toInt()
        lastPointerRect = IntRect(
            (minOf(x1, x2) - pad).toInt(),
            (minOf(y1, y2) - pad).toInt(),
            (maxOf(x1, x2) + pad).toInt(),
            (maxOf(y1, y2) + pad).toInt()
        )
        fadeClearTimeMs = System.currentTimeMillis() + durationMs + 1200L
        mainHandler.post {
            view?.showTrail(x1, y1, x2, y2, look, durationMs)
        }
    }

    fun hide() {
        mainHandler.post {
            view?.let { runCatching { windowManager.removeView(it) } }
            view = null
            lastPointerRect = null
        }
    }

    private class PointerCanvasView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private var currentX = -1f
        private var currentY = -1f
        private var pointerAlpha = 0f
        private var currentLook = PointerLook.SKYDIVE

        private var rippleX = 0f
        private var rippleY = 0f
        private var rippleProgress = 1f
        private var rippleColor = Color.rgb(56, 189, 248)

        private var trailStart: PointF? = null
        private var trailEnd: PointF? = null
        private var trailAlpha = 0f

        private val fadeRunnable = Runnable { fadeOut() }

        fun moveAndRipple(tx: Float, ty: Float, look: PointerLook, glideMs: Long, longPress: Boolean) {
            removeCallbacks(fadeRunnable)
            currentLook = look
            pointerAlpha = 1f
            rippleColor = (if (longPress) look.longPressRingColor else look.tapRingColor).toInt()

            if (currentX < 0 || glideMs <= 0L) {
                currentX = tx
                currentY = ty
                startRipple(tx, ty)
                postDelayed(fadeRunnable, 800L)
            } else {
                val sx = currentX
                val sy = currentY
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = glideMs
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener { anim ->
                        val t = anim.animatedValue as Float
                        currentX = sx + (tx - sx) * t
                        currentY = sy + (ty - sy) * t
                        invalidate()
                        if (t >= 1f) {
                            startRipple(tx, ty)
                            postDelayed(fadeRunnable, 800L)
                        }
                    }
                    start()
                }
            }
        }

        fun showTrail(x1: Float, y1: Float, x2: Float, y2: Float, look: PointerLook, durationMs: Long) {
            removeCallbacks(fadeRunnable)
            currentLook = look
            pointerAlpha = 1f
            trailStart = PointF(x1, y1)
            trailEnd = PointF(x2, y2)
            trailAlpha = 1f
            val animDur = durationMs.coerceIn(180L, 1200L)
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = animDur
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    currentX = x1 + (x2 - x1) * t
                    currentY = y1 + (y2 - y1) * t
                    trailAlpha = 1f - t * 0.65f
                    invalidate()
                    if (t >= 1f) {
                        postDelayed({
                            trailStart = null
                            trailEnd = null
                            fadeOut()
                        }, 300L)
                    }
                }
                start()
            }
        }

        private fun startRipple(x: Float, y: Float) {
            rippleX = x
            rippleY = y
            rippleProgress = 0f
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 450L
                addUpdateListener { anim ->
                    rippleProgress = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        private fun fadeOut() {
            val startAlpha = pointerAlpha
            ValueAnimator.ofFloat(startAlpha, 0f).apply {
                duration = 320L
                addUpdateListener { anim ->
                    pointerAlpha = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            // Swipe trail
            val ts = trailStart
            val te = trailEnd
            if (ts != null && te != null && trailAlpha > 0.01f) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = currentLook.tapRingColor.toInt()
                    alpha = (trailAlpha * 210).toInt()
                    strokeWidth = 6f * density
                    strokeCap = Paint.Cap.ROUND
                    style = Paint.Style.STROKE
                }
                canvas.drawLine(ts.x, ts.y, currentX, currentY, p)
            }

            // Tap ripple: quick press disc + 2 expanding rings
            if (rippleProgress < 1f) {
                val baseA = (1f - rippleProgress)
                val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = rippleColor
                    style = Paint.Style.STROKE
                    strokeWidth = 3f * density
                    alpha = (baseA * 220).toInt()
                }
                val discP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = rippleColor
                    style = Paint.Style.FILL
                    alpha = (baseA * 95).toInt()
                }
                canvas.drawCircle(rippleX, rippleY, (12f + rippleProgress * 16f) * density, discP)
                canvas.drawCircle(rippleX, rippleY, (10f + rippleProgress * 30f) * density, ringP)
                val second = ((rippleProgress - 0.18f) / 0.82f).coerceIn(0f, 1f)
                if (second > 0f) {
                    ringP.alpha = ((1f - second) * 160).toInt()
                    canvas.drawCircle(rippleX, rippleY, (8f + second * 42f) * density, ringP)
                }
            }

            // Pointer arrow (28 dp tall)
            if (pointerAlpha > 0.01f && currentX >= 0 && currentY >= 0) {
                val h = 28f * density
                val w = 20f * density
                val path = Path().apply {
                    moveTo(currentX, currentY)
                    lineTo(currentX + w, currentY + h * 0.62f)
                    lineTo(currentX + w * 0.48f, currentY + h * 0.66f)
                    lineTo(currentX + w * 0.66f, currentY + h * 0.96f)
                    lineTo(currentX + w * 0.44f, currentY + h)
                    lineTo(currentX + w * 0.28f, currentY + h * 0.71f)
                    lineTo(currentX, currentY + h * 0.88f)
                    close()
                }
                val aInt = (pointerAlpha * 255).toInt().coerceIn(0, 255)

                // Soft glow
                currentLook.glowColor?.let { glow ->
                    val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = glow.toInt()
                        alpha = (pointerAlpha * 110).toInt()
                        style = Paint.Style.STROKE
                        strokeWidth = 6f * density
                    }
                    canvas.drawPath(path, glowPaint)
                }

                // Drop shadow
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb((pointerAlpha * 90).toInt(), 0, 0, 0)
                    style = Paint.Style.FILL
                }
                canvas.save()
                canvas.translate(1.5f * density, 2.5f * density)
                canvas.drawPath(path, shadowPaint)
                canvas.restore()

                val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    alpha = aInt
                    if (currentLook.isClassic) {
                        color = Color.WHITE
                    } else {
                        shader = LinearGradient(
                            currentX, currentY,
                            currentX + w, currentY + h,
                            currentLook.tipColor.toInt(),
                            currentLook.tailColor.toInt(),
                            Shader.TileMode.CLAMP
                        )
                    }
                }
                canvas.drawPath(path, fillPaint)

                val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.5f * density
                    color = if (currentLook.isClassic) Color.BLACK else Color.WHITE
                    alpha = aInt
                }
                canvas.drawPath(path, outlinePaint)

                if (currentLook.hasSparkles) {
                    drawFourPointSparkle(canvas, currentX + w * 0.92f, currentY + h * 0.14f, 5.5f * density, currentLook.tipColor.toInt(), aInt)
                    drawFourPointSparkle(canvas, currentX + w * 1.18f, currentY + h * 0.34f, 3.2f * density, currentLook.tailColor.toInt(), aInt)
                }
            }
        }

        private fun drawFourPointSparkle(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int, alpha: Int) {
            val inner = r * 0.32f
            val p = Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + inner, cy - inner)
                lineTo(cx + r, cy)
                lineTo(cx + inner, cy + inner)
                lineTo(cx, cy + r)
                lineTo(cx - inner, cy + inner)
                lineTo(cx - r, cy)
                lineTo(cx - inner, cy - inner)
                close()
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                this.alpha = alpha
                style = Paint.Style.FILL
            }
            canvas.drawPath(p, paint)
        }
    }
}

data class AnnotationShape(
    val shape: String, // rect, circle, arrow
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val label: String,
    val colorInt: Int,
    val expiresAtMs: Long
)

class AnnotationOverlay(
    private val context: Context,
    private val windowManager: WindowManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var view: AnnotationCanvasView? = null
    private val shapes = mutableListOf<AnnotationShape>()

    fun add(shape: AnnotationShape) {
        mainHandler.post {
            ensureAttached()
            shapes.add(shape)
            view?.update(shapes.toList())
            mainHandler.postDelayed({
                pruneExpired()
            }, (shape.expiresAtMs - System.currentTimeMillis()).coerceAtLeast(100L) + 50L)
        }
    }

    fun clearAll() {
        mainHandler.post {
            shapes.clear()
            view?.update(emptyList())
            removeIfEmpty()
        }
    }

    private fun pruneExpired() {
        val now = System.currentTimeMillis()
        shapes.removeAll { it.expiresAtMs <= now }
        view?.update(shapes.toList())
        removeIfEmpty()
    }

    private fun ensureAttached() {
        if (view != null) return
        val v = AnnotationCanvasView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            windowManager.addView(v, params)
            view = v
        }
    }

    private fun removeIfEmpty() {
        if (shapes.isEmpty()) {
            view?.let { runCatching { windowManager.removeView(it) } }
            view = null
        }
    }

    companion object {
        fun parseColor(name: String): Int = when (name.lowercase()) {
            "yellow" -> Color.rgb(250, 204, 21)
            "green" -> Color.rgb(34, 197, 94)
            "blue" -> Color.rgb(59, 130, 246)
            else -> Color.rgb(239, 68, 68)
        }
    }

    private class AnnotationCanvasView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        private var items: List<AnnotationShape> = emptyList()

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val chipBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(225, 15, 18, 24)
            style = Paint.Style.FILL
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 13f * density
            isFakeBoldText = true
        }

        fun update(list: List<AnnotationShape>) {
            items = list
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            for (s in items) {
                strokePaint.color = s.colorInt
                val left = minOf(s.x1, s.x2)
                val top = minOf(s.y1, s.y2)
                val right = maxOf(s.x1, s.x2)
                val bottom = maxOf(s.y1, s.y2)
                when (s.shape.lowercase()) {
                    "circle" -> canvas.drawOval(RectF(left, top, right, bottom), strokePaint)
                    "arrow" -> {
                        canvas.drawLine(s.x1, s.y1, s.x2, s.y2, strokePaint)
                        val angle = atan2((s.y2 - s.y1).toDouble(), (s.x2 - s.x1).toDouble())
                        val headLen = 16f * density
                        val xA = s.x2 - (headLen * cos(angle - 0.5)).toFloat()
                        val yA = s.y2 - (headLen * sin(angle - 0.5)).toFloat()
                        val xB = s.x2 - (headLen * cos(angle + 0.5)).toFloat()
                        val yB = s.y2 - (headLen * sin(angle + 0.5)).toFloat()
                        canvas.drawLine(s.x2, s.y2, xA, yA, strokePaint)
                        canvas.drawLine(s.x2, s.y2, xB, yB, strokePaint)
                    }
                    else -> canvas.drawRoundRect(
                        RectF(left, top, right, bottom),
                        10f * density,
                        10f * density,
                        strokePaint
                    )
                }

                if (s.label.isNotBlank()) {
                    val textW = labelPaint.measureText(s.label)
                    val padH = 10f * density
                    val padV = 6f * density
                    val chipH = labelPaint.textSize + padV * 2
                    val chipLeft = left.coerceIn(8f, (width - textW - padH * 2 - 8f).coerceAtLeast(8f))
                    val chipTop = (top - chipH - 6f * density).let { if (it < 16f) bottom + 8f * density else it }
                    val chipRect = RectF(chipLeft, chipTop, chipLeft + textW + padH * 2, chipTop + chipH)
                    canvas.drawRoundRect(chipRect, 8f * density, 8f * density, chipBgPaint)
                    canvas.drawText(s.label, chipLeft + padH, chipTop + padV + labelPaint.textSize * 0.85f, labelPaint)
                }
            }
        }
    }
}
