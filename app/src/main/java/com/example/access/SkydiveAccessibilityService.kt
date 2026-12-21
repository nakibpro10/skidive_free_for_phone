package com.example.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.view.Display
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.screen.IntRect
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import kotlin.math.hypot

data class ForegroundAppInfo(
    val packageName: String,
    val label: String
)

object AccessibilityHolder {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile
    var instance: SkydiveAccessibilityService? = null
        private set

    fun attach(service: SkydiveAccessibilityService) {
        instance = service
        _connected.value = true
    }

    fun detach(service: SkydiveAccessibilityService) {
        if (instance === service) {
            instance = null
            _connected.value = false
        }
    }
}

class SkydiveAccessibilityService : AccessibilityService() {

    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private lateinit var windowManager: WindowManager

    lateinit var bubbleOverlay: FloatingBubbleOverlay
        private set
    lateinit var pointerOverlay: PointerOverlay
        private set
    lateinit var annotationOverlay: AnnotationOverlay
        private set

    @Volatile
    var foregroundApp: ForegroundAppInfo? = null
        private set

    @Volatile
    var isAssistantActing: Boolean = false

    @Volatile
    var lastOwnGestureAtMs: Long = 0L

    private var lastTapX = -1000f
    private var lastTapY = -1000f
    private var lastTapTimeMs = 0L

