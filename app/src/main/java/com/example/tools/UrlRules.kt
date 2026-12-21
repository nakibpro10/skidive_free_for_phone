package com.example.tools

import java.net.URI

class UrlValidator(private val clockMs: () -> Long = { System.currentTimeMillis() }) {
    private var lastUrl: String? = null
    private var lastOpenedMs: Long = 0L

    sealed class Outcome {
        data class Open(val normalizedUrl: String) : Outcome()
        data class Rejected(val message: String) : Outcome()
        data class Duplicate(val message: String) : Outcome()
    }

    fun validateAndTrack(raw: String): Outcome {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Outcome.Rejected("open_url needs a URL.")

        val lower = trimmed.lowercase()
        val hasScheme = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""").containsMatchIn(trimmed)
        val withScheme = if (hasScheme) trimmed else "https://$trimmed"
        val schemeLower = withScheme.substringBefore(':').lowercase()
        if (schemeLower != "http" && schemeLower != "https") {
            return Outcome.Rejected("Refused: only http and https addresses are allowed (got \"$schemeLower:\").")
        }

        val encoded = withScheme.replace(" ", "%20").replace("\"", "%22")
        val uri = try {
            URI(encoded)
        } catch (_: Exception) {
            return Outcome.Rejected("Invalid URL: $encoded")
        }
        if (uri.host.isNullOrBlank()) {
            return Outcome.Rejected("Invalid URL (missing host): $encoded")
        }

        val now = clockMs()
        if (lastUrl != null && lastUrl.equals(encoded, ignoreCase = true) && (now - lastOpenedMs) < DEDUPE_MS) {
            return Outcome.Duplicate("Already opened $encoded a moment ago: look at the newest frame.")
        }
        lastUrl = encoded
        lastOpenedMs = now
        return Outcome.Open(encoded)
    }

    companion object {
        const val DEDUPE_MS = 10_000L
    }
}

object CloseAppFormatter {
    fun closedSuccess(label: String): String = "Closed \"$label\"."

    fun stillInRecents(label: String): String =
        "\"$label\" was asked to close but is still in the recent apps: the app may show a question (save changes) or the recent apps look different. Look at the newest frame and do not say that it is closed."

    fun notFound(name: String, openApps: List<String>): String =
        "No app called \"$name\" is in the recent apps. Open apps: ${openApps.joinToString(", ").ifEmpty { "(none found)" }}."

    /** Verifies whether the app card is still present in recents node names. */
    fun isAppStillPresent(targetLabel: String, recentCardLabels: List<String>): Boolean {
        val target = com.example.data.TextMatcher.normalize(targetLabel)
        if (target.isEmpty()) return false
        return recentCardLabels.any { card ->
            val norm = com.example.data.TextMatcher.normalize(card)
            norm == target || norm.contains(target) || target.contains(norm)
        }
    }
}

object FixedToolHints {
    fun tapElementNotFound(name: String, closest: List<String>): String {
        val listPart = if (closest.isEmpty()) "Closest controls: (none visible)."
        else "Closest names: ${closest.joinToString(", ")}."
        return "No control named \"$name\" found. $listPart Do not stop here and never tell the user that you cannot tap: do it by touch now. Find \"$name\" on the newest frame and call phone_actions with a tap at its position on the 0–1000 grid and target \"$name\" (scroll, or open the menu that holds it, if it is not visible). The user never has to ask you to tap by position."
    }

    fun fillFormMissed(missedLabels: List<String>): String {
        val quoted = missedLabels.joinToString(", ") { "\"$it\"" }
        return " Not found by the accessibility API: $quoted. Fill them by touch now, without asking the user: tap into each field on the newest frame with phone_actions (target = its label), then type its value. Never tell the user that you cannot fill them in."
    }

    const val B7_LOW_TEXT =
        "\nThis screen shows little or no text to the accessibility API (games, pictures, maps, video and some apps do not). Read it from the frame instead, and act with phone_actions by position."
}
