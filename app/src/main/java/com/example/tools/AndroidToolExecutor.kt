package com.example.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.example.access.AccessibilityHolder
import com.example.access.AccessibilityTreeHelper
import com.example.access.AnnotationOverlay
import com.example.access.AnnotationShape
import com.example.access.ScreenElement
import com.example.access.SkydiveAccessibilityService
import com.example.data.ActionSpeed
import com.example.data.AppSettings
import com.example.data.FileToolsManager
import com.example.data.TextMatcher
import com.example.screen.FrameDiff
import com.example.screen.FrameEncoder
import com.example.screen.GridGeometry
import com.example.screen.GridPoint
import com.example.screen.IntRect
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

data class ToolExecutionResult(
    val ok: Boolean,
    val text: String,
    val shouldSendFreshFrame: Boolean = false,
    val actedPoints: List<GridPoint> = emptyList()
)

interface ZoomQuestionBridge {
    suspend fun askZoomQuestion(
        promptBuilder: (questionNumber: Int) -> String,
        cropRect: IntRect,
        zoomBase64Jpeg: String
    ): ZoomAnswer
}

data class ZoomAnswer(
    val found: Boolean,
    val x: Double = 0.0,
    val y: Double = 0.0,
    val timedOut: Boolean = false
)

class AndroidToolExecutor(
    private val context: Context,
    private val fileTools: FileToolsManager,
    private val urlValidator: UrlValidator,
    private val settingsProvider: () -> AppSettings,
    private val zoomBridge: ZoomQuestionBridge,
    private val isCancelled: () -> Boolean
) {
    private val packageManager = context.packageManager

    fun fileWouldReplace(path: String, append: Boolean): Boolean =
        !append && fileTools.fileExists(path)

    fun listInstalledLauncherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolves = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolves.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            val label = ri.loadLabel(packageManager)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            pkg to label
        }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
    }

    fun matchInstalledApp(query: String): Pair<String, String>? {
        val apps = listInstalledLauncherApps()
        return apps.mapNotNull { app ->
            TextMatcher.rankMatch(app.second, query)?.let { app to it }
        }.minByOrNull { it.second }?.first
    }

    suspend fun execute(toolName: String, args: JSONObject): ToolExecutionResult {
        return when (toolName) {
            "phone_actions" -> execPhoneActions(args)
            "refine_point" -> execRefinePoint(args)
            "tap_element" -> execTapElement(args)
            "fill_form" -> execFillForm(args)
            "read_screen_text" -> execReadScreenText(args)
            "wait_for" -> execWaitFor(args)
            "open_app" -> execOpenApp(args)
            "list_apps" -> execListApps(args)
            "close_app" -> execCloseApp(args)
            "open_url" -> execOpenUrl(args)
            "open_path" -> fileTools.openPath(args.optString("path")).let { ToolExecutionResult(it.first, it.second, true) }
            "list_folder" -> fileTools.listFolder(args.optString("path")).let { ToolExecutionResult(it.first, it.second) }
            "search_files" -> fileTools.searchFiles(
                args.optString("folder"),
                args.optString("query"),
                args.optBoolean("recursive", true)
            ).let { ToolExecutionResult(it.first, it.second) }
            "read_text_file" -> fileTools.readTextFile(
                args.optString("path"),
                args.optInt("max_chars", 20000)
            ).let { ToolExecutionResult(it.first, it.second) }
            "write_text_file" -> fileTools.writeTextFile(
                args.optString("path"),
                args.optString("text"),
                args.optBoolean("append", false)
            ).let { ToolExecutionResult(it.first, it.second) }
            "create_folder" -> fileTools.createFolder(args.optString("path")).let { ToolExecutionResult(it.first, it.second) }
            "copy_path" -> fileTools.copyPath(args.optString("from"), args.optString("to")).let { ToolExecutionResult(it.first, it.second) }
            "move_path" -> fileTools.movePath(args.optString("from"), args.optString("to")).let { ToolExecutionResult(it.first, it.second) }
            "delete_path" -> fileTools.deletePath(
                args.optString("path"),
                args.optBoolean("confirm", false),
                args.optBoolean("recursive", false)
            ).let { ToolExecutionResult(it.first, it.second) }
            "draw_annotation" -> execDrawAnnotation(args)
            "clear_annotations" -> execClearAnnotations()
            "clipboard" -> execClipboard(args)
            else -> ToolExecutionResult(false, "Unknown tool: $toolName")
        }
    }

    private fun requireService(): SkydiveAccessibilityService? = AccessibilityHolder.instance

    private suspend fun execPhoneActions(args: JSONObject): ToolExecutionResult {
        val svc = requireService()
            ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val actionsArr = args.optJSONArray("actions")
            ?: return ToolExecutionResult(false, "phone_actions needs an actions array.")
        val settings = settingsProvider()
        val bounds = svc.getScreenBounds()
        val startMs = System.currentTimeMillis()
        val lines = mutableListOf<String>()
        val actedPoints = mutableListOf<GridPoint>()
        var lastTapInfo: Triple<Int, Int, IntArray?>? = null // px, py, beforePixels

        svc.isAssistantActing = true
        try {
            val total = actionsArr.length()
            for (i in 0 until total) {
                if (isCancelled()) {
                    lines.add("${i + 1}. cancelled (remaining actions did not run)")
                    return ToolExecutionResult(false, lines.joinToString("\n"), actedPoints = actedPoints)
                }
                val action = actionsArr.optJSONObject(i) ?: continue
                val type = action.optString("type").lowercase()
                val target = action.optString("target").trim()

                val stepOk: Boolean
                val stepMsg: String
                when (type) {
                    "tap", "double_tap", "long_press" -> {
                        val gx = action.optDouble("x", Double.NaN)
                        val gy = action.optDouble("y", Double.NaN)
                        val pxPt = GridGeometry.gridToPixel(gx, gy, bounds.width, bounds.height)
                            .getOrElse {
                                lines.add("${i + 1}. $type — failed: ${it.message}. Remaining actions did not run.")
                                return ToolExecutionResult(false, lines.joinToString("\n"), actedPoints = actedPoints)
                            }
                        if (svc.isOwnControlAt(pxPt.x, pxPt.y)) {
                            lines.add("${i + 1}. Not done: the point (${gx.toInt()}, ${gy.toInt()}) is on Skydive Live's own control. Open the app you mean first, then use the coordinates from the new screenshot.")
                            return ToolExecutionResult(false, lines.joinToString("\n"), actedPoints = actedPoints)
                        }

                        var tapX = pxPt.x
                        var tapY = pxPt.y
                        var note = ""

                        // Part 9.5: Pull taps onto control when target is given
                        if (settings.snapTapsToControl && target.isNotEmpty() && type == "tap") {
                            val roots = svc.getExternalWindowRoots()
                            val elements = AccessibilityTreeHelper.collectElements(roots, bounds.width, bounds.height)
                            val under = AccessibilityTreeHelper.findElementAtPoint(elements, tapX, tapY)
                            if (under != null && under.name.isNotEmpty() && TextMatcher.rankMatch(under.name, target) != null) {
                                val clickNode = AccessibilityTreeHelper.findClickableAncestor(under.node) ?: under.node
                                val cb = android.graphics.Rect()
                                clickNode.getBoundsInScreen(cb)
                                if (cb.width() > 0 && cb.height() > 0) {
                                    tapX = cb.centerX()
                                    tapY = cb.centerY()
                                    note = " (on \"${under.name}\")"
                                }
                            } else {
                                val nearby = AccessibilityTreeHelper.findNearbyMatch(elements, target, gx, gy, 30.0)
                                if (nearby != null) {
                                    val clickNode = AccessibilityTreeHelper.findClickableAncestor(nearby.node) ?: nearby.node
                                    val cb = android.graphics.Rect()
                                    clickNode.getBoundsInScreen(cb)
                                    tapX = cb.centerX()
                                    tapY = cb.centerY()
                                    note = " (moved onto \"${nearby.name}\")"
                                } else if (under != null && under.name.isNotEmpty() && TextMatcher.rankMatch(under.name, target) == null) {
                                    // Wrong control -> ask zoom question before tapping
                                    val (beforeBmp, _) = svc.captureScreenshot(1)
                                    if (beforeBmp != null) {
                                        val (cropRect, zoomB64) = FrameEncoder.createZoomImage(beforeBmp, tapX, tapY)
                                        beforeBmp.recycle()
                                        val ans = zoomBridge.askZoomQuestion(
                                            promptBuilder = { q ->
                                                "Question $q. Your point is on the control \"${under.name}\", not on \"$target\". The picture is a zoom of the area around your point: the crosshair is your point and the numbers are the 0–1000 grid of the picture. Call correct_point now with the position of \"$target\" on that grid, or with found=false when it is not in the picture."
                                            },
                                            cropRect = cropRect,
                                            zoomBase64Jpeg = zoomB64
                                        )
                                        if (ans.found) {
                                            val newPx = GridGeometry.cropGridToScreenPixel(ans.x, ans.y, cropRect).getOrNull()
                                            if (newPx != null) {
                                                tapX = newPx.x
                                                tapY = newPx.y
                                                note = " (re-aimed to \"$target\")"
                                            }
                                        } else {
                                            lines.add("${i + 1}. tap (${gx.toInt()}, ${gy.toInt()}) — stopped: point was on \"${under.name}\", not \"$target\". Remaining actions did not run.")
                                            return ToolExecutionResult(false, lines.joinToString("\n"), shouldSendFreshFrame = true, actedPoints = actedPoints)
                                        }
                                    }
                                }
                            }
                        }

                        // Capture before-pixels for last tap check (Part 9.6)
                        val isLastTap = (i == total - 1) && type == "tap" && settings.checkAndReaimTaps
                        val beforePixels = if (isLastTap) {
                            val (b, _) = svc.captureScreenshot(1)
                            b?.let {
                                val scaled = FrameEncoder.scaleBitmap(it)
                                val p = FrameEncoder.extractPixels(scaled)
                                scaled.recycle()
                                it.recycle()
                                p
                            }
                        } else null

                        if (settings.showPointer) {
                            svc.pointerOverlay.animateTap(
                                tapX.toFloat(), tapY.toFloat(),
                                settings.pointerLook, settings.pointerSpeed,
                                settings.actionSpeed.pointerGlideMultiplier,
                                longPress = (type == "long_press")
                            )
                        }

                        val ok = when (type) {
                            "tap" -> svc.performTap(tapX.toFloat(), tapY.toFloat(), 50L)
                            "double_tap" -> svc.performDoubleTap(tapX.toFloat(), tapY.toFloat())
                            else -> svc.performTap(tapX.toFloat(), tapY.toFloat(), action.optLong("ms", 600L).coerceIn(300L, 4000L))
                        }
                        val gp = GridGeometry.pixelToGrid(tapX, tapY, bounds.width, bounds.height)
                        actedPoints.add(gp)
                        lastTapInfo = if (isLastTap) Triple(tapX, tapY, beforePixels) else null
                        stepOk = ok
                        stepMsg = "$type (${gp.x.toInt()}, ${gp.y.toInt()}) — ${if (ok) "ok$note" else "cancelled by user touch"}"
                    }
                    "swipe", "drag" -> {
                        val x1 = GridGeometry.gridToPixel(action.optDouble("x", Double.NaN), action.optDouble("y", Double.NaN), bounds.width, bounds.height).getOrElse {
                            lines.add("${i + 1}. $type — failed: ${it.message}.")
                            return ToolExecutionResult(false, lines.joinToString("\n"), actedPoints = actedPoints)
                        }
                        val x2 = GridGeometry.gridToPixel(action.optDouble("x2", Double.NaN), action.optDouble("y2", Double.NaN), bounds.width, bounds.height).getOrElse {
                            lines.add("${i + 1}. $type — failed: ${it.message}.")
                            return ToolExecutionResult(false, lines.joinToString("\n"), actedPoints = actedPoints)
                        }
                        val ms = action.optLong("ms", if (type == "swipe") 300L else 600L)
                        if (settings.showPointer) {
                            svc.pointerOverlay.animateSwipe(
                                x1.x.toFloat(), x1.y.toFloat(),
                                x2.x.toFloat(), x2.y.toFloat(),
                                settings.pointerLook, ms
                            )
                        }
                        val ok = if (type == "swipe") {
                            svc.performSwipe(x1.x.toFloat(), x1.y.toFloat(), x2.x.toFloat(), x2.y.toFloat(), ms)
                        } else {
                            svc.performDrag(x1.x.toFloat(), x1.y.toFloat(), x2.x.toFloat(), x2.y.toFloat(), 500L, ms)
                        }
                        stepOk = ok
                        stepMsg = "$type — ${if (ok) "ok" else "cancelled"}"
                    }
                    "scroll" -> {
                        val dir = action.optString("direction", "down").lowercase()
                        val amount = action.optInt("amount", 3).coerceIn(1, 8)
                        val cx = if (action.has("x")) {
                            GridGeometry.gridToPixel(action.optDouble("x"), action.optDouble("y", 500.0), bounds.width, bounds.height).getOrNull()?.x ?: bounds.centerX
                        } else bounds.centerX
                        val cy = if (action.has("y")) {
                            GridGeometry.gridToPixel(action.optDouble("x", 500.0), action.optDouble("y"), bounds.width, bounds.height).getOrNull()?.y ?: bounds.centerY
                        } else bounds.centerY
                        val stepY = (bounds.height / 6f) * amount
                        val stepX = (bounds.width / 6f) * amount
                        val (sx, sy, ex, ey) = when (dir) {
                            "up" -> listOf(cx.toFloat(), (cy - stepY / 2f).coerceIn(60f, bounds.height - 60f), cx.toFloat(), (cy + stepY / 2f).coerceIn(60f, bounds.height - 60f))
                            "left" -> listOf((cx - stepX / 2f).coerceIn(40f, bounds.width - 40f), cy.toFloat(), (cx + stepX / 2f).coerceIn(40f, bounds.width - 40f), cy.toFloat())
                            "right" -> listOf((cx + stepX / 2f).coerceIn(40f, bounds.width - 40f), cy.toFloat(), (cx - stepX / 2f).coerceIn(40f, bounds.width - 40f), cy.toFloat())
                            else -> listOf(cx.toFloat(), (cy + stepY / 2f).coerceIn(60f, bounds.height - 60f), cx.toFloat(), (cy - stepY / 2f).coerceIn(60f, bounds.height - 60f))
                        }
                        if (settings.showPointer) {
                            svc.pointerOverlay.animateSwipe(sx, sy, ex, ey, settings.pointerLook, 320L)
                        }
                        val ok = svc.performSwipe(sx, sy, ex, ey, 320L)
                        stepOk = ok
                        stepMsg = "scroll $dir ($amount) — ${if (ok) "ok" else "cancelled"}"
                    }
                    "type" -> {
                        val txt = action.optString("text")
                        val replace = action.optBoolean("replace", false)
                        if (action.has("x") && action.has("y")) {
                            val pt = GridGeometry.gridToPixel(action.optDouble("x"), action.optDouble("y"), bounds.width, bounds.height).getOrNull()
                            if (pt != null && !svc.isOwnControlAt(pt.x, pt.y)) {
                                svc.performTap(pt.x.toFloat(), pt.y.toFloat(), 50L)
                                delay(160L)
                            }
                        }
                        val (ok, msg) = svc.typeIntoFocused(txt, replace, settings.actionSpeed == ActionSpeed.DELIBERATE)
                        stepOk = ok
                        stepMsg = "type \"${txt.take(24)}\" — ${if (ok) "ok ($msg)" else "failed: $msg"}"
                    }
                    "press" -> {
                        val key = action.optString("key")
                        val (ok, msg) = svc.pressKey(key)
                        stepOk = ok
                        stepMsg = "press $key — ${if (ok) "ok ($msg)" else "failed: $msg"}"
                    }
                    "wait" -> {
                        val ms = action.optLong("ms", 500L).coerceIn(0L, 10_000L)
                        delay(ms)
                        stepOk = true
                        stepMsg = "wait ${ms}ms — ok"
                    }
                    else -> {
                        stepOk = false
                        stepMsg = "unknown action type: $type"
                    }
                }
                lines.add("${i + 1}. $stepMsg")
                if (!stepOk) {
                    return ToolExecutionResult(
                        false,
                        "phone_actions: stopped at action ${i + 1}. Remaining actions did not run.\n" + lines.joinToString("\n"),
                        shouldSendFreshFrame = true,
                        actedPoints = actedPoints
                    )
                }
                if (i < total - 1 && settings.actionSpeed.pauseMs > 0L) {
                    delay(settings.actionSpeed.pauseMs)
                }
            }

            // Part 9.6: check if last tap changed the screen; zoom & re-aim if unchanged
            lastTapInfo?.let { (tapX, tapY, beforePx) ->
                if (beforePx != null) {
                    delay(350L)
                    val (afterBmp, _) = svc.captureScreenshot(2)
                    if (afterBmp != null) {
                        val scaledAfter = FrameEncoder.scaleBitmap(afterBmp)
                        val afterPx = FrameEncoder.extractPixels(scaledAfter)
                        val unchanged = !FrameDiff.hasScreenChanged(
                            beforePx, afterPx, scaledAfter.width, scaledAfter.height, svc.getExcludeRectsForDiff()
                        )
                        scaledAfter.recycle()
                        if (unchanged && !isCancelled()) {
                            val gx = GridGeometry.pixelToGrid(tapX, tapY, bounds.width, bounds.height).x.toInt()
                            val gy = GridGeometry.pixelToGrid(tapX, tapY, bounds.width, bounds.height).y.toInt()
                            val (cropRect, zoomB64) = FrameEncoder.createZoomImage(afterBmp, tapX, tapY)
                            val ans = zoomBridge.askZoomQuestion(
                                promptBuilder = { q ->
                                    "Question $q. The tap at ($gx, $gy) changed nothing on the screen. The picture is a zoom of the area around it: the crosshair is where the tap went and the numbers are the 0–1000 grid of the picture. Call correct_point now with the position of the thing you meant to tap on that grid, or with found=false when it is not in the picture or the tap already did its work."
                                },
                                cropRect = cropRect,
                                zoomBase64Jpeg = zoomB64
                            )
                            if (ans.found) {
                                val rePx = GridGeometry.cropGridToScreenPixel(ans.x, ans.y, cropRect).getOrNull()
                                if (rePx != null && !svc.isOwnControlAt(rePx.x, rePx.y)) {
                                    svc.performTap(rePx.x.toFloat(), rePx.y.toFloat(), 50L)
                                    val rgp = GridGeometry.pixelToGrid(rePx.x, rePx.y, bounds.width, bounds.height)
                                    actedPoints.add(rgp)
                                    lines.add("Re-aimed tap after no change -> (${rgp.x.toInt()}, ${rgp.y.toInt()}) tapped.")
                                }
                            } else {
                                lines.add("Nothing changed after the tap. Do not tap the same point again; try another way.")
                            }
                        }
                        afterBmp.recycle()
                    }
                }
            }

            val dur = System.currentTimeMillis() - startMs
            return ToolExecutionResult(
                true,
                "phone_actions: all ${actionsArr.length()} actions completed in $dur ms.\n" + lines.joinToString("\n"),
                shouldSendFreshFrame = true,
                actedPoints = actedPoints
            )
        } finally {
            svc.isAssistantActing = false
        }
    }

    private suspend fun execRefinePoint(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val bounds = svc.getScreenBounds()
        val gx = args.optDouble("x", Double.NaN)
        val gy = args.optDouble("y", Double.NaN)
        val target = args.optString("target", "the control")
        val px = GridGeometry.gridToPixel(gx, gy, bounds.width, bounds.height).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Invalid coordinates")
        }
        val bmp = svc.captureScreenshot(2).first
            ?: return ToolExecutionResult(false, "Could not capture screen for refine_point.")
        val (cropRect, zoomB64) = FrameEncoder.createZoomImage(bmp, px.x, px.y)
        bmp.recycle()
        val ans = zoomBridge.askZoomQuestion(
            promptBuilder = { q ->
                "Question $q. The picture is a zoom of the area around your guess for \"$target\": the crosshair is your guess and the numbers are the 0–1000 grid of the picture. Call correct_point now with the exact position of \"$target\" on that grid, or with found=false when it is not in the picture."
            },
            cropRect = cropRect,
            zoomBase64Jpeg = zoomB64
        )
        if (!ans.found) {
            return ToolExecutionResult(false, "refine_point: \"$target\" was not found in the zoomed area.")
        }
        val refinedPx = GridGeometry.cropGridToScreenPixel(ans.x, ans.y, cropRect).getOrElse {
            return ToolExecutionResult(false, "refine_point: invalid answer coordinates.")
        }
        val gp = GridGeometry.pixelToGrid(refinedPx.x, refinedPx.y, bounds.width, bounds.height)
        return ToolExecutionResult(
            true,
            "refine_point: exact position of \"$target\" is (${gp.x.toInt()}, ${gp.y.toInt()}) on the 0–1000 grid. Tap there with phone_actions."
        )
    }

    private suspend fun execTapElement(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val name = args.optString("name").trim()
        val role = args.optString("role").trim().ifEmpty { null }
        val nth = if (args.has("nth")) args.optInt("nth", 1) else 1
        val bounds = svc.getScreenBounds()
        val elements = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(), bounds.width, bounds.height)
        val matches = AccessibilityTreeHelper.findBestMatches(elements, name, role)

        if (matches.isEmpty()) {
            val closest = AccessibilityTreeHelper.closestNames(elements, name, 15)
            return ToolExecutionResult(false, FixedToolHints.tapElementNotFound(name, closest))
        }
        if (nth < 1 || nth > matches.size) {
            return ToolExecutionResult(false, "Found ${matches.size} control(s) matching \"$name\", but nth=$nth is out of range.")
        }
        val target = matches[nth - 1]
        if (!target.enabled) {
            return ToolExecutionResult(false, "the ${target.role} \"${target.name}\" is disabled (greyed out)")
        }

        val cx = target.bounds.centerX()
        val cy = target.bounds.centerY()
        val gp = GridGeometry.pixelToGrid(cx, cy, bounds.width, bounds.height)

        svc.isAssistantActing = true
        try {
            val (beforeBmp, _) = svc.captureScreenshot(1)
            val beforePx = beforeBmp?.let {
                val s = FrameEncoder.scaleBitmap(it)
                val p = FrameEncoder.extractPixels(s)
                s.recycle(); it.recycle(); p
            }

            val settings = settingsProvider()
            if (settings.showPointer) {
                svc.pointerOverlay.animateTap(
                    cx.toFloat(), cy.toFloat(), settings.pointerLook,
                    settings.pointerSpeed, settings.actionSpeed.pointerGlideMultiplier, false
                )
            }

            val clickNode = AccessibilityTreeHelper.findClickableAncestor(target.node)
            var ok = clickNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            if (!ok) {
                ok = svc.performTap(cx.toFloat(), cy.toFloat(), 50L)
            } else if (beforePx != null) {
                delay(300L)
                val (afterBmp, _) = svc.captureScreenshot(1)
                if (afterBmp != null) {
                    val s = FrameEncoder.scaleBitmap(afterBmp)
                    val afterPx = FrameEncoder.extractPixels(s)
                    val unchanged = !FrameDiff.hasScreenChanged(beforePx, afterPx, s.width, s.height, svc.getExcludeRectsForDiff())
                    s.recycle(); afterBmp.recycle()
                    if (unchanged) {
                        ok = svc.performTap(cx.toFloat(), cy.toFloat(), 50L)
                    }
                }
            }
            return ToolExecutionResult(
                ok,
                "tap_element: the ${target.role} \"${target.name}\" is at (${gp.x.toInt()}, ${gp.y.toInt()}). ${if (ok) "Tapped." else "Tap failed."}",
                shouldSendFreshFrame = true,
                actedPoints = listOf(gp)
            )
        } finally {
            svc.isAssistantActing = false
        }
    }

    private suspend fun execFillForm(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val fieldsArr = args.optJSONArray("fields")
            ?: return ToolExecutionResult(false, "fill_form needs a fields array.")
        val bounds = svc.getScreenBounds()
        val filled = mutableListOf<String>()
        val missed = mutableListOf<String>()

        svc.isAssistantActing = true
        try {
            for (i in 0 until fieldsArr.length()) {
                val item = fieldsArr.optJSONObject(i) ?: continue
                val label = item.optString("label").trim()
                val value = item.optString("value")
                val elements = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(), bounds.width, bounds.height)
                val field = AccessibilityTreeHelper.findFieldByLabel(elements, label)
                if (field == null) {
                    missed.add(label)
                    continue
                }
                when {
                    field.checkable || field.role == "checkbox" || field.role == "switch" -> {
                        val wantOn = value.equals("true", true) || value.equals("on", true) || value.equals("yes", true)
                        if (field.checked == wantOn) {
                            filled.add("\"$label\" was already ${if (wantOn) "on" else "off"}")
                        } else {
                            val node = AccessibilityTreeHelper.findClickableAncestor(field.node) ?: field.node
                            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            filled.add("\"$label\" ${if (wantOn) "on" else "off"}")
                        }
                    }
                    field.role == "combo" -> {
                        val node = AccessibilityTreeHelper.findClickableAncestor(field.node) ?: field.node
                        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        delay(350L)
                        val popEls = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(), bounds.width, bounds.height)
                        val option = AccessibilityTreeHelper.findBestMatches(popEls, value).firstOrNull()
                        if (option != null) {
                            val onode = AccessibilityTreeHelper.findClickableAncestor(option.node) ?: option.node
                            onode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            filled.add("\"$label\"")
                        } else {
                            svc.pressKey("back")
                            missed.add(label)
                        }
                    }
                    else -> {
                        val bundle = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                        }
                        if (field.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)) {
                            filled.add("\"$label\"")
                        } else {
                            svc.performTap(field.bounds.centerX().toFloat(), field.bounds.centerY().toFloat(), 50L)
                            delay(150L)
                            val (ok, _) = svc.typeIntoFocused(value, true, false)
                            if (ok) filled.add("\"$label\"") else missed.add(label)
                        }
                    }
                }
                delay(120L)
            }
        } finally {
            svc.isAssistantActing = false
        }

        val sb = StringBuilder()
        sb.append("fill_form: filled ${filled.size} fields")
        if (filled.isNotEmpty()) sb.append(": ${filled.joinToString(", ")}")
        sb.append(".")
        if (missed.isNotEmpty()) {
            sb.append(FixedToolHints.fillFormMissed(missed))
        }
        sb.append(" The form was not sent.")
        return ToolExecutionResult(filled.isNotEmpty() || missed.isEmpty(), sb.toString(), shouldSendFreshFrame = true)
    }

    private fun execReadScreenText(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val bounds = svc.getScreenBounds()
        val query = args.optString("query").trim()
        val ptX = if (args.has("x")) GridGeometry.gridToPixel(args.optDouble("x"), args.optDouble("y", 500.0), bounds.width, bounds.height).getOrNull()?.x else null
        val ptY = if (args.has("y")) GridGeometry.gridToPixel(args.optDouble("x", 500.0), args.optDouble("y"), bounds.width, bounds.height).getOrNull()?.y else null
        val elements = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(ptX, ptY), bounds.width, bounds.height)
        val filtered = if (query.isEmpty()) elements else elements.filter {
            TextMatcher.normalize(it.name).contains(TextMatcher.normalize(query)) ||
                TextMatcher.normalize(it.value).contains(TextMatcher.normalize(query))
        }
        val sb = StringBuilder()
        var namedCount = 0
        for (el in filtered) {
            if (el.name.isNotEmpty()) namedCount++
            val states = mutableListOf<String>()
            if (!el.enabled) states.add("disabled")
            if (el.checkable && el.checked) states.add("checked")
            if (el.selected) states.add("selected")
            if (el.focused) states.add("focused")
            val valPart = if (el.editable || el.isPassword) " = \"${el.value}\"" else ""
            val statePart = if (states.isNotEmpty()) " [${states.joinToString(", ")}]" else ""
            val line = "- ${el.role} \"${el.name}\"$valPart$statePart at (${el.gridCenter.x.toInt()}, ${el.gridCenter.y.toInt()})"
            if (sb.length + line.length + 1 > 6000) break
            sb.appendLine(line)
        }
        if (namedCount < 3) {
            sb.append(FixedToolHints.B7_LOW_TEXT)
        }
        return ToolExecutionResult(true, sb.toString().trimEnd().ifEmpty { "(no items)" + FixedToolHints.B7_LOW_TEXT })
    }

    private suspend fun execWaitFor(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val text = args.optString("text").trim()
        val gone = args.optBoolean("gone", false)
        val seconds = args.optInt("seconds", 8).coerceIn(1, 15)
        val startMs = System.currentTimeMillis()
        val deadline = startMs + seconds * 1000L
        val bounds = svc.getScreenBounds()

        if (text.isNotEmpty()) {
            val qNorm = TextMatcher.normalize(text)
            while (System.currentTimeMillis() < deadline && !isCancelled()) {
                val els = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(), bounds.width, bounds.height)
                val present = els.any {
                    TextMatcher.normalize(it.name).contains(qNorm) || TextMatcher.normalize(it.value).contains(qNorm)
                }
                val elapsed = (System.currentTimeMillis() - startMs) / 1000.0
                if (!gone && present) {
                    return ToolExecutionResult(true, String.format("wait_for: \"%s\" appeared after %.1f s.", text, elapsed), true)
                }
                if (gone && !present) {
                    return ToolExecutionResult(true, String.format("wait_for: \"%s\" disappeared after %.1f s.", text, elapsed), true)
                }
                delay(300L)
            }
            return ToolExecutionResult(false, "wait_for: timed out after $seconds s waiting for \"$text\" to ${if (gone) "disappear" else "appear"}.", true)
        }

        // Wait until screen stops changing
        var prevPx: IntArray? = null
        var prevW = 0
        var prevH = 0
        while (System.currentTimeMillis() < deadline && !isCancelled()) {
            val (bmp, _) = svc.captureScreenshot(1)
            if (bmp != null) {
                val s = FrameEncoder.scaleBitmap(bmp)
                val px = FrameEncoder.extractPixels(s)
                if (prevPx != null && prevW == s.width && prevH == s.height) {
                    if (!FrameDiff.hasScreenChanged(prevPx, px, s.width, s.height, svc.getExcludeRectsForDiff())) {
                        s.recycle(); bmp.recycle()
                        val elapsed = (System.currentTimeMillis() - startMs) / 1000.0
                        return ToolExecutionResult(true, String.format("wait_for: screen settled after %.1f s.", elapsed), true)
                    }
                }
                prevPx = px; prevW = s.width; prevH = s.height
                s.recycle(); bmp.recycle()
            }
            delay(300L)
        }
        return ToolExecutionResult(true, "wait_for: finished waiting ($seconds s).", true)
    }

    private suspend fun execOpenApp(args: JSONObject): ToolExecutionResult {
        val name = args.optString("name").trim()
        val match = matchInstalledApp(name) ?: run {
            val apps = listInstalledLauncherApps().map { it.second }.take(20)
            return ToolExecutionResult(false, "No app named \"$name\" found. Installed apps include: ${apps.joinToString(", ")}.")
        }
        val (pkg, label) = match
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return ToolExecutionResult(false, "App \"$label\" cannot be launched.")

        val svc = requireService()
        val startMs = System.currentTimeMillis()
        context.startActivity(launchIntent)
        while (System.currentTimeMillis() - startMs < 5000L && !isCancelled()) {
            if (svc?.foregroundApp?.packageName == pkg) {
                delay(250L)
                return ToolExecutionResult(true, "\"$label\" is open and in front.", true)
            }
            delay(200L)
        }
        return ToolExecutionResult(true, "Launched \"$label\". Check the newest frame.", true)
    }

    private fun execListApps(args: JSONObject): ToolExecutionResult {
        val query = args.optString("query").trim().lowercase()
        val apps = listInstalledLauncherApps()
            .filter { query.isEmpty() || it.second.lowercase().contains(query) }
        val front = requireService()?.foregroundApp?.label ?: "unknown"
        val body = apps.joinToString("\n") { "- ${it.second}" }
        return ToolExecutionResult(true, "App in front now: $front\nApps (${apps.size}):\n$body")
    }

    private suspend fun execCloseApp(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val rawName = args.optString("name").trim()
        val targetLabel = matchInstalledApp(rawName)?.second ?: rawName
        val bounds = svc.getScreenBounds()

        svc.isAssistantActing = true
        try {
            svc.pressKey("home")
            delay(250L)
            svc.pressKey("recents")
            delay(700L)

            val recentLabelsBefore = readRecentsCardLabels(svc, bounds)
            val card = findRecentCard(svc, bounds, targetLabel)
                ?: return ToolExecutionResult(
                    false,
                    CloseAppFormatter.notFound(targetLabel, recentLabelsBefore),
                    shouldSendFreshFrame = true
                )

            // Try dismiss/close action first, otherwise swipe up
            val dismissAction = card.node.actionList.firstOrNull {
                it.label?.toString()?.contains("dismiss", true) == true ||
                    it.label?.toString()?.contains("close", true) == true
            }
            if (dismissAction != null) {
                card.node.performAction(dismissAction.id)
            } else {
                val cx = card.bounds.centerX().toFloat().coerceIn(80f, bounds.width - 80f)
                val cy = card.bounds.centerY().toFloat().coerceIn(200f, bounds.height - 200f)
                svc.performSwipe(cx, cy, cx, 80f, 320L)
            }
            delay(600L)

            val recentLabelsAfter = readRecentsCardLabels(svc, bounds)
            val stillThere = CloseAppFormatter.isAppStillPresent(targetLabel, recentLabelsAfter)
            svc.pressKey("home")
            delay(200L)

            return if (stillThere) {
                ToolExecutionResult(false, CloseAppFormatter.stillInRecents(targetLabel), true)
            } else {
                ToolExecutionResult(true, CloseAppFormatter.closedSuccess(targetLabel), true)
            }
        } finally {
            svc.isAssistantActing = false
        }
    }

    private fun readRecentsCardLabels(svc: SkydiveAccessibilityService, bounds: IntRect): List<String> {
        val els = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(), bounds.width, bounds.height)
        return els.map { it.name.trim() }.filter { it.isNotEmpty() && it.length <= 60 }.distinct().take(20)
    }

    private fun findRecentCard(svc: SkydiveAccessibilityService, bounds: IntRect, label: String): ScreenElement? {
        val els = AccessibilityTreeHelper.collectElements(svc.getExternalWindowRoots(), bounds.width, bounds.height)
        return AccessibilityTreeHelper.findBestMatches(els, label).firstOrNull()
    }

    private suspend fun execOpenUrl(args: JSONObject): ToolExecutionResult {
        val raw = args.optString("url")
        when (val out = urlValidator.validateAndTrack(raw)) {
            is UrlValidator.Outcome.Rejected -> return ToolExecutionResult(false, out.message)
            is UrlValidator.Outcome.Duplicate -> return ToolExecutionResult(true, out.message)
            is UrlValidator.Outcome.Open -> {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(out.normalizedUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                return try {
                    context.startActivity(intent)
                    delay(900L)
                    ToolExecutionResult(true, "Opened ${out.normalizedUrl}.", true)
                } catch (e: Exception) {
                    ToolExecutionResult(false, "Could not open URL: ${e.message}")
                }
            }
        }
    }

    private fun execDrawAnnotation(args: JSONObject): ToolExecutionResult {
        val svc = requireService() ?: return ToolExecutionResult(false, "Accessibility service is not connected.")
        val bounds = svc.getScreenBounds()
        val p1 = GridGeometry.gridToPixel(args.optDouble("x"), args.optDouble("y"), bounds.width, bounds.height).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Invalid coordinates")
        }
        val p2 = GridGeometry.gridToPixel(args.optDouble("x2"), args.optDouble("y2"), bounds.width, bounds.height).getOrElse {
            return ToolExecutionResult(false, it.message ?: "Invalid coordinates")
        }
        val shape = args.optString("shape", "rect")
        val label = args.optString("label")
        val colorInt = AnnotationOverlay.parseColor(args.optString("color", "red"))
        val seconds = args.optLong("seconds", 8L).coerceIn(1L, 60L)
        svc.annotationOverlay.add(
            AnnotationShape(
                shape = shape,
                x1 = p1.x.toFloat(),
                y1 = p1.y.toFloat(),
                x2 = p2.x.toFloat(),
                y2 = p2.y.toFloat(),
                label = label,
                colorInt = colorInt,
                expiresAtMs = System.currentTimeMillis() + seconds * 1000L
            )
        )
        return ToolExecutionResult(true, "Drew $shape annotation.")
    }

    private fun execClearAnnotations(): ToolExecutionResult {
        requireService()?.annotationOverlay?.clearAll()
        return ToolExecutionResult(true, "Cleared all annotations.")
    }

    private fun execClipboard(args: JSONObject): ToolExecutionResult {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val hasText = args.has("text") && !args.isNull("text") && args.optString("text").isNotEmpty()
        return if (hasText) {
            val txt = args.optString("text")
            cm.setPrimaryClip(ClipData.newPlainText("skydive", txt))
            ToolExecutionResult(true, "Copied ${txt.length} characters to the clipboard.")
        } else {
            val inFront = requireService()?.foregroundApp?.packageName == context.packageName
            if (!inFront && requireService()?.foregroundApp != null) {
                ToolExecutionResult(false, "Android does not let the app read the clipboard while another app is in front. Ask the user to paste the text into the chat box of Skydive Live instead.")
            } else {
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                ToolExecutionResult(true, if (clip.isEmpty()) "Clipboard is empty." else "Clipboard: $clip")
            }
        }
    }
}