    var onUserTouchTakeover: (() -> Unit)? = null
    var onBubbleStop: (() -> Unit)? = null
    var onBubbleMute: (() -> Unit)? = null
    var onBubbleOpenApp: (() -> Unit)? = null
    var onBubblePositionSaved: ((Float, Float) -> Unit)? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        bubbleOverlay = FloatingBubbleOverlay(
            context = this,
            windowManager = windowManager,
            onStopClicked = { onBubbleStop?.invoke() },
            onMuteClicked = { onBubbleMute?.invoke() },
            onOpenAppClicked = { onBubbleOpenApp?.invoke() },
            onPositionSaved = { x, y -> onBubblePositionSaved?.invoke(x, y) }
        )
        pointerOverlay = PointerOverlay(this, windowManager)
        annotationOverlay = AnnotationOverlay(this, windowManager)
        AccessibilityHolder.attach(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::bubbleOverlay.isInitialized) bubbleOverlay.hide()
        if (::pointerOverlay.isInitialized) pointerOverlay.hide()
        if (::annotationOverlay.isInitialized) annotationOverlay.clearAll()
        screenshotExecutor.shutdownNow()
        AccessibilityHolder.detach(this)
    }

    override fun onInterrupt() {
        // Nothing required
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg.isNotEmpty() && !isIgnoredForegroundPackage(pkg)) {
                    val label = resolveAppLabel(pkg)
                    foregroundApp = ForegroundAppInfo(pkg, label)
                }
            }
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                if (isAssistantActing && pkg != packageName) {
                    val sinceGesture = System.currentTimeMillis() - lastOwnGestureAtMs
                    if (sinceGesture > 350L) {
                        onUserTouchTakeover?.invoke()
                    }
                }
            }
        }
    }

    private fun isIgnoredForegroundPackage(pkg: String): Boolean {
        if (pkg == packageName) return true
        if (pkg == "com.android.systemui") return true
        if (pkg.contains("inputmethod", true) || pkg.contains("keyboard", true) || pkg.contains("honeyboard", true)) {
            return true
        }
        return false
    }

    fun resolveAppLabel(pkg: String): String {
        return try {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    fun getScreenBounds(): IntRect {
        val b = windowManager.currentWindowMetrics.bounds
        return IntRect(b.left, b.top, b.right, b.bottom)
    }

    /** Returns (topInsetPx, bottomInsetPx) for status and navigation bars. */
    fun getSystemBarInsets(): Pair<Int, Int> {
        val metrics = windowManager.currentWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
        )
        return insets.top to insets.bottom
    }

    fun getOwnBubbleExcludeRect(): IntRect? {
        return if (::bubbleOverlay.isInitialized) bubbleOverlay.getCurrentRect() else null
    }

    fun getExcludeRectsForDiff(): List<IntRect> {
        val list = mutableListOf<IntRect>()
        getOwnBubbleExcludeRect()?.let { list.add(it) }
        if (::pointerOverlay.isInitialized) {
            pointerOverlay.getExcludeRectIfVisible()?.let { list.add(it) }
        }
        return list
    }

    fun isOwnControlAt(px: Int, py: Int): Boolean {
        getOwnBubbleExcludeRect()?.let { if (it.contains(px, py)) return true }
        val activePkg = rootInActiveWindow?.packageName?.toString()
        if (activePkg == packageName) {
            return true
        }
        return false
    }

    suspend fun captureScreenshot(maxRetries: Int = 3): Pair<Bitmap?, Long> {
        val startMs = System.currentTimeMillis()
        for (attempt in 0..maxRetries) {
            val deferred = CompletableDeferred<Pair<Bitmap?, Int>>()
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hw = screenshot.hardwareBuffer
                        val cs = screenshot.colorSpace
                        val bitmap = try {
                            val wrapped = Bitmap.wrapHardwareBuffer(hw, cs)
                            val copy = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped?.recycle()
                            copy
                        } catch (_: Exception) {
                            null
                        } finally {
                            hw.close()
                        }
                        deferred.complete(bitmap to 0)
                    }

                    override fun onFailure(errorCode: Int) {
                        deferred.complete(null to errorCode)
                    }
                }
            )
            val (bmp, err) = deferred.await()
            if (bmp != null) {
                return bmp to (System.currentTimeMillis() - startMs)
            }
            if (err == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && attempt < maxRetries) {
                delay(350L)
            } else {
                break
            }
        }
        return null to (System.currentTimeMillis() - startMs)
    }

    fun getExternalWindowRoots(pointX: Int? = null, pointY: Int? = null): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        val wins = windows
        if (!wins.isNullOrEmpty()) {
            val sorted = wins.sortedByDescending { it.layer }
            for (win in sorted) {
                val root = win.root ?: continue
                if (root.packageName?.toString() == packageName) continue
                if (pointX != null && pointY != null) {
                    val b = android.graphics.Rect()
                    win.getBoundsInScreen(b)
                    if (!b.contains(pointX, pointY)) continue
                }
                result.add(root)
            }
        }
        if (result.isEmpty()) {
            val root = rootInActiveWindow
            if (root != null && root.packageName?.toString() != packageName) {
                result.add(root)
            }
        }
        return result
    }

    suspend fun performTap(x: Float, y: Float, durationMs: Long = 50L): Boolean {
        val now = System.currentTimeMillis()
        val dtTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
        if (hypot((x - lastTapX).toDouble(), (y - lastTapY).toDouble()) <= 4.0 &&
            (now - lastTapTimeMs) < dtTimeout
        ) {
            delay(dtTimeout + 60L)
        }
        lastTapX = x
        lastTapY = y
        lastTapTimeMs = System.currentTimeMillis()

        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceAtLeast(20L))
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performDoubleTap(x: Float, y: Float): Boolean {
        val ok1 = performTap(x, y, 50L)
        if (!ok1) return false
        delay(100L)
        lastTapTimeMs = 0L // bypass anti-double-tap wait
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50L)
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 300L): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(50L, 4000L))
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performDrag(x1: Float, y1: Float, x2: Float, y2: Float, holdMs: Long = 500L, moveMs: Long = 600L): Boolean {
        val holdPath = Path().apply { moveTo(x1, y1) }
        val holdStroke = GestureDescription.StrokeDescription(holdPath, 0, holdMs, true)
        val okHold = dispatchAndWait(GestureDescription.Builder().addStroke(holdStroke).build())
        if (!okHold) return false
        val movePath = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val moveStroke = holdStroke.continueStroke(movePath, 0, moveMs, false)
        return dispatchAndWait(GestureDescription.Builder().addStroke(moveStroke).build())
    }

    private suspend fun dispatchAndWait(gesture: GestureDescription): Boolean {
        lastOwnGestureAtMs = System.currentTimeMillis()
        val deferred = CompletableDeferred<Boolean>()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                lastOwnGestureAtMs = System.currentTimeMillis()
                deferred.complete(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (isAssistantActing) {
                    onUserTouchTakeover?.invoke()
                }
                deferred.complete(false)
            }
        }, null)
        return if (!ok) false else deferred.await()
    }

    suspend fun typeIntoFocused(text: String, replace: Boolean, deliberate: Boolean): Pair<Boolean, String> {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return false to "No focused text field found."

        if (deliberate && text.contains(" ")) {
            val words = text.split(" ")
            val sb = StringBuilder(if (replace) "" else focused.text?.toString().orEmpty())
            for ((idx, word) in words.withIndex()) {
                if (idx > 0 || (sb.isNotEmpty() && !sb.endsWith(" "))) sb.append(" ")
                sb.append(word)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, sb.toString())
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                delay(60L)
            }
            return true to "${text.length} characters typed"
        }

        val finalText = if (replace) text else (focused.text?.toString().orEmpty() + text)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, finalText)
        }
        if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true to "${text.length} characters typed"
        }

        // Clipboard paste fallback with restore
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val oldClip = cm.primaryClip
        return try {
            cm.setPrimaryClip(ClipData.newPlainText("skydive_type", text))
            if (replace) {
                val len = focused.text?.length ?: 0
                val sel = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel)
            }
            val pasted = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            delay(80L)
            if (pasted) true to "${text.length} characters typed"
            else false to "Could not set text in the focused field."
        } finally {
            if (oldClip != null) cm.setPrimaryClip(oldClip)
        }
    }

    fun pressKey(key: String): Pair<Boolean, String> {
        return when (key.lowercase()) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK) to "pressed back"
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME) to "pressed home"
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS) to "opened recents"
            "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) to "opened notifications"
            "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) to "opened quick settings"
            "enter" -> {
                val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focused == null) {
                    false to "No focused field for enter. Tap the send or search button instead."
                } else {
                    val ok = focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                    if (ok) true to "pressed enter"
                    else false to "enter action not supported by this field; tap the send or search button instead."
                }
            }
            "select_all" -> {
                val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false to "No focused field."
                val len = focused.text?.length ?: 0
                val args = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
                }
                focused.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args) to "selected all text"
            }
            "copy" -> {
                val f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false to "No focused field."
                f.performAction(AccessibilityNodeInfo.ACTION_COPY) to "copied"
            }
            "cut" -> {
                val f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false to "No focused field."
                f.performAction(AccessibilityNodeInfo.ACTION_CUT) to "cut"
            }
            "paste" -> {
                val f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false to "No focused field."
                f.performAction(AccessibilityNodeInfo.ACTION_PASTE) to "pasted"
            }
            "clear" -> {
                val f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false to "No focused field."
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
                }
                f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) to "cleared field"
            }
            else -> false to "Unknown key: $key"
        }
    }
}
