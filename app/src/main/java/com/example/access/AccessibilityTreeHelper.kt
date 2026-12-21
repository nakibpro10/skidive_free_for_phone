package com.example.access

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.TextMatcher
import com.example.screen.GridGeometry
import com.example.screen.GridPoint
import kotlin.math.hypot

data class ScreenElement(
    val role: String,
    val name: String,
    val value: String,
    val isPassword: Boolean,
    val enabled: Boolean,
    val checked: Boolean,
    val selected: Boolean,
    val focused: Boolean,
    val checkable: Boolean,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: Rect,
    val gridCenter: GridPoint,
    val node: AccessibilityNodeInfo
)

object AccessibilityTreeHelper {

    fun mapRole(node: AccessibilityNodeInfo): String {
        val cls = node.className?.toString().orEmpty()
        val simple = cls.substringAfterLast('.').lowercase()
        return when {
            simple == "button" || simple == "imagebutton" -> "button"
            simple.contains("edittext") || simple.contains("autocompletetextview") -> "field"
            simple.contains("checkbox") -> "checkbox"
            simple.contains("switch") || simple.contains("togglebutton") -> "switch"
            simple.contains("radiobutton") -> "radio"
            simple.contains("tab") -> "tab"
            simple.contains("spinner") -> "combo"
            simple.contains("menuitem") -> "menu"
            node.collectionItemInfo != null -> "item"
            node.isClickable && (simple.contains("textview") || cls.contains("link", true)) -> {
                if (simple.contains("link")) "link" else "text"
            }
            else -> "text"
        }
    }

