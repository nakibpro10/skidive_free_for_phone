package com.example.session

import com.example.data.AppSettings
import com.example.data.TextMatcher
import java.text.Normalizer
import java.util.Locale
import kotlin.math.min
import kotlin.math.pow

/** Part 11.4: Confirmation gates for closing apps, deleting, replacing files, and paying. */
class ConfirmationGate {
    private var refusedAtTurn: Int? = null
    private var refusedKey: String? = null

    fun reset() {
        refusedAtTurn = null
        refusedKey = null
    }

    /** Returns null if allowed, or B1 refusal message if waiting for user yes. */
    fun check(
        toolName: String,
        targetOrName: String?,
        fileWouldReplace: Boolean,
        settings: AppSettings,
        currentUserTurn: Int,
        lastUserMessage: String
    ): String? {
        val gateInfo = classifyGate(toolName, targetOrName, fileWouldReplace, settings) ?: return null
        val (key, refusal) = gateInfo

        val prevTurn = refusedAtTurn
        if (prevTurn != null && currentUserTurn > prevTurn && isAffirmative(lastUserMessage)) {
            // User agreed in a new turn -> consume agreement and allow!
            reset()
            return null
        }

        if (refusedAtTurn == null) {
            refusedAtTurn = currentUserTurn
            refusedKey = key
        }
        return refusal
    }

    private fun classifyGate(
        toolName: String,
        targetOrName: String?,
        fileWouldReplace: Boolean,
        settings: AppSettings
    ): Pair<String, String>? {
        return when (toolName) {
            "close_app" -> {
                if (!settings.askBeforeClosingApps) null
                else "close_app" to "Not done: closing an app can lose unsaved work. Say which app you are closing and ask the user for a clear yes; call this tool again after they clearly agreed."
            }
            "delete_path" -> {
                if (!settings.askBeforeDeletingOrPaying) null
                else "delete_path" to "Not done: deleting cannot be undone. Say what will be deleted and ask the user for a clear yes; call this tool again after they clearly agreed."
            }
            "write_text_file" -> {
                if (!settings.askBeforeDeletingOrPaying || !fileWouldReplace) null
                else "write_text_file" to "Not done: the file already exists and would be replaced. Say which file would be replaced and ask the user for a clear yes; call this tool again after they clearly agreed."
            }
            "phone_actions", "tap_element" -> {
                if (!settings.askBeforeDeletingOrPaying) null
                else {
                    val label = targetOrName?.trim().orEmpty()
                    if (label.isNotEmpty() && containsPayingWord(label)) {
                        "pay:$toolName" to "Not done: \"$label\" spends money. Say what will be paid or bought and ask the user for a clear yes; call $toolName again after they clearly agreed."
                    } else null
                }
            }
            else -> null
        }
    }

