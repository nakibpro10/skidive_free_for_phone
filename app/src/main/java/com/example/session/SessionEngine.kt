package com.example.session

import android.content.Context
import android.content.Intent
import com.example.access.AccessibilityHolder
import com.example.access.BubbleRingState
import com.example.audio.AudioEngine
import com.example.data.AppSettings
import com.example.data.FileToolsManager
import com.example.data.FrameDetailMode
import com.example.data.MemoryStore
import com.example.data.ReportStore
import com.example.data.SessionLogger
import com.example.data.SettingsRepository
import com.example.data.ThinkingLevel
import com.example.live.GeminiLiveClient
import com.example.live.IncomingToolCall
import com.example.live.LiveProtocol
import com.example.live.LiveSocketListener
import com.example.live.ModelCapabilities
import com.example.live.ServerEvent
import com.example.live.SystemInstructionBuilder
import com.example.live.ToolDeclarations
import com.example.screen.FrameDiff
import com.example.screen.FrameEncoder
import com.example.screen.GridPoint
import com.example.screen.IntRect
import com.example.tools.AndroidToolExecutor
import com.example.tools.ToolExecutionResult
import com.example.tools.UrlValidator
import com.example.tools.ZoomAnswer
import com.example.tools.ZoomQuestionBridge
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object SessionStateHolder {
    private val _uiState = MutableStateFlow(SessionUiState())
    val uiState: StateFlow<SessionUiState> = _uiState.asStateFlow()

    @Volatile
    var activeEngine: SessionEngine? = null

    fun update(transform: (SessionUiState) -> SessionUiState) {
        _uiState.update(transform)
    }
}