    fun extractName(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) return text
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (desc.isNotEmpty()) return desc
        val hint = node.hintText?.toString()?.trim().orEmpty()
        if (hint.isNotEmpty()) return hint
        val labeled = runCatching { node.labeledBy?.text?.toString()?.trim().orEmpty() }.getOrDefault("")
        if (labeled.isNotEmpty()) return labeled
        val viewId = node.viewIdResourceName?.substringAfterLast("/")?.replace('_', ' ')?.trim().orEmpty()
        return viewId
    }

    fun collectElements(
        roots: List<AccessibilityNodeInfo>,
        screenWidth: Int,
        screenHeight: Int,
        maxNodes: Int = 600
    ): List<ScreenElement> {
        val out = mutableListOf<ScreenElement>()
        val visited = HashSet<Int>()

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || out.size >= maxNodes) return
            if (!node.isVisibleToUser) return
            val id = System.identityHashCode(node)
            if (!visited.add(id)) return

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() > 0 && bounds.height() > 0) {
                val role = mapRole(node)
                val name = extractName(node)
                val isPwd = node.isPassword
                val isEdit = node.isEditable || role == "field"
                val value = when {
                    isPwd -> "(hidden)"
                    isEdit -> node.text?.toString().orEmpty()
                    else -> ""
                }
                val isMeaningful = name.isNotEmpty() || isEdit || node.isClickable || node.isCheckable
                if (isMeaningful) {
                    val center = GridGeometry.pixelToGrid(
                        bounds.centerX(), bounds.centerY(), screenWidth, screenHeight
                    )
                    out.add(
                        ScreenElement(
                            role = role,
                            name = name,
                            value = value,
                            isPassword = isPwd,
                            enabled = node.isEnabled,
                            checked = node.isChecked,
                            selected = node.isSelected,
                            focused = node.isFocused,
                            checkable = node.isCheckable,
                            clickable = node.isClickable,
                            editable = isEdit,
                            bounds = bounds,
                            gridCenter = center,
                            node = node
                        )
                    )
                }
            }
            val count = node.childCount
            for (i in 0 until count) {
                walk(node.getChild(i))
            }
        }

        roots.forEach { walk(it) }
        return out
    }

    fun findBestMatches(
        elements: List<ScreenElement>,
        query: String,
        roleFilter: String? = null
    ): List<ScreenElement> {
        val normalizedRole = roleFilter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        return elements
            .filter { normalizedRole == null || it.role.equals(normalizedRole, ignoreCase = true) }
            .mapNotNull { el ->
                val score = TextMatcher.rankMatch(el.name, query)
                if (score != null) el to score else null
            }
            .sortedWith(compareBy<Pair<ScreenElement, Int>> { it.second }.thenBy { it.first.bounds.top }.thenBy { it.first.bounds.left })
            .map { it.first }
    }

    fun findElementAtPoint(elements: List<ScreenElement>, px: Int, py: Int): ScreenElement? {
        return elements
            .filter { it.bounds.contains(px, py) && (it.name.isNotEmpty() || it.clickable) }
            .minByOrNull { it.bounds.width().toLong() * it.bounds.height().toLong() }
    }

    fun findNearbyMatch(
        elements: List<ScreenElement>,
        target: String,
        gx: Double,
        gy: Double,
        maxGridDist: Double = 30.0
    ): ScreenElement? {
        return findBestMatches(elements, target)
            .map { el ->
                val dist = hypot(el.gridCenter.x - gx, el.gridCenter.y - gy)
                el to dist
            }
            .filter { it.second <= maxGridDist }
            .minByOrNull { it.second }?.first
    }

    fun closestNames(elements: List<ScreenElement>, query: String, limit: Int = 15): List<String> {
        val qWords = TextMatcher.normalize(query).split(" ").filter { it.isNotEmpty() }
        val named = elements.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
        return named.sortedByDescending { name ->
            val n = TextMatcher.normalize(name)
            var score = 0
            for (w in qWords) {
                if (n.contains(w)) score += 3
                else if (w.length >= 3 && n.contains(w.take(3))) score += 1
            }
            score
        }.take(limit)
    }

    fun findFieldByLabel(elements: List<ScreenElement>, label: String): ScreenElement? {
        // 1. Direct match on editable/checkable/combo elements
        val interactive = elements.filter { it.editable || it.checkable || it.role == "combo" }
        val direct = interactive
            .mapNotNull { el ->
                val hint = el.node.hintText?.toString().orEmpty()
                val desc = el.node.contentDescription?.toString().orEmpty()
                val labeled = runCatching { el.node.labeledBy?.text?.toString().orEmpty() }.getOrDefault("")
                val viewId = el.node.viewIdResourceName?.substringAfterLast("/")?.replace('_', ' ').orEmpty()
                val best = listOf(hint, desc, labeled, el.name, viewId)
                    .mapNotNull { TextMatcher.rankMatch(it, label) }
                    .minOrNull()
                if (best != null) el to best else null
            }
            .minByOrNull { it.second }?.first
        if (direct != null) return direct

        // 2. Match a label text element, then pick nearest editable/checkable/combo just below or right
        val labelEl = findBestMatches(elements, label).firstOrNull() ?: return null
        val lb = labelEl.bounds
        return interactive
            .mapNotNull { field ->
                val fb = field.bounds
                val toRight = fb.left >= lb.left && absDy(fb, lb) < 120 && (fb.left - lb.right) in -40..500
                val below = fb.top >= lb.top && (fb.top - lb.bottom) in -20..220 &&
                    fb.left < lb.right + 200 && fb.right > lb.left - 80
                if (toRight || below) {
                    val dist = hypot((fb.centerX() - lb.centerX()).toDouble(), (fb.centerY() - lb.centerY()).toDouble())
                    field to dist
                } else null
            }
            .minByOrNull { it.second }?.first
    }

    private fun absDy(a: Rect, b: Rect): Int = kotlin.math.abs(a.centerY() - b.centerY())

    fun findClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        var depth = 0
        while (cur != null && depth < 10) {
            if (cur.isClickable && cur.isEnabled) return cur
            cur = cur.parent
            depth++
        }
        return null
    }
}
