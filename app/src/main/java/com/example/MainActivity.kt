package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppThemeMode
import com.example.session.SkydiveTileService
import com.example.ui.AppRoute
import com.example.ui.MainScreen
import com.example.ui.MemoryScreen
import com.example.ui.ReportDetailScreen
import com.example.ui.ReportsScreen
import com.example.ui.SetupScreen
import com.example.ui.SettingsScreen
import com.example.ui.SkydiveViewModel
import com.example.ui.theme.SkydiveLiveTheme

class MainActivity : ComponentActivity() {
    private val viewModel: SkydiveViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleTileIntent(intent)

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val sessionState by viewModel.sessionState.collectAsStateWithLifecycle()
            val permissions by viewModel.permissions.collectAsStateWithLifecycle()
            val memory by viewModel.memoryState.collectAsStateWithLifecycle()
            val reports by viewModel.reports.collectAsStateWithLifecycle()
            val route by viewModel.currentRoute.collectAsStateWithLifecycle()
            val connTesting by viewModel.connectionTesting.collectAsStateWithLifecycle()
            val connMsg by viewModel.connectionTestMessage.collectAsStateWithLifecycle()
            val micTesting by viewModel.micTesting.collectAsStateWithLifecycle()
            val micLevel by viewModel.micTestLevel.collectAsStateWithLifecycle()
            val micMsg by viewModel.micTestMessage.collectAsStateWithLifecycle()

            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner) {
                val obs = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        viewModel.refreshPermissions()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(obs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
            }

            val micLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { viewModel.refreshPermissions() }

            val notifLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { viewModel.refreshPermissions() }

            val darkTheme = when (settings.themeMode) {
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
            }

            BackHandler(enabled = route !is AppRoute.Main) {
                viewModel.navigateBack()
            }

            SkydiveLiveTheme(darkTheme = darkTheme) {
                when (val r = route) {
                    is AppRoute.Main -> MainScreen(
                        state = sessionState,
                        onStartVoice = { viewModel.onStartVoiceClicked() },
                        onEndSession = { viewModel.onEndSessionClicked() },
                        onOpenSettings = { viewModel.navigateTo(AppRoute.Settings) },
                        onSendText = { viewModel.onSendTypedMessage(it) },
                        onToggleMute = { viewModel.onToggleMute() },
                        onStopAction = { viewModel.onStopActionClicked() },
                        onPauseResumeTask = { viewModel.onPauseResumeTask() },
                        onCancelTask = { viewModel.onCancelTask() },
                        onOpenReport = { rep -> viewModel.navigateTo(AppRoute.ReportDetail(rep)) },
                        onCloseTaskCard = { viewModel.onCancelTask() },
                        onStopWatching = { viewModel.onStopWatching() }
                    )
                    is AppRoute.Setup -> SetupScreen(
                        permissions = permissions,
                        onBack = { viewModel.navigateBack() },
                        onOpenApiKeySettings = { viewModel.navigateTo(AppRoute.Settings) },
                        onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRequestNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onOpenAccessibilitySettings = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenAllFilesAccess = {
                            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            runCatching { startActivity(i) }.onFailure {
                                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                            }
                        },
                        onRequestBatteryOptimization = { openBatteryOptimizationRequest() },
                        onStartVoice = {
                            viewModel.navigateBack()
                            viewModel.onStartVoiceClicked()
                        }
                    )
                    is AppRoute.Settings -> SettingsScreen(
                        settings = settings,
                        connectionTesting = connTesting,
                        connectionTestMessage = connMsg,
                        micTesting = micTesting,
                        micTestLevel = micLevel,
                        micTestMessage = micMsg,
                        onUpdate = { viewModel.updateSettings(it) },
                        onTestConnection = { viewModel.testConnection() },
                        onTestMicrophone = { viewModel.testMicrophone() },
                        onOpenPermissions = { viewModel.navigateTo(AppRoute.Setup) },
                        onOpenMemory = { viewModel.navigateTo(AppRoute.Memory) },
                        onOpenReports = { viewModel.navigateTo(AppRoute.Reports) },
                        onShareLog = { viewModel.shareSessionLog() },
                        onBack = {
                            viewModel.saveSettingsNow()
                            viewModel.navigateBack()
                        }
                    )
                    is AppRoute.Memory -> MemoryScreen(
                        snapshot = memory,
                        onForgetFact = { viewModel.forgetFact(it) },
                        onRunRoutine = { viewModel.runRoutine(it) },
                        onDeleteRoutine = { viewModel.deleteRoutine(it) },
                        onBack = { viewModel.navigateBack() }
                    )
                    is AppRoute.Reports -> ReportsScreen(
                        reports = reports,
                        onOpen = { viewModel.navigateTo(AppRoute.ReportDetail(it)) },
                        onShare = { viewModel.shareReport(it) },
                        onBack = { viewModel.navigateBack() }
                    )
                    is AppRoute.ReportDetail -> ReportDetailScreen(
                        report = r.report,
                        onShare = { viewModel.shareReport(it) },
                        onBack = { viewModel.navigateBack() }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTileIntent(intent)
    }

    private fun handleTileIntent(intent: Intent?) {
        when (intent?.getStringExtra(SkydiveTileService.EXTRA_TILE_ACTION)) {
            "start" -> viewModel.onStartVoiceClicked()
            "end" -> viewModel.onEndSessionClicked()
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationRequest() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
