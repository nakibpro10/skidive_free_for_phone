package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.access.AccessibilityHolder
import com.example.audio.AudioEngine
import com.example.data.AppSettings
import com.example.data.MemorySnapshot
import com.example.data.SessionLogger
import com.example.data.TaskReportItem
import com.example.live.GeminiLiveClient
import com.example.session.SessionService
import com.example.session.SessionStateHolder
import com.example.session.SessionUiState
import com.example.session.SkydiveAppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed class AppRoute {
    data object Main : AppRoute()
    data object Setup : AppRoute()
    data object Settings : AppRoute()
    data object Memory : AppRoute()
    data object Reports : AppRoute()
    data class ReportDetail(val report: TaskReportItem) : AppRoute()
}

data class PermissionStatus(
    val hasApiKey: Boolean = false,
    val hasMic: Boolean = false,
    val hasNotifications: Boolean = true,
    val hasAccessibility: Boolean = false,
    val hasAllFiles: Boolean = false,
    val ignoringBatteryOpt: Boolean = false
) {
    val canStartVoice: Boolean get() = hasApiKey && hasMic && hasAccessibility
}

class SkydiveViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext: Context = application.applicationContext
    private val settingsRepo = SkydiveAppContainer.settings(appContext)
    private val memoryStore = SkydiveAppContainer.memory(appContext)
    private val reportStore = SkydiveAppContainer.reports(appContext)
    private val logger = SkydiveAppContainer.logger(appContext)
    private val liveClient = GeminiLiveClient()
    private val micTestEngine = AudioEngine(appContext)

    private val _backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Main))
    val currentRoute: MutableStateFlow<AppRoute> = MutableStateFlow(AppRoute.Main)

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val sessionState: StateFlow<SessionUiState> = SessionStateHolder.uiState
    val memoryState: StateFlow<MemorySnapshot> = memoryStore.snapshot

    private val _permissions = MutableStateFlow(PermissionStatus())
    val permissions: StateFlow<PermissionStatus> = _permissions.asStateFlow()

    private val _reports = MutableStateFlow<List<TaskReportItem>>(emptyList())
    val reports: StateFlow<List<TaskReportItem>> = _reports.asStateFlow()

    private val _connectionTestMessage = MutableStateFlow<String?>(null)
    val connectionTestMessage: StateFlow<String?> = _connectionTestMessage.asStateFlow()

    private val _connectionTesting = MutableStateFlow(false)
    val connectionTesting: StateFlow<Boolean> = _connectionTesting.asStateFlow()

    private val _micTesting = MutableStateFlow(false)
    val micTesting: StateFlow<Boolean> = _micTesting.asStateFlow()

    private val _micTestLevel = MutableStateFlow(0f)
    val micTestLevel: StateFlow<Float> = _micTestLevel.asStateFlow()

    private val _micTestMessage = MutableStateFlow<String?>(null)
    val micTestMessage: StateFlow<String?> = _micTestMessage.asStateFlow()

    private var saveDebounceJob: Job? = null
    private var initialSettingsLoaded = false

    init {
        viewModelScope.launch {
            settingsRepo.settingsFlow.collect { loaded ->
                if (!initialSettingsLoaded) {
                    initialSettingsLoaded = true
                    _settings.value = loaded
                    refreshPermissions()
                }
            }
        }
        viewModelScope.launch {
            AccessibilityHolder.connected.collect {
                refreshPermissions()
            }
        }
        loadReports()
    }

    fun navigateTo(route: AppRoute) {
        _backStack.update { stack -> stack + route }
        currentRoute.value = route
        if (route == AppRoute.Reports) loadReports()
        if (route == AppRoute.Setup) refreshPermissions()
    }

    fun navigateBack(): Boolean {
        val stack = _backStack.value
        if (stack.size <= 1) return false
        val newStack = stack.dropLast(1)
        _backStack.value = newStack
        currentRoute.value = newStack.last()
        return true
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        refreshPermissions()
        saveDebounceJob?.cancel()
        saveDebounceJob = viewModelScope.launch(Dispatchers.IO) {
            delay(1000L)
            settingsRepo.save(updated)
        }
    }

    fun saveSettingsNow() {
        saveDebounceJob?.cancel()
        val snap = _settings.value
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepo.save(snap)
        }
    }

    fun refreshPermissions() {
        val hasApiKey = _settings.value.apiKey.trim().isNotEmpty()
        val hasMic = ContextCompat.checkSelfPermission(
            appContext, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val hasNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true
        val hasA11y = AccessibilityHolder.connected.value
        val hasAllFiles = Environment.isExternalStorageManager()
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringBattery = pm.isIgnoringBatteryOptimizations(appContext.packageName)

        _permissions.value = PermissionStatus(
            hasApiKey = hasApiKey,
            hasMic = hasMic,
            hasNotifications = hasNotif,
            hasAccessibility = hasA11y,
            hasAllFiles = hasAllFiles,
            ignoringBatteryOpt = ignoringBattery
        )
    }

    fun onStartVoiceClicked() {
        refreshPermissions()
        if (!_permissions.value.canStartVoice) {
            navigateTo(AppRoute.Setup)
            return
        }
        saveSettingsNow()
        SessionService.start(appContext)
    }

    fun onEndSessionClicked() {
        SessionStateHolder.activeEngine?.endSession() ?: SessionService.end(appContext)
    }

    fun onStopActionClicked() {
        SessionStateHolder.activeEngine?.stopAll(fromUserTouch = false)
    }

    fun onToggleMute() {
        SessionStateHolder.activeEngine?.toggleMute()
    }

    fun onSendTypedMessage(text: String) {
        SessionStateHolder.activeEngine?.sendTypedMessage(text)
    }

    fun onPauseResumeTask() {
        SessionStateHolder.activeEngine?.pauseOrResumeTask()
    }

    fun onCancelTask() {
        SessionStateHolder.activeEngine?.cancelTask()
    }

    fun onStopWatching() {
        SessionStateHolder.activeEngine?.stopWatchingFromBanner()
    }

    fun testConnection() {
        if (_connectionTesting.value) return
        _connectionTesting.value = true
        _connectionTestMessage.value = null
        val snap = _settings.value
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = liveClient.testConnection(snap, 10_000L)
            _connectionTestMessage.value = msg
            _connectionTesting.value = false
        }
    }

    fun testMicrophone() {
        if (_micTesting.value) return
        refreshPermissions()
        if (!_permissions.value.hasMic) {
            _micTestMessage.value = "Grant Microphone permission first (Settings > Permissions)."
            return
        }
        _micTesting.value = true
        _micTestMessage.value = null
        _micTestLevel.value = 0f
        viewModelScope.launch(Dispatchers.IO) {
            val (_, msg) = micTestEngine.runMicTest(5000L) { lvl ->
                _micTestLevel.value = lvl
            }
            _micTestMessage.value = msg
            _micTesting.value = false
        }
    }

    fun forgetFact(indexOneBased: Int) {
        memoryStore.forgetByIndex(indexOneBased)
    }

    fun deleteRoutine(name: String) {
        memoryStore.deleteRoutine(name)
    }

    fun runRoutine(name: String) {
        if (!sessionState.value.sessionRunning) {
            onStartVoiceClicked()
        }
        SessionStateHolder.activeEngine?.sendTypedMessage("Run routine \"$name\".")
        navigateBack()
    }

    fun loadReports() {
        viewModelScope.launch {
            _reports.value = reportStore.listReports()
        }
    }

    fun shareReport(report: TaskReportItem) {
        reportStore.shareReport(report)
    }

    fun shareSessionLog() {
        SessionLogger.shareLog(appContext, logger)
    }
}
