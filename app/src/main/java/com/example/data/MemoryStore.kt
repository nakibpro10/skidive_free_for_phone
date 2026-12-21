package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MemoryFact(
    val text: String,
    val saved: String
)

data class Routine(
    val name: String,
    val goal: String,
    val steps: List<String>,
    val saved: String,
    val lastRun: String? = null
)

data class MemorySnapshot(
    val facts: List<MemoryFact> = emptyList(),
    val routines: List<Routine> = emptyList()
)

object SecretFilter {
    const val REFUSAL_MESSAGE =
        "Not saved: this looks like a password, a PIN, a code or a card number, and those are never written down."

    private val secretWords = setOf(
        "password", "passwords", "passcode", "passwort", "pin", "pins",
        "otp", "cvv", "cvc", "2fa", "পাসওয়ার্ড", "পিন"
    )

    private val secretPhrases = listOf(
        "pin code", "card number", "credit card", "debit card", "security code",
        "secret key", "api key", "private key", "recovery code", "backup code",
        "seed phrase", "one-time code", "verification code"
    )

    private val cardSequenceRegex = Regex("""\d(?:[\s-]*\d){13,}""")

    fun looksLikeSecret(raw: String): Boolean {
        val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        for (phrase in secretPhrases) {
            if (nfc.contains(phrase)) return true
        }
        val words = nfc.split(Regex("""[^\p{L}\p{M}\p{N}]+""")).filter { it.isNotEmpty() }
        for (w in words) {
            if (w in secretWords) return true
        }
        // Check 14+ digits in a row ignoring spaces and dashes
        if (cardSequenceRegex.containsMatchIn(nfc)) return true
        return false
    }
}

