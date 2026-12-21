package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.StatusConnected

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(
    permissions: PermissionStatus,
    onBack: () -> Unit,
    onOpenApiKeySettings: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAllFilesAccess: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onStartVoice: () -> Unit
) {
    var showA11yDisclosure by remember { mutableStateOf(false) }

    if (showA11yDisclosure) {
        AlertDialog(
            onDismissRequest = { showA11yDisclosure = false },
            title = { Text("Accessibility disclosure") },
            text = {
                Text(
                    "Skydive Live reads what is on your screen and taps and types for you, only while a session runs. Screen images and your voice are sent to Google Gemini to understand them. This app keeps nothing on any server."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showA11yDisclosure = false
                    onOpenAccessibilitySettings()
                }) { Text("Open settings") }
            },
            dismissButton = {
                TextButton(onClick = { showA11yDisclosure = false }) { Text("Cancel") }
            }
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Setup & permissions") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    "Start voice needs items 1, 2 and 4. Items 5 and 6 are optional but recommended.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                ChecklistCard(
                    number = 1,
                    title = "Gemini API key",
                    hint = "Get a key at aistudio.google.com/apikey",
                    done = permissions.hasApiKey,
                    buttonLabel = if (permissions.hasApiKey) "Edit key" else "Enter key",
                    onClick = onOpenApiKeySettings
                )
            }
            item {
                ChecklistCard(
                    number = 2,
                    title = "Microphone",
                    hint = "Needed to hear your voice during a session.",
                    done = permissions.hasMic,
                    buttonLabel = if (permissions.hasMic) "Allowed" else "Allow",
                    onClick = onRequestMic
                )
            }
            item {
                ChecklistCard(
                    number = 3,
                    title = "Notifications",
                    hint = "Shows the ongoing control notification on Android 13+.",
                    done = permissions.hasNotifications,
                    buttonLabel = if (permissions.hasNotifications) "Allowed" else "Allow",
                    onClick = onRequestNotifications
                )
            }
            item {
                ChecklistCard(
                    number = 4,
                    title = "Accessibility service \"Skydive Live\"",
                    hint = "If Android says this setting is restricted (Android 13 and newer): open Settings > Apps > Skydive Live > ⋮ (top right) > Allow restricted settings, then try again.",
                    done = permissions.hasAccessibility,
                    buttonLabel = if (permissions.hasAccessibility) "On" else "Turn on",
                    onClick = { showA11yDisclosure = true }
                )
            }
            item {
                ChecklistCard(
                    number = 5,
                    title = "All files access (optional)",
                    hint = "Needed only by the file tools to read, write, move, or search files.",
                    done = permissions.hasAllFiles,
                    buttonLabel = if (permissions.hasAllFiles) "Allowed" else "Open",
                    onClick = onOpenAllFilesAccess
                )
            }
            item {
                ChecklistCard(
                    number = 6,
                    title = "Battery: Don't let Android stop the assistant",
                    hint = "Recommended so phones like Xiaomi, Oppo, vivo or Samsung do not kill the session.",
                    done = permissions.ignoringBatteryOpt,
                    buttonLabel = if (permissions.ignoringBatteryOpt) "Unrestricted" else "Allow",
                    onClick = onRequestBatteryOptimization
                )
            }
            item {
                Button(
                    onClick = onStartVoice,
                    enabled = permissions.canStartVoice,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("setup_start_voice_button")
                ) {
                    Text("Start voice")
                }
            }
        }
    }
}

@Composable
private fun ChecklistCard(
    number: Int,
    title: String,
    hint: String,
    done: Boolean,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, if (done) StatusConnected.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = if (done) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = if (done) "Ready" else "Pending",
                    tint = if (done) StatusConnected else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    "$number. $title",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onClick) {
                    Text(buttonLabel)
                }
            }
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