class SessionEngine(
    private val context: Context,
    private val settingsRepo: SettingsRepository,
    val memoryStore: MemoryStore,
    private val reportStore: ReportStore,
    val logger: SessionLogger,
    private val onRequestOpenApp: () -> Unit,
    private val onSessionStopped: () -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val liveClient = GeminiLiveClient()
    private val audioEngine = AudioEngine(context)
    private val fileTools = FileToolsManager(context)
    private val urlValidator = UrlValidator()

    private val confirmationGate = ConfirmationGate()
    private val lookBeforeSpeaking = LookBeforeSpeakingController()
    private val taskManager = TaskManager { System.currentTimeMillis() }
    private val watchController = WatchController { System.currentTimeMillis() }

    @Volatile
    private var settings: AppSettings = AppSettings()

    @Volatile
    private var caps: ModelCapabilities = ModelCapabilities.forModel(AppSettings.DEFAULT_MODEL)

    private val sessionActive = AtomicBoolean(false)
    private val userEnding = AtomicBoolean(false)
    private val setupReady = AtomicBoolean(false)
    private val reconnecting = AtomicBoolean(false)
    private val disableLightFrames = AtomicBoolean(false)

    private val connectionEpoch = AtomicInteger(0)
    private val chatIdGen = AtomicLong(1L)
    private val zoomQuestionCounter = AtomicInteger(0)

    private var resumptionHandle: String? = null
    private var reconnectAttempt = 0
    private var lastFrameWidth = 576
    private var lastFrameHeight = 1280
    private var lastFrameSentAtMs = 0L
    private var lastSentPixels: IntArray? = null
    private var lastSentW = 0
    private var lastSentH = 0
    private var lastFrameWasLight = false
    private var newestPixels: IntArray? = null
    private var lastActivityMs = 0L
    private var lastAssistantStoppedMs = 0L
    private var lastUserTranscriptAtMs = 0L
    private var lastAssistantTranscriptAtMs = 0L
    private var userTurnCounter = 0
    private var lastUserMessage = ""
    private var lastUserSpokeAtMs = 0L
    private var userTalkingNow = false
    private var nudges = 0
    private var lastNudgeAtMs = 0L
    private var lastSentInstruction = ""
    private var instructionDebounceJob: Job? = null
    private var lastWorkedTickMs = 0L

    private var pendingZoomId: Int? = null
    private var pendingZoomDeferred: CompletableDeferred<ZoomAnswer>? = null
    private val cancelledCallIds = HashSet<String>()
    private val activeJobCallIds = HashSet<String>()
    private var currentJobJob: Job? = null
    private val jobQueue = Channel<QueuedJob>(Channel.UNLIMITED)

    private var frameLoopJob: Job? = null
    private var engineTickJob: Job? = null
    private var jobWorkerJob: Job? = null
    private var settingsWatchJob: Job? = null
    private var audioMetersJob: Job? = null

    private data class QueuedJob(val call: IncomingToolCall, val epoch: Int, val turn: Int)

    private val zoomBridge = object : ZoomQuestionBridge {
        override suspend fun askZoomQuestion(
            promptBuilder: (Int) -> String,
            cropRect: IntRect,
            zoomBase64Jpeg: String
        ): ZoomAnswer {
            val qNum = zoomQuestionCounter.incrementAndGet()
            val deferred = CompletableDeferred<ZoomAnswer>()
            pendingZoomId = qNum
            pendingZoomDeferred = deferred
            val msg = LiveProtocol.buildZoomPictureTurn(promptBuilder(qNum), zoomBase64Jpeg)
            liveClient.send(msg)
            logger.log("zoom question #$qNum sent")
            val result = withTimeoutOrNull(20_000L) { deferred.await() }
                ?: ZoomAnswer(found = false, timedOut = true)
            if (pendingZoomId == qNum) {
                pendingZoomId = null
                pendingZoomDeferred = null
            }
            return result
        }
    }

    private val toolExecutor = AndroidToolExecutor(
        context = context,
        fileTools = fileTools,
        urlValidator = urlValidator,
        settingsProvider = { settings },
        zoomBridge = zoomBridge,
        isCancelled = { currentJobJob?.isActive == false }
    )

    fun startSession() {
        if (sessionActive.getAndSet(true)) return
        SessionStateHolder.activeEngine = this
        userEnding.set(false)
        setupReady.set(false)
        disableLightFrames.set(false)
        resumptionHandle = null
        reconnectAttempt = 0
        nudges = 0
        lastActivityMs = System.currentTimeMillis()
        lastWorkedTickMs = System.currentTimeMillis()
        logger.markSessionStart()

        scope.launch {
            settings = settingsRepo.getCurrentSettings()
            caps = ModelCapabilities.forModel(settings.effectiveModel)
            if (settings.apiKey.isBlank()) {
                addNotice("Enter your Gemini API key in Settings first.", NoticeKind.ERROR)
                endSession()
                return@launch
            }

            SessionStateHolder.update {
                it.copy(
                    status = ConnectionStatus.CONNECTING,
                    sessionRunning = true,
                    muted = false,
                    lastError = null
                )
            }

            wireAccessibilityCallbacks()
            if (settings.showFloatingBubble) {
                AccessibilityHolder.instance?.bubbleOverlay?.show(
                    settings.bubbleXFraction,
                    settings.bubbleYFraction,
                    keepScreenOn = false
                )
            }

            observeSettingsChanges()
            observeAudioLevels()
            startJobWorker()
            startFrameLoop()
            startEngineTickLoop()

            // Go to home screen when session starts (setting ON)
            if (settings.goHomeOnStart) {
                val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(homeIntent) }
            }

            audioEngine.start(
                settings = settings,
                onChunk = { b64 ->
                    if (setupReady.get() && !audioEngine.isMuted()) {
                        liveClient.send(LiveProtocol.buildAudioChunk(b64))
                    }
                },
                onSilenceWarning = {
                    addNotice(AppNotices.SILENCE_WARNING, NoticeKind.WARNING)
                },
                onLocalSpeechJump = {
                    if (setupReady.get() && settings.frameDetailMode == FrameDetailMode.AUTO) {
                        scope.launch { captureAndSendFrame(force = true, forceSharp = true) }
                    }
                }
            )

            connectWebSocket(isReconnect = false)
        }
    }

    private fun wireAccessibilityCallbacks() {
        val svc = AccessibilityHolder.instance ?: return
        svc.onUserTouchTakeover = {
            if (settings.stopOnUserTouch && sessionActive.get()) {
                scope.launch {
                    stopAll(fromUserTouch = true)
                }
            }
        }
        svc.onBubbleStop = { scope.launch { stopAll(fromUserTouch = false) } }
        svc.onBubbleMute = { toggleMute() }
        svc.onBubbleOpenApp = { onRequestOpenApp() }
        svc.onBubblePositionSaved = { x, y ->
            scope.launch { settingsRepo.saveBubblePosition(x, y) }
        }
    }

    private fun observeSettingsChanges() {
        settingsWatchJob?.cancel()
        settingsWatchJob = scope.launch {
            settingsRepo.settingsFlow.collect { updated ->
                settings = updated
                caps = ModelCapabilities.forModel(updated.effectiveModel)
                scheduleContextUpdate()
                updateBubbleVisuals()
            }
        }
    }

    private fun observeAudioLevels() {
        audioMetersJob?.cancel()
        audioMetersJob = scope.launch {
            launch {
                audioEngine.micLevel.collect { lvl ->
                    SessionStateHolder.update { it.copy(micLevel = lvl) }
                }
            }
            launch {
                audioEngine.assistantLevel.collect { lvl ->
                    SessionStateHolder.update { it.copy(assistantLevel = lvl) }
                }
            }
            launch {
                audioEngine.isSpeaking.collect { spk ->
                    SessionStateHolder.update { it.copy(assistantSpeaking = spk) }
                    updateBubbleVisuals()
                }
            }
        }
    }

    private fun connectWebSocket(isReconnect: Boolean) {
        val epoch = connectionEpoch.incrementAndGet()
        setupReady.set(false)
        reconnecting.set(isReconnect)
        SessionStateHolder.update {
            it.copy(status = if (isReconnect) ConnectionStatus.RECONNECTING else ConnectionStatus.CONNECTING)
        }
        if (isReconnect) {
            addNotice(AppNotices.RECONNECTING, NoticeKind.INFO)
        }
        logger.log("ws connecting (epoch=$epoch, reconnect=$isReconnect, model=${settings.effectiveModel})")

        val setupTimeoutJob = scope.launch {
            delay(15_000L)
            if (sessionActive.get() && epoch == connectionEpoch.get() && !setupReady.get()) {
                logger.log("ws setup timeout")
                addNotice(AppNotices.TIMEOUT, NoticeKind.ERROR)
                if (!isReconnect) {
                    endSession()
                } else {
                    liveClient.disconnect(1001, "timeout")
                }
            }
        }

        liveClient.connect(settings.apiKey, object : LiveSocketListener {
            override fun onOpen() {
                if (epoch != connectionEpoch.get()) return
                val instruction = buildCurrentInstruction()
                lastSentInstruction = instruction
                val setupJson = LiveProtocol.buildSetupMessage(
                    settings = settings,
                    systemInstruction = instruction,
                    resumptionHandle = resumptionHandle
                ).toString()
                logger.log("setup sent: model=${settings.effectiveModel}, thinking=${settings.thinkingLevel.name}, quiet=${settings.quietMode}")
                liveClient.send(setupJson)
            }

            override fun onMessage(events: List<ServerEvent>, rawText: String) {
                if (epoch != connectionEpoch.get()) return
                for (event in events) {
                    handleServerEvent(event, epoch, setupTimeoutJob)
                }
            }

            override fun onClosed(code: Int, reason: String) {
                setupTimeoutJob.cancel()
                if (epoch != connectionEpoch.get()) return
                logger.log("ws closed code=$code reason=$reason")
                if (userEnding.get()) return

                if (reason.contains("mediaResolution", ignoreCase = true) && !disableLightFrames.get()) {
                    disableLightFrames.set(true)
                    logger.log("light frames disabled after server refusal")
                    scheduleReconnect()
                    return
                }
                if (LiveProtocol.isApiKeyError(reason)) {
                    addNotice(reason.ifBlank { "API key not valid." }, NoticeKind.ERROR)
                    endSession()
                    return
                }
                scheduleReconnect()
            }

            override fun onFailure(error: Throwable, responseMessage: String?) {
                setupTimeoutJob.cancel()
                if (epoch != connectionEpoch.get()) return
                val msg = responseMessage ?: error.message ?: "Network error"
                logger.log("ws failure: $msg")
                if (userEnding.get()) return
                if (LiveProtocol.isApiKeyError(msg)) {
                    addNotice(msg, NoticeKind.ERROR)
                    endSession()
                    return
                }
                scheduleReconnect()
            }
        })
    }

    private fun scheduleReconnect() {
        if (userEnding.get() || !sessionActive.get()) return
        val delays = listOf(1000L, 2000L, 4000L, 8000L)
        if (reconnectAttempt >= delays.size) {
            addNotice("Could not reconnect to Gemini after 4 attempts.", NoticeKind.ERROR)
            endSession()
            return
        }
        val waitMs = delays[reconnectAttempt++]
        setupReady.set(false)
        reconnecting.set(true)
        SessionStateHolder.update { it.copy(status = ConnectionStatus.RECONNECTING) }
        lookBeforeSpeaking.endHoldAndConsumeDroppedText()?.let {
            logger.log("held-back speech dropped (reconnecting): \"$it\"")
        }
        scope.launch {
            delay(waitMs)
            if (sessionActive.get() && !userEnding.get()) {
                connectWebSocket(isReconnect = true)
            }
        }
    }

    private fun handleServerEvent(event: ServerEvent, epoch: Int, setupTimeoutJob: Job) {
        when (event) {
            is ServerEvent.SetupComplete -> {
                setupTimeoutJob.cancel()
                setupReady.set(true)
                reconnecting.set(false)
                reconnectAttempt = 0
                SessionStateHolder.update { it.copy(status = ConnectionStatus.LIVE) }
                if (epoch == 1) {
                    addNotice(AppNotices.CONNECTED, NoticeKind.INFO)
                }
                logger.log("setupComplete (epoch=$epoch)")
                scope.launch { captureAndSendFrame(force = true, forceSharp = true) }
            }
            is ServerEvent.AudioChunk -> {
                val held = lookBeforeSpeaking.shouldHold(
                    settings.lookBeforeSpeaking,
                    settings.guideMode,
                    activeJobCallIds.isNotEmpty()
                )
                if (held) {
                    if (lookBeforeSpeaking.recordHeldAudioOnly()) {
                        logger.log("speech held back: the assistant began to speak before its action had finished")
                    }
                } else {
                    lastActivityMs = System.currentTimeMillis()
                    audioEngine.playPcm24k(event.base64Pcm)
                }
            }
            is ServerEvent.ModelText -> {
                val held = lookBeforeSpeaking.shouldHold(
                    settings.lookBeforeSpeaking,
                    settings.guideMode,
                    activeJobCallIds.isNotEmpty()
                )
                if (held) {
                    if (lookBeforeSpeaking.recordHeldTranscript(event.text)) {
                        logger.log("speech held back: the assistant began to speak before its action had finished")
                    }
                } else {
                    appendAssistantText(event.text)
                }
            }
            is ServerEvent.OutputTranscription -> {
                val held = lookBeforeSpeaking.shouldHold(
                    settings.lookBeforeSpeaking,
                    settings.guideMode,
                    activeJobCallIds.isNotEmpty()
                )
                if (held) {
                    if (lookBeforeSpeaking.recordHeldTranscript(event.text)) {
                        logger.log("speech held back: the assistant began to speak before its action had finished")
                    }
                } else {
                    appendAssistantText(event.text)
                }
            }
            is ServerEvent.InputTranscription -> {
                val now = System.currentTimeMillis()
                lastActivityMs = now
                lastUserSpokeAtMs = now
                val isNewTurn = now - lastUserTranscriptAtMs > 1500L
                if (isNewTurn) {
                    userTurnCounter++
                    lastUserMessage = event.text
                    nudges = 0
                    lookBeforeSpeaking.endHoldAndConsumeDroppedText()?.let {
                        logger.log("held-back speech dropped (new user turn): \"$it\"")
                    }
                    taskManager.onNewUserTurn()
                    publishTaskState()
                } else {
                    lastUserMessage += event.text
                }
                appendUserText(event.text)
                lastUserTranscriptAtMs = now
            }
            is ServerEvent.Interrupted -> {
                audioEngine.flushPlayback()
                lastAssistantStoppedMs = System.currentTimeMillis()
                lookBeforeSpeaking.endHoldAndConsumeDroppedText()?.let {
                    logger.log("held-back speech dropped (interrupted): \"$it\"")
                }
            }
            is ServerEvent.TurnComplete -> {
                audioEngine.markTurnEnded()
                lastAssistantStoppedMs = System.currentTimeMillis()
                watchController.onTurnComplete()
                lookBeforeSpeaking.endHoldAndConsumeDroppedText()?.let {
                    logger.log("held-back speech dropped (turnComplete): \"$it\"")
                }
            }
            is ServerEvent.ToolCalls -> {
                lastActivityMs = System.currentTimeMillis()
                nudges = 0
                for (call in event.calls) {
                    handleIncomingToolCall(call, epoch)
                }
            }
            is ServerEvent.ToolCallCancellation -> {
                synchronized(cancelledCallIds) {
                    cancelledCallIds.addAll(event.ids)
                }
                if (activeJobCallIds.any { it in event.ids }) {
                    currentJobJob?.cancel()
                }
            }
            is ServerEvent.SessionResumption -> {
                if (event.resumable && !event.newHandle.isNullOrBlank()) {
                    resumptionHandle = event.newHandle
                }
            }
            is ServerEvent.GoAway -> {
                logger.log("goAway received (${event.timeLeft})")
                scheduleReconnect()
            }
            is ServerEvent.UsageMetadata -> {
                logger.log("usage tokens: ${event.totalTokenCount}")
            }
            is ServerEvent.VoiceActivity -> {
                if (event.type == "ACTIVITY_START") {
                    userTalkingNow = true
                    lastUserSpokeAtMs = System.currentTimeMillis()
                    lastActivityMs = lastUserSpokeAtMs
                    scope.launch { captureAndSendFrame(force = true, forceSharp = true) }
                } else if (event.type == "ACTIVITY_END") {
                    userTalkingNow = false
                }
            }
            is ServerEvent.Error -> {
                logger.log("server error: ${event.message}")
                addNotice(event.message, NoticeKind.ERROR)
                if (LiveProtocol.isApiKeyError(event.message)) {
                    endSession()
                }
            }
        }
    }

    private fun handleIncomingToolCall(call: IncomingToolCall, epoch: Int) {
        logger.logToolCall(call.name, call.args.toString())
        watchController.onToolCall(call.name)

        // Check immediate tools first (Part 10.1)
        if (call.name in ToolDeclarations.IMMEDIATE_TOOLS) {
            val start = System.currentTimeMillis()
            val (ok, result) = executeImmediateTool(call)
            val dur = System.currentTimeMillis() - start
            recordToolCard(call.name, ok, dur, call.args, result)
            logger.logToolResult(call.name, ok, dur, result)
            sendToolResponse(call.id, call.name, result, epoch)
            return
        }

        // Confirmation gates (Part 11.4)
        val gateRefusal = checkConfirmationGate(call)
        if (gateRefusal != null) {
            recordToolCard(call.name, false, 0L, call.args, gateRefusal)
            logger.logToolResult(call.name, false, 0L, gateRefusal)
            sendToolResponse(call.id, call.name, gateRefusal, epoch)
            return
        }

        // Enqueue background job
        if (call.name !in ToolDeclarations.DRAWING_TOOLS) {
            activeJobCallIds.add(call.id)
        }
        jobQueue.trySend(QueuedJob(call, epoch, userTurnCounter))
        updateBubbleVisuals()
    }

    private fun checkConfirmationGate(call: IncomingToolCall): String? {
        return when (call.name) {
            "close_app", "delete_path" -> confirmationGate.check(
                call.name, null, false, settings, userTurnCounter, lastUserMessage
            )
            "write_text_file" -> {
                val replace = toolExecutor.fileWouldReplace(
                    call.args.optString("path"),
                    call.args.optBoolean("append", false)
                )
                confirmationGate.check(call.name, null, replace, settings, userTurnCounter, lastUserMessage)
            }
            "tap_element" -> confirmationGate.check(
                call.name, call.args.optString("name"), false, settings, userTurnCounter, lastUserMessage
            )
            "phone_actions" -> {
                val actions = call.args.optJSONArray("actions") ?: return null
                for (i in 0 until actions.length()) {
                    val target = actions.optJSONObject(i)?.optString("target")
                    val ref = confirmationGate.check("phone_actions", target, false, settings, userTurnCounter, lastUserMessage)
                    if (ref != null) return ref
                }
                null
            }
            else -> null
        }
    }

    private fun executeImmediateTool(call: IncomingToolCall): Pair<Boolean, String> {
        val a = call.args
        return when (call.name) {
            "correct_point" -> {
                val expected = pendingZoomId
                val q = if (a.has("question")) a.optInt("question") else expected
                if (expected == null) {
                    false to "No zoomed picture is waiting for an answer right now."
                } else if (q != null && q != expected) {
                    false to "That answer is for question $q, which is no longer waiting. Look at the newest picture and answer question $expected."
                } else {
                    val found = a.optBoolean("found", true)
                    pendingZoomDeferred?.complete(
                        ZoomAnswer(found = found, x = a.optDouble("x"), y = a.optDouble("y"))
                    )
                    true to "Answer recorded."
                }
            }
            "start_task" -> {
                val steps = jsonStringArray(a.optJSONArray("steps"))
                val res = taskManager.startTask(a.optString("goal"), steps)
                publishTaskState()
                scheduleContextUpdate()
                true to res
            }
            "update_task" -> {
                val res = taskManager.updateTask(
                    completed = if (a.has("completed")) a.optInt("completed") else null,
                    note = if (a.has("note")) a.optString("note") else null,
                    addSteps = if (a.has("add_steps")) jsonStringArray(a.optJSONArray("add_steps")) else null,
                    replaceSteps = if (a.has("replace_steps")) jsonStringArray(a.optJSONArray("replace_steps")) else null,
                    skip = if (a.has("skip")) a.optInt("skip") else null,
                    currentStep = if (a.has("current")) a.optInt("current") else null,
                    pause = if (a.has("pause")) a.optBoolean("pause") else null,
                    resume = if (a.has("resume")) a.optBoolean("resume") else null
                )
                publishTaskState()
                scheduleContextUpdate()
                true to res
            }
            "ask_user" -> {
                val q = a.optString("question")
                val res = taskManager.askUser(q)
                publishTaskState()
                scheduleContextUpdate()
                true to res
            }
            "finish_task" -> {
                val success = a.optBoolean("success", false)
                val summary = a.optString("summary")
                val (ok, msg) = taskManager.finishTask(success, summary)
                if (ok) {
                    val finished = taskManager.current
                    if (finished != null) {
                        scope.launch {
                            val stepsMd = finished.steps.mapIndexed { i, s ->
                                "${i + 1}. [${s.state.mark}] ${s.text}"
                            }.joinToString("\n")
                            val notesMd = finished.notes.joinToString("\n") { "- $it" }
                            val report = reportStore.saveReport(
                                goal = finished.goal,
                                success = success,
                                summary = summary,
                                stepsMarkdown = stepsMd,
                                notesMarkdown = notesMd,
                                minutesWorked = (finished.secondsWorked / 60L).toInt().coerceAtLeast(1)
                            )
                            taskManager.attachReport(report)
                            publishTaskState()
                        }
                    }
                    scheduleContextUpdate()
                }
                publishTaskState()
                ok to msg
            }
            "remember" -> {
                val res = memoryStore.remember(a.optString("fact"))
                scheduleContextUpdate()
                res
            }
            "forget" -> {
                val res = if (a.has("number")) {
                    memoryStore.forgetByIndex(a.optInt("number"))
                } else {
                    memoryStore.forgetByText(a.optString("fact"))
                }
                scheduleContextUpdate()
                res
            }
            "save_routine" -> {
                val res = memoryStore.saveRoutine(
                    a.optString("name"),
                    a.optString("goal"),
                    jsonStringArray(a.optJSONArray("steps"))
                )
                scheduleContextUpdate()
                res
            }
            "run_routine" -> {
                val r = memoryStore.findAndMarkRoutineRun(a.optString("name"))
                if (r == null) {
                    false to "No routine matched \"${a.optString("name")}\"."
                } else {
                    val res = taskManager.startTask(r.goal, r.steps)
                    publishTaskState()
                    scheduleContextUpdate()
                    true to "Started routine \"${r.name}\". $res"
                }
            }
            "watch_screen" -> {
                if (a.optBoolean("stop", false)) {
                    val res = watchController.stop()
                    AccessibilityHolder.instance?.bubbleOverlay?.setKeepScreenOn(false)
                    publishWatchState()
                    scheduleContextUpdate()
                    res
                } else {
                    val appArg = if (a.has("app")) a.optString("app").trim().ifEmpty { null } else null
                    val (pkg, label) = when {
                        WatchController.isWholeScreenRequest(appArg) -> null to null
                        appArg != null -> toolExecutor.matchInstalledApp(appArg) ?: (null to appArg)
                        else -> {
                            val fg = AccessibilityHolder.instance?.foregroundApp
                            fg?.packageName to fg?.label
                        }
                    }
                    val mins = if (a.has("minutes")) a.optInt("minutes") else settings.maxWatchMinutes
                    val res = watchController.start(a.optString("goal"), a.optString("look_for"), pkg, label, mins)
                    if (res.first) {
                        AccessibilityHolder.instance?.bubbleOverlay?.setKeepScreenOn(true)
                    }
                    publishWatchState()
                    scheduleContextUpdate()
                    res
                }
            }
            else -> false to "Unknown immediate tool."
        }
    }

    private fun startJobWorker() {
        jobWorkerJob?.cancel()
        jobWorkerJob = scope.launch {
            for (job in jobQueue) {
                if (!isActive || !sessionActive.get()) break
                val wasCancelled = synchronized(cancelledCallIds) { cancelledCallIds.remove(job.call.id) }
                if (wasCancelled || job.epoch != connectionEpoch.get()) {
                    activeJobCallIds.remove(job.call.id)
                    continue
                }
                val timeoutMs = when (job.call.name) {
                    "phone_actions" -> 60_000L
                    "wait_for" -> 16_000L
                    else -> 30_000L
                }
                val start = System.currentTimeMillis()
                var execResult: ToolExecutionResult? = null
                val runner = scope.launch {
                    execResult = toolExecutor.execute(job.call.name, job.call.args)
                }
                currentJobJob = runner
                val completed = withTimeoutOrNull(timeoutMs) {
                    runner.join()
                    true
                } ?: false
                if (!completed) {
                    runner.cancel()
                }
                currentJobJob = null
                val dur = System.currentTimeMillis() - start
                activeJobCallIds.remove(job.call.id)
                updateBubbleVisuals()

                val cancelledNow = synchronized(cancelledCallIds) { cancelledCallIds.remove(job.call.id) }
                if (cancelledNow || job.epoch != connectionEpoch.get()) continue

                val res = execResult ?: ToolExecutionResult(false, "${job.call.name} timed out after ${timeoutMs / 1000} s.")
                var resultText = res.text

                if (res.actedPoints.isNotEmpty()) {
                    SessionStateHolder.update { st ->
                        st.copy(preview = st.preview.copy(actedPoints = res.actedPoints))
                    }
                }

                // Fresh sharp frame BEFORE tool response (Part 8.3)
                if (res.shouldSendFreshFrame && settings.sendFreshFrameAfterActions) {
                    waitForScreenToSettle(600L)
                    captureAndSendFrame(force = true, forceSharp = true)
                    resultText += "\nA new screenshot follows. Use its coordinates for the next actions."
                }

                // Append B2 if assistant spoke too early during last job of turn
                if (activeJobCallIds.isEmpty() && lookBeforeSpeaking.consumeSpokeTooEarlyFlagForLastJob()) {
                    resultText += LookBeforeSpeakingController.B2_NOTE
                }

                recordToolCard(job.call.name, res.ok, dur, job.call.args, resultText)
                logger.logToolResult(job.call.name, res.ok, dur, resultText)
                sendToolResponse(job.call.id, job.call.name, resultText, job.epoch)
                lastActivityMs = System.currentTimeMillis()
            }
        }
    }

    private fun sendToolResponse(callId: String, toolName: String, resultText: String, epoch: Int) {
        if (epoch != connectionEpoch.get() || !setupReady.get()) return
        val json = LiveProtocol.buildToolResponse(callId, toolName, resultText, settings, caps)
        liveClient.send(json)
    }

    private suspend fun waitForScreenToSettle(maxMs: Long) {
        val svc = AccessibilityHolder.instance ?: return
        val endAt = System.currentTimeMillis() + maxMs
        var prev: IntArray? = null
        var prevW = 0
        var prevH = 0
        while (System.currentTimeMillis() < endAt) {
            val (bmp, _) = svc.captureScreenshot(1)
            if (bmp != null) {
                val s = FrameEncoder.scaleBitmap(bmp)
                val px = FrameEncoder.extractPixels(s)
                if (prev != null && prevW == s.width && prevH == s.height) {
                    if (!FrameDiff.hasScreenChanged(prev, px, s.width, s.height, svc.getExcludeRectsForDiff())) {
                        s.recycle(); bmp.recycle()
                        return
                    }
                }
                prev = px; prevW = s.width; prevH = s.height
                s.recycle(); bmp.recycle()
            }
            delay(120L)
        }
    }

    private fun startFrameLoop() {
        frameLoopJob?.cancel()
        frameLoopJob = scope.launch {
            while (isActive && sessionActive.get()) {
                if (setupReady.get()) {
                    val rateMs = settings.frameRateMode.intervalMs
                    val sinceLast = System.currentTimeMillis() - lastFrameSentAtMs
                    val keepAliveDue = sinceLast >= 10_000L
                    val allowedByRate = rateMs != null && sinceLast >= rateMs
                    if (keepAliveDue || allowedByRate) {
                        captureAndSendFrame(force = keepAliveDue, forceSharp = false)
                    }
                }
                delay(250L)
            }
        }
    }

    private suspend fun captureAndSendFrame(force: Boolean, forceSharp: Boolean) {
        val svc = AccessibilityHolder.instance ?: return
        val now = System.currentTimeMillis()
        if (now - lastFrameSentAtMs < 250L) return

        val (bmp, captureMs) = svc.captureScreenshot(2)
        if (bmp == null) return

        val scaled = FrameEncoder.scaleBitmap(bmp)
        val pixels = FrameEncoder.extractPixels(scaled)
        val excludeRects = svc.getExcludeRectsForDiff()
        val changed = lastSentPixels == null ||
            lastSentW != scaled.width || lastSentH != scaled.height ||
            FrameDiff.hasScreenChanged(lastSentPixels!!, pixels, scaled.width, scaled.height, excludeRects)

        // Feed watch comparer (Part 11.7)
        val watchState = watchController.state
        if (watchState != null) {
            val fgPkg = svc.foregroundApp?.packageName
            val inFront = watchState.appPackage == null || watchState.appPackage == fgPkg
            watchController.setPausedNotInFront(!inFront)
            publishWatchState()
            if (inFront && watchController.hasBaseline()) {
                val base = watchController.getBaseline()
                if (base != null && base.size == pixels.size) {
                    val (topIn, botIn) = svc.getSystemBarInsets()
                    val scaleY = scaled.height.toFloat() / svc.getScreenBounds().height.coerceAtLeast(1)
                    val frac = FrameDiff.changedFraction(
                        base, pixels, scaled.width, scaled.height,
                        excludeTopPx = (topIn * scaleY).toInt(),
                        excludeBottomPx = (botIn * scaleY).toInt(),
                        excludeRects = excludeRects
                    )
                    watchController.onFrameCompared(frac)
                }
            }
        }

        newestPixels = pixels
        if (!force && !changed) {
            scaled.recycle()
            bmp.recycle()
            return
        }

        val isLight = shouldSendLightFrame(forceSharp)
        val encoded = FrameEncoder.encodeFrame(bmp, settings.drawGrid, captureMs, isLight)
        scaled.recycle()
        bmp.recycle()

        lastFrameWidth = encoded.width
        lastFrameHeight = encoded.height
        lastSentPixels = pixels
        lastSentW = encoded.width
        lastSentH = encoded.height
        lastFrameSentAtMs = System.currentTimeMillis()
        lastFrameWasLight = isLight

        liveClient.send(LiveProtocol.buildVideoFrame(encoded.base64Jpeg, isLight))

        SessionStateHolder.update { st ->
            st.copy(
                preview = st.preview.copy(
                    bitmap = encoded.bitmap,
                    width = encoded.width,
                    height = encoded.height,
                    captureMs = encoded.captureMs
                )
            )
        }
    }

    private fun shouldSendLightFrame(forceSharp: Boolean): Boolean {
        if (forceSharp) return false
        if (settings.frameDetailMode != FrameDetailMode.AUTO) return false
        if (!caps.perFrameMediaResolution || disableLightFrames.get()) return false
        val now = System.currentTimeMillis()
        val activeRecently = (now - lastUserSpokeAtMs < 20_000L) ||
            (now - lastAssistantStoppedMs < 20_000L) ||
            (now - lastActivityMs < 20_000L) ||
            activeJobCallIds.isNotEmpty() ||
            taskManager.current?.status == TaskStatus.RUNNING ||
            watchController.state != null
        return !activeRecently
    }

    private fun startEngineTickLoop() {
        engineTickJob?.cancel()
        engineTickJob = scope.launch {
            while (isActive && sessionActive.get()) {
                val now = System.currentTimeMillis()
                // Tick task worked time once per second
                if (now - lastWorkedTickMs >= 1000L) {
                    val deltaSec = (now - lastWorkedTickMs) / 1000L
                    lastWorkedTickMs = now
                    taskManager.tickWorkedSeconds(deltaSec, watchController.state != null)
                    val curTask = taskManager.current
                    if (curTask?.status == TaskStatus.RUNNING &&
                        curTask.secondsWorked >= settings.maxTaskMinutes * 60L
                    ) {
                        taskManager.pause("time limit reached")
                        addNotice(AppNotices.taskLimitReached(settings.maxTaskMinutes), NoticeKind.WARNING)
                        publishTaskState()
                        scheduleContextUpdate()
                    } else if (curTask != null) {
                        publishTaskState()
                    }
                }

                // Watch mode tick
                val watchAction = watchController.tick(
                    connected = setupReady.get(),
                    reconnecting = reconnecting.get(),
                    hasHeldSpeech = false,
                    isSpeaking = audioEngine.isSpeaking.value,
                    hasJobs = activeJobCallIds.isNotEmpty(),
                    hasZoomQuestion = pendingZoomDeferred != null,
                    userTalking = userTalkingNow,
                    hasUnsentUserWords = false,
                    lastActivityMs = lastActivityMs,
                    lastAssistantStoppedMs = lastAssistantStoppedMs,
                    newestPixelsProvider = { newestPixels }
                )
                when (watchAction) {
                    is WatchTickAction.TimedOut -> {
                        addNotice(AppNotices.watchLimitReached(watchAction.minutes), NoticeKind.INFO)
                        AccessibilityHolder.instance?.bubbleOverlay?.setKeepScreenOn(false)
                        liveClient.send(LiveProtocol.buildTextMessage(watchAction.endedPrompt))
                        logger.log("watch ended: time limit")
                        publishWatchState()
                        scheduleContextUpdate()
                    }
                    is WatchTickAction.Wake -> {
                        if (lastFrameWasLight) {
                            captureAndSendFrame(force = true, forceSharp = true)
                        }
                        liveClient.send(LiveProtocol.buildTextMessage(watchAction.promptText))
                        logger.log("watch wake (followUp=${watchAction.isFollowUp})")
                        publishWatchState()
                    }
                    WatchTickAction.None -> Unit
                }

                // Autopilot reminder tick (Part 11.5)
                val task = taskManager.current
                if (settings.keepLongTasksGoing &&
                    task?.status == TaskStatus.RUNNING &&
                    watchController.state == null &&
                    setupReady.get() &&
                    !reconnecting.get() &&
                    !audioEngine.isSpeaking.value &&
                    activeJobCallIds.isEmpty() &&
                    pendingZoomDeferred == null &&
                    !userTalkingNow
                ) {
                    val assistantRecentlySpoke = (now - lastAssistantStoppedMs) < 10_000L
                    val needMs = taskManager.autopilotDelayMs(
                        nudges,
                        settings.thinkingLevel == ThinkingLevel.MINIMAL,
                        assistantRecentlySpoke
                    )
                    val idleSince = maxOf(lastActivityMs, lastAssistantStoppedMs, lastNudgeAtMs)
                    if (now - idleSince >= needMs) {
                        if (nudges >= 3) {
                            taskManager.pause("no progress after 3 reminders")
                            addNotice("The task was paused: no progress after 3 reminders.", NoticeKind.WARNING)
                            publishTaskState()
                            scheduleContextUpdate()
                        } else {
                            nudges++
                            lastNudgeAtMs = now
                            val reminder = taskManager.buildReminderText(nudges)
                            liveClient.send(LiveProtocol.buildTextMessage(reminder))
                            logger.log("autopilot reminder #$nudges sent")
                        }
                    }
                }

                delay(100L)
            }
        }
    }

    fun sendTypedMessage(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || !sessionActive.get()) return
        val now = System.currentTimeMillis()
        lastActivityMs = now
        lastUserSpokeAtMs = now
        userTurnCounter++
        lastUserMessage = clean
        nudges = 0
        lookBeforeSpeaking.endHoldAndConsumeDroppedText()
        taskManager.onNewUserTurn()
        publishTaskState()
        addUserBubble(clean)
        scope.launch {
            captureAndSendFrame(force = true, forceSharp = true)
            liveClient.send(LiveProtocol.buildTextMessage(clean))
        }
    }

    fun toggleMute() {
        val newMuted = !audioEngine.isMuted()
        audioEngine.setMuted(newMuted)
        if (newMuted && setupReady.get()) {
            liveClient.send(LiveProtocol.buildAudioStreamEnd())
        }
        SessionStateHolder.update { it.copy(muted = newMuted) }
        updateBubbleVisuals()
    }

    fun pauseOrResumeTask() {
        val t = taskManager.current ?: return
        if (t.status == TaskStatus.RUNNING || t.status == TaskStatus.WAITING) {
            taskManager.pause("paused by user")
        } else if (t.status == TaskStatus.PAUSED) {
            taskManager.resume()
        }
        publishTaskState()
        scheduleContextUpdate()
    }

    fun cancelTask() {
        taskManager.clear()
        publishTaskState()
        scheduleContextUpdate()
    }

    fun stopWatchingFromBanner() {
        if (watchController.state == null) return
        val prompt = watchController.buildEndedPrompt("the user pressed Stop watching")
        watchController.forceEnd()
        AccessibilityHolder.instance?.bubbleOverlay?.setKeepScreenOn(false)
        liveClient.send(LiveProtocol.buildTextMessage(prompt))
        logger.log("watch ended: user pressed Stop watching")
        publishWatchState()
        scheduleContextUpdate()
    }

    /** Part 11.8: Stop (halt) without ending the session. */
    fun stopAll(fromUserTouch: Boolean = false) {
        val hadWork = activeJobCallIds.isNotEmpty() ||
            audioEngine.isSpeaking.value ||
            taskManager.isOpen() ||
            watchController.state != null

        val taskWasRunning = taskManager.current?.status == TaskStatus.RUNNING ||
            taskManager.current?.status == TaskStatus.WAITING
        val watchWasOn = watchController.state != null

        currentJobJob?.cancel()
        activeJobCallIds.clear()
        while (jobQueue.tryReceive().isSuccess) { /* drain */ }

        pendingZoomDeferred?.complete(ZoomAnswer(found = false))
        pendingZoomId = null
        pendingZoomDeferred = null
        lookBeforeSpeaking.resetAll()

        if (watchWasOn) {
            watchController.forceEnd()
            AccessibilityHolder.instance?.bubbleOverlay?.setKeepScreenOn(false)
            publishWatchState()
        }
        if (taskWasRunning) {
            taskManager.pause("the user pressed Stop")
            publishTaskState()
        }
        audioEngine.flushPlayback()

        if (fromUserTouch) {
            addNotice(AppNotices.USER_TOUCHED, NoticeKind.WARNING)
            liveClient.send(
                LiveProtocol.buildTextMessage(
                    "The user touched the screen, so you stopped. Wait for their next instruction without speaking."
                )
            )
        } else {
            addNotice(AppNotices.STOPPED, NoticeKind.INFO)
            if (hadWork) {
                var stopText = "The user pressed Stop. Stop at once and wait for their next instruction without speaking."
                if (taskWasRunning) stopText += " The long task is paused: go on with it only when the user says so."
                if (watchWasOn) stopText += " Watching the screen has ended too: do not act on new things until the user asks again."
                liveClient.send(LiveProtocol.buildTextMessage(stopText))
            }
        }
        scheduleContextUpdate()
        updateBubbleVisuals()
    }

    fun endSession() {
        if (!sessionActive.getAndSet(false)) return
        userEnding.set(true)
        setupReady.set(false)
        reconnecting.set(false)
        logger.log("session ending")

        currentJobJob?.cancel()
        frameLoopJob?.cancel()
        engineTickJob?.cancel()
        jobWorkerJob?.cancel()
        settingsWatchJob?.cancel()
        audioMetersJob?.cancel()
        instructionDebounceJob?.cancel()

        liveClient.disconnect(1000, "ended by user")
        audioEngine.stop()

        AccessibilityHolder.instance?.let { svc ->
            svc.bubbleOverlay.hide()
            svc.pointerOverlay.hide()
            svc.annotationOverlay.clearAll()
            svc.isAssistantActing = false
        }

        watchController.forceEnd()
        lookBeforeSpeaking.resetAll()
        confirmationGate.reset()
        activeJobCallIds.clear()

        SessionStateHolder.update {
            it.copy(
                status = ConnectionStatus.DISCONNECTED,
                sessionRunning = false,
                muted = false,
                assistantSpeaking = false,
                assistantActing = false,
                micLevel = 0f,
                assistantLevel = 0f,
                watch = null
            )
        }
        addNotice(AppNotices.SESSION_ENDED, NoticeKind.INFO)
        if (SessionStateHolder.activeEngine === this) {
            SessionStateHolder.activeEngine = null
        }
        onSessionStopped()
    }

    private fun buildCurrentInstruction(): String = SystemInstructionBuilder.build(
        settings = settings,
        frameWidth = lastFrameWidth,
        frameHeight = lastFrameHeight,
        memoryCard = memoryStore.buildMemoryCard(),
        taskCard = taskManager.buildTaskCard(),
        watchCard = watchController.buildWatchCard()
    )

    private fun scheduleContextUpdate() {
        if (!sessionActive.get() || !setupReady.get() || !caps.contextUpdates) return
        instructionDebounceJob?.cancel()
        instructionDebounceJob = scope.launch {
            delay(1200L)
            val newText = buildCurrentInstruction()
            if (newText != lastSentInstruction) {
                lastSentInstruction = newText
                liveClient.send(LiveProtocol.buildContextUpdate(newText))
                logger.log("contextUpdate sent")
            }
        }
    }

    private fun updateBubbleVisuals() {
        val acting = activeJobCallIds.isNotEmpty()
        val speaking = audioEngine.isSpeaking.value
        val muted = audioEngine.isMuted()
        val ring = when {
            muted -> BubbleRingState.MUTED
            acting -> BubbleRingState.ACTING
            speaking -> BubbleRingState.THINKING
            else -> BubbleRingState.LISTENING
        }
        SessionStateHolder.update { it.copy(assistantActing = acting) }
        AccessibilityHolder.instance?.bubbleOverlay?.updateState(ring, acting || speaking, muted)
    }

    private fun publishTaskState() {
        SessionStateHolder.update { it.copy(task = taskManager.current) }
    }

    private fun publishWatchState() {
        SessionStateHolder.update { it.copy(watch = watchController.state) }
    }

    private fun addUserBubble(text: String) {
        val now = System.currentTimeMillis()
        SessionStateHolder.update { st ->
            st.copy(chatItems = st.chatItems + ChatItem.UserMessage(chatIdGen.getAndIncrement(), now, text))
        }
    }

    private fun appendUserText(piece: String) {
        val now = System.currentTimeMillis()
        SessionStateHolder.update { st ->
            val last = st.chatItems.lastOrNull()
            if (last is ChatItem.UserMessage && now - last.timestampMs < 1500L) {
                val merged = ChatItem.UserMessage(last.id, now, last.text + piece)
                st.copy(chatItems = st.chatItems.dropLast(1) + merged)
            } else {
                st.copy(chatItems = st.chatItems + ChatItem.UserMessage(chatIdGen.getAndIncrement(), now, piece))
            }
        }
    }

    private fun appendAssistantText(piece: String) {
        val now = System.currentTimeMillis()
        lastAssistantTranscriptAtMs = now
        SessionStateHolder.update { st ->
            val last = st.chatItems.lastOrNull()
            if (last is ChatItem.AssistantMessage && now - last.timestampMs < 1500L) {
                val merged = ChatItem.AssistantMessage(last.id, now, last.text + piece)
                st.copy(chatItems = st.chatItems.dropLast(1) + merged)
            } else {
                st.copy(chatItems = st.chatItems + ChatItem.AssistantMessage(chatIdGen.getAndIncrement(), now, piece))
            }
        }
    }

    private fun addNotice(text: String, kind: NoticeKind) {
        SessionStateHolder.update { st ->
            st.copy(chatItems = st.chatItems + ChatItem.Notice(chatIdGen.getAndIncrement(), System.currentTimeMillis(), text, kind))
        }
    }

    private fun recordToolCard(name: String, ok: Boolean, durationMs: Long, args: JSONObject, result: String) {
        val prettyArgs = runCatching { args.toString(2) }.getOrDefault(args.toString())
        SessionStateHolder.update { st ->
            st.copy(
                chatItems = st.chatItems + ChatItem.ToolCard(
                    id = chatIdGen.getAndIncrement(),
                    timestampMs = System.currentTimeMillis(),
                    toolName = name,
                    ok = ok,
                    durationMs = durationMs,
                    argsPrettyJson = prettyArgs,
                    resultText = result
                )
            )
        }
    }

    private fun jsonStringArray(arr: org.json.JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
    }
}