object TextMatcher {
    fun normalize(text: String): String {
        val nfc = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)
        return nfc.replace(Regex("""[^\p{L}\p{M}\p{N}\s]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    /** Returns rank score (lower is better), or null if not matching. */
    fun rankMatch(candidate: String, query: String): Int? {
        val c = normalize(candidate)
        val q = normalize(query)
        if (q.isEmpty() || c.isEmpty()) return null
        if (c == q) return 0
        if (c.startsWith(q)) return 1
        if (c.contains(q)) return 2
        val qWords = q.split(" ").filter { it.isNotEmpty() }
        if (qWords.isNotEmpty() && qWords.all { c.contains(it) }) return 3
        return null
    }
}

class MemoryStore(
    private val file: File?,
    private val nowProvider: () -> String = {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
    }
) {
    private val lock = Any()
    private val _snapshot = MutableStateFlow(MemorySnapshot())
    val snapshot: StateFlow<MemorySnapshot> = _snapshot.asStateFlow()

    init {
        loadFromDisk()
    }

    fun getSnapshot(): MemorySnapshot = _snapshot.value

    fun remember(fact: String): Pair<Boolean, String> = synchronized(lock) {
        val trimmed = fact.trim().take(MAX_FACT_CHARS)
        if (trimmed.isEmpty()) return false to "Nothing to remember."
        if (SecretFilter.looksLikeSecret(trimmed)) {
            return false to SecretFilter.REFUSAL_MESSAGE
        }
        val current = _snapshot.value.facts
        if (current.any { it.text.equals(trimmed, ignoreCase = true) }) {
            return true to "Already saved."
        }
        if (current.size >= MAX_FACTS) {
            return false to "Memory is full (50 facts): ask the user which fact to forget."
        }
        val updated = current + MemoryFact(text = trimmed, saved = nowProvider())
        _snapshot.value = _snapshot.value.copy(facts = updated)
        persistLocked()
        true to "Remembered: $trimmed"
    }

    fun forgetByIndex(oneBasedIndex: Int): Pair<Boolean, String> = synchronized(lock) {
        val current = _snapshot.value.facts
        val idx = oneBasedIndex - 1
        if (idx !in current.indices) {
            return false to "No fact at number $oneBasedIndex."
        }
        val removed = current[idx]
        _snapshot.value = _snapshot.value.copy(facts = current.filterIndexed { i, _ -> i != idx })
        persistLocked()
        true to "Forgot: ${removed.text}"
    }

    fun forgetByText(query: String): Pair<Boolean, String> = synchronized(lock) {
        val current = _snapshot.value.facts
        val matched = current
            .mapNotNull { fact -> TextMatcher.rankMatch(fact.text, query)?.let { fact to it } }
            .minByOrNull { it.second }?.first
            ?: return false to "No saved fact matched \"$query\"."
        _snapshot.value = _snapshot.value.copy(facts = current.filterNot { it === matched })
        persistLocked()
        true to "Forgot: ${matched.text}"
    }

    fun saveRoutine(name: String, goal: String, steps: List<String>): Pair<Boolean, String> =
        synchronized(lock) {
            val cleanName = name.trim()
            if (cleanName.isEmpty()) return false to "save_routine needs a name."
            val cleanSteps = steps.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_ROUTINE_STEPS)
            if (cleanSteps.isEmpty()) return false to "save_routine needs at least one step."
            if (SecretFilter.looksLikeSecret(cleanName) ||
                SecretFilter.looksLikeSecret(goal) ||
                cleanSteps.any { SecretFilter.looksLikeSecret(it) }
            ) {
                return false to SecretFilter.REFUSAL_MESSAGE
            }
            val current = _snapshot.value.routines
            val existingIdx = current.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
            val newRoutine = Routine(
                name = cleanName,
                goal = goal.trim().ifEmpty { cleanName },
                steps = cleanSteps,
                saved = nowProvider(),
                lastRun = if (existingIdx >= 0) current[existingIdx].lastRun else null
            )
            if (existingIdx < 0 && current.size >= MAX_ROUTINES) {
                return false to "Routine limit reached (30 routines): ask the user to delete one first."
            }
            val updated = if (existingIdx >= 0) {
                current.toMutableList().apply { this[existingIdx] = newRoutine }
            } else {
                current + newRoutine
            }
            _snapshot.value = _snapshot.value.copy(routines = updated)
            persistLocked()
            val verb = if (existingIdx >= 0) "Updated" else "Saved"
            true to "$verb routine \"$cleanName\" (${cleanSteps.size} steps)."
        }

    fun findAndMarkRoutineRun(nameQuery: String): Routine? = synchronized(lock) {
        val current = _snapshot.value.routines
        val idx = current
            .mapIndexedNotNull { i, r -> TextMatcher.rankMatch(r.name, nameQuery)?.let { i to it } }
            .minByOrNull { it.second }?.first ?: return null
        val updatedRoutine = current[idx].copy(lastRun = nowProvider())
        val updatedList = current.toMutableList().apply { this[idx] = updatedRoutine }
        _snapshot.value = _snapshot.value.copy(routines = updatedList)
        persistLocked()
        updatedRoutine
    }

    fun deleteRoutine(name: String): Boolean = synchronized(lock) {
        val current = _snapshot.value.routines
        val updated = current.filterNot { it.name.equals(name, ignoreCase = true) }
        if (updated.size == current.size) return false
        _snapshot.value = _snapshot.value.copy(routines = updated)
        persistLocked()
        true
    }

    fun buildMemoryCard(): String {
        val snap = _snapshot.value
        val parts = mutableListOf<String>()
        if (snap.facts.isNotEmpty()) {
            val sb = StringBuilder()
            sb.appendLine("What you know about the user (saved facts: use them without asking again; never read the list out)")
            snap.facts.forEachIndexed { idx, fact ->
                sb.appendLine("${idx + 1}. ${fact.text}")
            }
            parts.add(sb.toString().trimEnd())
        }
        if (snap.routines.isNotEmpty()) {
            val listText = snap.routines.joinToString(", ") {
                "\"${it.name}\" (${it.steps.size} steps)"
            }
            parts.add("Saved routines (start one with run_routine when the user asks for it): $listText")
        }
        return parts.joinToString("\n")
    }

    private fun loadFromDisk() {
        val target = file ?: return
        if (!target.exists()) return
        try {
            val root = JSONObject(target.readText(Charsets.UTF_8))
            val factsArr = root.optJSONArray("facts") ?: JSONArray()
            val facts = mutableListOf<MemoryFact>()
            for (i in 0 until factsArr.length()) {
                val obj = factsArr.optJSONObject(i) ?: continue
                val text = obj.optString("text").trim()
                if (text.isNotEmpty()) {
                    facts.add(MemoryFact(text = text, saved = obj.optString("saved")))
                }
            }
            val routinesArr = root.optJSONArray("routines") ?: JSONArray()
            val routines = mutableListOf<Routine>()
            for (i in 0 until routinesArr.length()) {
                val obj = routinesArr.optJSONObject(i) ?: continue
                val name = obj.optString("name").trim()
                val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
                val steps = mutableListOf<String>()
                for (j in 0 until stepsArr.length()) {
                    val s = stepsArr.optString(j).trim()
                    if (s.isNotEmpty()) steps.add(s)
                }
                if (name.isNotEmpty() && steps.isNotEmpty()) {
                    routines.add(
                        Routine(
                            name = name,
                            goal = obj.optString("goal").ifEmpty { name },
                            steps = steps,
                            saved = obj.optString("saved"),
                            lastRun = obj.optString("last_run").ifEmpty { null }
                        )
                    )
                }
            }
            _snapshot.value = MemorySnapshot(facts = facts, routines = routines)
        } catch (_: Exception) {
            _snapshot.value = MemorySnapshot()
        }
    }

    private fun persistLocked() {
        val target = file ?: return
        try {
            target.parentFile?.mkdirs()
            val root = JSONObject()
            val factsArr = JSONArray()
            _snapshot.value.facts.forEach { f ->
                factsArr.put(
                    JSONObject()
                        .put("text", f.text)
                        .put("saved", f.saved)
                )
            }
            val routinesArr = JSONArray()
            _snapshot.value.routines.forEach { r ->
                val stepsArr = JSONArray()
                r.steps.forEach { stepsArr.put(it) }
                routinesArr.put(
                    JSONObject()
                        .put("name", r.name)
                        .put("goal", r.goal)
                        .put("steps", stepsArr)
                        .put("saved", r.saved)
                        .put("last_run", r.lastRun.orEmpty())
                )
            }
            root.put("facts", factsArr)
            root.put("routines", routinesArr)
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(root.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Ignore write errors silently
        }
    }

    companion object {
        const val MAX_FACTS = 50
        const val MAX_FACT_CHARS = 300
        const val MAX_ROUTINES = 30
        const val MAX_ROUTINE_STEPS = 20
    }
}