    companion object {
        private val payingWords = setOf(
            "pay", "payment", "purchase", "buy", "checkout", "donate", "transfer",
            "পেমেন্ট", "কিনুন", "পরিশোধ"
        )
        private val payingPhrases = listOf(
            "place order", "check out", "order now", "complete order", "confirm order",
            "send money", "অর্ডার করুন", "টাকা পাঠান"
        )
        private val affirmativeWords = setOf(
            "yes", "yep", "yeah", "yup", "ok", "okay", "sure", "proceed",
            "affirmative", "correct", "confirm", "ha", "ji", "haan", "hae",
            "হ্যাঁ", "হ্যা", "হাঁ", "জি", "জ্বি", "ঠিক"
        )
        private val affirmativePhrases = listOf(
            "go ahead", "go on", "do it", "do that", "that's right", "thats right",
            "yes please", "thik ache", "kore dao", "ঠিক আছে", "হ্যাঁ কর"
        )
        private val negationWords = setOf(
            "no", "not", "don't", "dont", "never", "stop", "cancel", "wait",
            "nope", "nah", "না", "নয়", "থামো", "na", "thamo"
        )

        fun containsPayingWord(raw: String): Boolean {
            val nfc = Normalizer.normalize(raw, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            if (payingPhrases.any { nfc.contains(it) }) return true
            val words = splitWords(nfc)
            return words.any { it in payingWords }
        }

        fun isAffirmative(rawMessage: String): Boolean {
            val nfc = Normalizer.normalize(rawMessage, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            if (nfc.isBlank()) return false
            val words = splitWords(nfc)
            // A negation anywhere wins!
            if (words.any { it in negationWords }) return false
            if (affirmativePhrases.any { nfc.contains(it) }) return true
            return words.any { it in affirmativeWords }
        }

        private fun splitWords(text: String): List<String> =
            text.split(Regex("""[^\p{L}\p{M}\p{N}']+""")).filter { it.isNotEmpty() }
    }
}

/** Part 11.3: Look before speaking hold/drop controller. */
class LookBeforeSpeakingController {
    private var heldForCurrentTurn = false
    private var heldText = StringBuilder()
    private var loggedHoldOnce = false
    private var heldAnyThisTurn = false

    fun shouldHold(
        lookBeforeSpeaking: Boolean,
        guideMode: Boolean,
        hasRunningNonDrawingJobThisTurn: Boolean
    ): Boolean {
        if (!lookBeforeSpeaking || guideMode) return false
        if (heldForCurrentTurn || hasRunningNonDrawingJobThisTurn) {
            heldForCurrentTurn = true
            return true
        }
        return false
    }

    /** Returns true if this is the first time hold activated (caller should log once). */
    fun recordHeldTranscript(chunk: String): Boolean {
        val first = !loggedHoldOnce
        loggedHoldOnce = true
        heldAnyThisTurn = true
        heldText.append(chunk)
        return first
    }

    fun recordHeldAudioOnly(): Boolean {
        val first = !loggedHoldOnce
        loggedHoldOnce = true
        heldAnyThisTurn = true
        return first
    }

    /** Returns the dropped text if anything was held. */
    fun endHoldAndConsumeDroppedText(): String? {
        val dropped = if (heldAnyThisTurn) heldText.toString().trim() else null
        heldForCurrentTurn = false
        loggedHoldOnce = false
        heldText = StringBuilder()
        return dropped
    }

    fun consumeSpokeTooEarlyFlagForLastJob(): Boolean {
        val flag = heldAnyThisTurn
        heldAnyThisTurn = false
        return flag
    }

    fun resetAll() {
        heldForCurrentTurn = false
        loggedHoldOnce = false
        heldAnyThisTurn = false
        heldText = StringBuilder()
    }

    companion object {
        const val B2_NOTE =
            "\n(Note from the app: you began to speak before this result came, so the user did not hear what you said. Look at this result and the newest frame first, then say only what they show. If the frame does not show the change yet, check again (wait_for, or look at the next frame) before you say it is done.)"
    }
}

/** Part 11.5: Long task state machine, B10 reminder, and B11 card. */
class TaskManager(private val clockMs: () -> Long) {
    var current: LongTaskState? = null
        private set

    fun startTask(goal: String, rawSteps: List<String>): String {
        val cleanGoal = goal.trim()
        val steps = rawSteps.map { it.trim() }.filter { it.isNotEmpty() }.take(20)
            .mapIndexed { idx, txt -> TaskStep(txt, if (idx == 0) StepState.NOW else StepState.TODO) }
        current = LongTaskState(
            goal = cleanGoal,
            steps = steps,
            status = TaskStatus.RUNNING,
            startedAtMs = clockMs(),
            secondsWorked = 0L
        )
        return "Long task started with ${steps.size} steps. Begin with step 1 now."
    }

    fun updateTask(
        completed: Int? = null,
        note: String? = null,
        addSteps: List<String>? = null,
        replaceSteps: List<String>? = null,
        skip: Int? = null,
        currentStep: Int? = null,
        pause: Boolean? = null,
        resume: Boolean? = null
    ): String {
        val task = current ?: return "No long task is currently open."
        val steps = task.steps.toMutableList()
        val notes = task.notes.toMutableList()
        var status = task.status
        var reason = task.statusReason

        if (completed != null && completed in 1..steps.size) {
            steps[completed - 1] = steps[completed - 1].copy(state = StepState.DONE)
            // Advance pointer to next TODO step if no other NOW exists
            if (steps.none { it.state == StepState.NOW }) {
                val nextIdx = steps.indexOfFirst { it.state == StepState.TODO }
                if (nextIdx >= 0) steps[nextIdx] = steps[nextIdx].copy(state = StepState.NOW)
            }
        }
        if (skip != null && skip in 1..steps.size) {
            steps[skip - 1] = steps[skip - 1].copy(state = StepState.SKIPPED)
            if (steps.none { it.state == StepState.NOW }) {
                val nextIdx = steps.indexOfFirst { it.state == StepState.TODO }
                if (nextIdx >= 0) steps[nextIdx] = steps[nextIdx].copy(state = StepState.NOW)
            }
        }
        if (currentStep != null && currentStep in 1..steps.size) {
            for (i in steps.indices) {
                if (steps[i].state == StepState.NOW) steps[i] = steps[i].copy(state = StepState.TODO)
            }
            steps[currentStep - 1] = steps[currentStep - 1].copy(state = StepState.NOW)
        }
        if (!replaceSteps.isNullOrEmpty()) {
            val doneOrSkipped = steps.filter { it.state == StepState.DONE || it.state == StepState.SKIPPED }
            val newTail = replaceSteps.map { it.trim() }.filter { it.isNotEmpty() }
                .take((20 - doneOrSkipped.size).coerceAtLeast(0))
                .mapIndexed { idx, txt -> TaskStep(txt, if (idx == 0) StepState.NOW else StepState.TODO) }
            steps.clear()
            steps.addAll(doneOrSkipped)
            steps.addAll(newTail)
        } else if (!addSteps.isNullOrEmpty()) {
            for (s in addSteps) {
                if (steps.size >= 20) break
                val clean = s.trim()
                if (clean.isNotEmpty()) steps.add(TaskStep(clean, StepState.TODO))
            }
        }
        if (!note.isNullOrBlank()) {
            notes.add(note.trim())
        }
        if (pause == true) {
            status = TaskStatus.PAUSED
            reason = "paused"
        } else if (resume == true && (status == TaskStatus.PAUSED || status == TaskStatus.WAITING)) {
            status = TaskStatus.RUNNING
            reason = ""
        }

        current = task.copy(steps = steps, notes = notes, status = status, statusReason = reason)
        return "Task updated."
    }

    fun askUser(question: String): String {
        val task = current ?: return "Asked the user."
        current = task.copy(status = TaskStatus.WAITING, statusReason = question.trim())
        return "Task paused while waiting for the user's answer."
    }

    fun onNewUserTurn() {
        val task = current ?: return
        if (task.status == TaskStatus.WAITING) {
            current = task.copy(status = TaskStatus.RUNNING, statusReason = "")
        }
    }

    fun pause(reason: String) {
        val task = current ?: return
        if (task.status == TaskStatus.RUNNING || task.status == TaskStatus.WAITING) {
            current = task.copy(status = TaskStatus.PAUSED, statusReason = reason)
        }
    }

    fun resume() {
        val task = current ?: return
        if (task.status == TaskStatus.PAUSED || task.status == TaskStatus.WAITING) {
            current = task.copy(status = TaskStatus.RUNNING, statusReason = "")
        }
    }

    fun clear() {
        current = null
    }

    fun tickWorkedSeconds(deltaSeconds: Long, watchActive: Boolean) {
        val task = current ?: return
        if (task.status == TaskStatus.RUNNING && !watchActive && deltaSeconds > 0) {
            current = task.copy(secondsWorked = task.secondsWorked + deltaSeconds)
        }
    }

    /** Returns Pair(finished, message). Refuses if steps are open and success == true. */
    fun finishTask(success: Boolean, summary: String): Pair<Boolean, String> {
        val task = current ?: return false to "No long task is currently open."
        val openSteps = task.steps.mapIndexedNotNull { idx, step ->
            if (step.state == StepState.TODO || step.state == StepState.NOW) "${idx + 1}. ${step.text}" else null
        }
        if (success && openSteps.isNotEmpty()) {
            return false to "Not finished yet: these steps are still open: ${openSteps.joinToString("; ")}. Complete or skip them first."
        }
        current = task.copy(
            status = if (success) TaskStatus.DONE else TaskStatus.FAILED,
            statusReason = "",
            summary = summary.trim()
        )
        return true to if (success) "Task completed and report saved." else "Task ended as could not finish and report saved."
    }

    fun attachReport(report: com.example.data.TaskReportItem) {
        current = current?.copy(savedReport = report)
    }

    fun isOpen(): Boolean {
        val st = current?.status
        return st == TaskStatus.RUNNING || st == TaskStatus.WAITING || st == TaskStatus.PAUSED
    }

    fun buildTaskCard(): String {
        val task = current ?: return ""
        if (!isOpen()) return ""
        val sb = StringBuilder()
        sb.appendLine("Current long task (kept by the app, so it is never forgotten)")
        sb.appendLine("Goal: ${task.goal}")
        val statusText = when (task.status) {
            TaskStatus.RUNNING -> {
                val nowIdx = task.steps.indexOfFirst { it.state == StepState.NOW }
                if (nowIdx >= 0) "working, step ${nowIdx + 1} of ${task.steps.size}: ${task.steps[nowIdx].text}"
                else "working"
            }
            TaskStatus.WAITING -> "waiting for the user's answer to \"${task.statusReason}\". Do nothing for this task until they answer."
            TaskStatus.PAUSED -> "paused (${task.statusReason}). Do nothing for this task until the user says to go on; then call update_task with resume = true."
            else -> ""
        }
        sb.appendLine("Status: $statusText")
        sb.appendLine("Steps:")
        task.steps.forEachIndexed { idx, s ->
            sb.appendLine("${idx + 1}. [${s.state.tag}] ${s.text}")
        }
        if (task.notes.isNotEmpty()) {
            sb.appendLine("Notes you saved:")
            task.notes.forEach { sb.appendLine("- $it") }
        }
        return sb.toString().trimEnd()
    }

    fun buildReminderText(nudgeNumber: Int): String {
        val task = current ?: return ""
        val shortGoal = task.goal.take(120)
        val nowIdx = task.steps.indexOfFirst { it.state == StepState.NOW }
        val progress = if (nowIdx >= 0) "step ${nowIdx + 1} of ${task.steps.size}" else "${task.steps.count { it.state == StepState.DONE }} of ${task.steps.size} done"
        var msg = "Reminder from the app, not from the user: the long task \"$shortGoal\" is not finished ($progress). Look at the newest frame and continue with the next action now, without speaking. If this step is done, call update_task; if every step is done, call finish_task; if you cannot go on without the user, call ask_user."
        if (nudgeNumber >= 2) {
            msg += " If something blocks you, try another way (back, scrolling, read_screen_text, another page) or re-plan with update_task replace_steps."
        }
        return msg
    }

    fun autopilotDelayMs(nudges: Int, thinkingIsMinimal: Boolean, assistantRecentlySpoke: Boolean): Long {
        val base = if (thinkingIsMinimal) 2500L else 8000L
        val backoff = base * 2.0.pow(min(nudges, 2)).toLong()
        return if (assistantRecentlySpoke) maxOf(backoff, 9000L) else backoff
    }
}

sealed class WatchTickAction {
    data object None : WatchTickAction()
    data class TimedOut(val minutes: Int, val endedPrompt: String) : WatchTickAction()
    data class Wake(val promptText: String, val isFollowUp: Boolean) : WatchTickAction()
}

/** Part 11.7: Watch mode state machine (pure JVM testable with fake clock). */
class WatchController(private val clockMs: () -> Long) {
    var state: WatchState? = null
        private set

    private var baseline: IntArray? = null
    private var changedAt: Long? = null
    private var lastChange: Long = 0L
    private var lastWake: Long? = null
    private var gapMs: Long = INITIAL_GAP_MS
    private var idleWakes: Int = 0
    private var awake: Boolean = false
    private var answered: Boolean = false
    private var actedSinceWake: Boolean = false
    private var followUp: Boolean = false

    fun start(
        goal: String,
        lookFor: String,
        appPackage: String?,
        appLabel: String?,
        limitMinutes: Int
    ): Pair<Boolean, String> {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) {
            return false to "watch_screen needs goal: what to do whenever something new appears, for example \"answer every new question from Rahim and send the answer\"."
        }
        val replaced = state != null
        val clampedMin = limitMinutes.coerceIn(1, 480)
        state = WatchState(
            goal = cleanGoal,
            lookFor = lookFor.trim(),
            appPackage = appPackage,
            appLabel = appLabel,
            startedAtMs = clockMs(),
            limitMinutes = clampedMin
        )
        baseline = null
        changedAt = null
        lastWake = null
        gapMs = INITIAL_GAP_MS
        idleWakes = 0
        awake = false
        answered = false
        actedSinceWake = false
        followUp = false

        val place = placeLabel(state!!)
        val rep = if (replaced) ", this replaces the earlier watch" else ""
        return true to "Watching $place for up to $clampedMin minutes$rep. Whenever it changes, the app sends you a message: then look at the newest frame and act on anything new by yourself. Keep that app in front. Now tell the user in one short sentence that you are watching, then wait without speaking."
    }

    fun stop(): Pair<Boolean, String> {
        val old = state ?: return true to "Nothing was being watched."
        clearInternal()
        return true to "Stopped watching the screen."
    }

    fun buildEndedPrompt(why: String): String {
        val s = state ?: return ""
        return "Message from the app, not from the user: watching the screen for your standing job (${s.goal}) has ended: $why. Do not act on new things any more; tell the user in one short sentence only if they need to know."
    }

    fun forceEnd() {
        clearInternal()
    }

    private fun clearInternal() {
        state = null
        baseline = null
        changedAt = null
        lastWake = null
        awake = false
        followUp = false
    }

    fun hasBaseline(): Boolean = baseline != null

    fun setBaseline(pixels: IntArray?) {
        baseline = pixels
        changedAt = null
    }

    fun getBaseline(): IntArray? = baseline

    fun setPausedNotInFront(paused: Boolean) {
        val cur = state ?: return
        if (cur.pausedNotInFront != paused) {
            state = cur.copy(pausedNotInFront = paused)
        }
    }

    fun onFrameCompared(changedFraction: Double) {
        if (state == null || baseline == null) return
        val now = clockMs()
        if (changedFraction >= com.example.screen.FrameDiff.WATCH_CHANGE_FRACTION) {
            if (changedAt == null) changedAt = now
            lastChange = now
        } else {
            changedAt = null
            lastChange = 0L
        }
    }

    fun onToolCall(toolName: String) {
        if (awake) {
            answered = true
            if (toolName != "watch_screen") {
                actedSinceWake = true
            }
        }
    }

    fun onTurnComplete() {
        if (awake) {
            answered = true
        }
    }

    fun tick(
        connected: Boolean,
        reconnecting: Boolean,
        hasHeldSpeech: Boolean,
        isSpeaking: Boolean,
        hasJobs: Boolean,
        hasZoomQuestion: Boolean,
        userTalking: Boolean,
        hasUnsentUserWords: Boolean,
        lastActivityMs: Long,
        lastAssistantStoppedMs: Long,
        newestPixelsProvider: () -> IntArray?
    ): WatchTickAction {
        val s = state ?: return WatchTickAction.None
        val now = clockMs()

        // 1. Time limit
        val elapsedMin = (now - s.startedAtMs) / 60_000L
        if (elapsedMin >= s.limitMinutes) {
            val prompt = buildEndedPrompt("the ${s.limitMinutes}-minute time limit was reached")
            val lim = s.limitMinutes
            clearInternal()
            return WatchTickAction.TimedOut(lim, prompt)
        }

        // 2. Jobs running or zoom question pending
        if (hasJobs || hasZoomQuestion) {
            baseline = null
            changedAt = null
            return WatchTickAction.None
        }

        // 3. Quiet check
        val quiet = connected && !reconnecting && !hasHeldSpeech &&
            !isSpeaking && !hasJobs && !hasZoomQuestion && !userTalking &&
            !hasUnsentUserWords &&
            (now - lastActivityMs >= 1500L) &&
            (now - lastAssistantStoppedMs >= 1500L)
        if (!quiet) return WatchTickAction.None

        // 4. Wake-up completion
        val lw = lastWake
        if (awake && (answered || (lw != null && now - lw >= 8000L))) {
            awake = false
            if (actedSinceWake) {
                state = s.copy(acted = s.acted + 1)
                idleWakes = 0
                gapMs = INITIAL_GAP_MS
                followUp = true
            } else if (!followUp) {
                idleWakes++
                if (idleWakes >= 3) {
                    gapMs = minOf(gapMs * 2, MAX_GAP_MS)
                }
            } else {
                followUp = false
            }
        }

        // 5. Still awake
        if (awake) return WatchTickAction.None

        // 6. No baseline
        if (baseline == null) {
            baseline = newestPixelsProvider()
            changedAt = null
            return WatchTickAction.None
        }

        // 7. Follow-up vs settled & spaced change
        val isFollowUp = followUp
        if (!isFollowUp) {
            val ca = changedAt ?: return WatchTickAction.None
            val settled = (now - ca >= 1200L && now - lastChange >= 800L) || (now - ca >= 6000L)
            val spaced = lw == null || (now - lw >= gapMs)
            if (!settled || !spaced) return WatchTickAction.None
        } else {
            followUp = false
        }

        // 8. Wake the model
        val updated = state!!
        state = updated.copy(wakes = updated.wakes + 1)
        awake = true
        answered = false
        actedSinceWake = false
        lastWake = now
        changedAt = null
        baseline = newestPixelsProvider()

        val prompt = buildWakePrompt(updated, isFollowUp)
        return WatchTickAction.Wake(prompt, isFollowUp)
    }

    fun buildWatchCard(): String {
        val s = state ?: return ""
        val place = placeLabel(s)
        val lookPart = if (s.lookFor.isNotBlank()) " What counts as new: ${s.lookFor}." else ""
        return "Standing job (watch_screen is on)\nYou are watching $place for this job: ${s.goal}.$lookPart When the app tells you that the screen changed, look at the newest frame and act on anything new by yourself, without asking or waiting for the user and without talking about the watching. Call watch_screen with stop = true when the user says to stop.\n"
    }

    private fun buildWakePrompt(s: WatchState, isFollowUp: Boolean): String {
        val lookPart = if (s.lookFor.isNotBlank()) " (${s.lookFor})" else ""
        return if (isFollowUp) {
            "Message from the app, not from the user: you finished acting for your standing job (${s.goal}). Look at the newest frame once more: if something new for it$lookPart came in while you worked, handle it now by yourself; if not, do nothing and say nothing."
        } else {
            "Message from the app, not from the user: ${placeLabel(s)} changed while you watch it for your standing job: ${s.goal}. Look at the newest frame now. If there is something new for this job$lookPart, do it straight away by yourself (for example read the new message, type the answer and send it), without asking the user and without waiting for them. If nothing new needs doing, do nothing and say nothing. Never talk about the watching itself."
        }
    }

    private fun placeLabel(s: WatchState): String {
        return if (s.appPackage == null) "the screen"
        else "the app \"${s.appLabel ?: s.appPackage}\""
    }

    companion object {
        const val INITIAL_GAP_MS = 4000L
        const val MAX_GAP_MS = 60_000L

        fun isWholeScreenRequest(appArg: String?): Boolean {
            if (appArg == null) return false
            val norm = TextMatcher.normalize(appArg)
            return norm == "screen" || norm == "whole screen"
        }
    }
}
