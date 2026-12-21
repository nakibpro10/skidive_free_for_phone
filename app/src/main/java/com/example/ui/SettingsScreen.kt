package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.ActionSpeed
import com.example.data.AppSettings
import com.example.data.AppThemeMode
import com.example.data.EchoMode
import com.example.data.FrameDetailMode
import com.example.data.FrameRateMode
import com.example.data.PointerLook
import com.example.data.ReplySpeed
import com.example.data.ThinkingLevel
import com.example.live.ModelCapabilities
import com.example.ui.theme.StatusConnected
import com.example.ui.theme.StatusError
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    connectionTesting: Boolean,
    connectionTestMessage: String?,
    micTesting: Boolean,
    micTestLevel: Float,
    micTestMessage: String?,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onTestConnection: () -> Unit,
    onTestMicrophone: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenReports: () -> Unit,
    onShareLog: () -> Unit,
    onBack: () -> Unit
) {
    var showApiKey by remember { mutableStateOf(false) }
    val caps = remember(settings.effectiveModel) { ModelCapabilities.forModel(settings.effectiveModel) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // GEMINI CONNECTION
            item {
                SettingsSection("GEMINI CONNECTION") {
                    OutlinedTextField(
                        value = settings.apiKey,
                        onValueChange = { v -> onUpdate { it.copy(apiKey = v) } },
                        label = { Text("API key") },
                        supportingText = { Text("Kept on this phone only.") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showApiKey) "Hide API key" else "Show API key"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("api_key_input")
                    )
                    OutlinedTextField(
                        value = settings.model,
                        onValueChange = { v -> onUpdate { it.copy(model = v) } },
                        label = { Text("Model") },
                        supportingText = { Text("Empty uses ${AppSettings.DEFAULT_MODEL}.") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = settings.voice,
                        onValueChange = { v -> onUpdate { it.copy(voice = v) } },
                        label = { Text("Voice") },
                        supportingText = { Text("empty: the model's default voice") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = settings.voiceLanguage,
                        onValueChange = { v -> onUpdate { it.copy(voiceLanguage = v) } },
                        label = { Text("Voice language") },
                        supportingText = { Text("empty: automatic (for example bn-BD, en-US)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = onTestConnection,
                            enabled = !connectionTesting,
                            modifier = Modifier.testTag("test_connection_button")
                        ) {
                            if (connectionTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.padding(end = 8.dp).height(16.dp),
                                    strokeWidth = 2.dp
                                )
                            }
                            Text("Test connection")
                        }
                        connectionTestMessage?.let { msg ->
                            Text(
                                msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (msg == "Connection works.") StatusConnected else StatusError,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // ABOUT YOU
            item {
                SettingsSection("ABOUT YOU") {
                    OutlinedTextField(
                        value = settings.customInstructions,
                        onValueChange = { v ->
                            onUpdate { it.copy(customInstructions = v.take(AppSettings.MAX_CUSTOM_INSTRUCTIONS)) }
                        },
                        label = { Text("Your own instructions") },
                        placeholder = {
                            Text("For example: Always answer in Bangla. Call me Bhaiya. Never open YouTube. Reply to my friends in a friendly, short way.")
                        },
                        supportingText = {
                            Text("The assistant follows these in every session.  ${settings.customInstructions.length} of ${AppSettings.MAX_CUSTOM_INSTRUCTIONS} characters")
                        },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                    ToggleRow(
                        title = "Use my details to fill in forms",
                        hint = "Whenever a website or form asks for them (sign-ups, applications, orders), the assistant fills in the details below without asking you each time. Leave out what you do not want to share.",
                        checked = settings.useProfileForForms,
                        onCheckedChange = { v -> onUpdate { it.copy(useProfileForForms = v) } }
                    )
                    val fieldsEnabled = settings.useProfileForForms
                    val p = settings.profile
                    Column(
                        modifier = Modifier.alpha(if (fieldsEnabled) 1f else 0.45f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ProfileField("Full name", p.fullName, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(fullName = v)) } }
                        ProfileField("Date of birth", p.dateOfBirth, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(dateOfBirth = v)) } }
                        ProfileField("Age", p.age, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(age = v)) } }
                        ProfileField("Gender", p.gender, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(gender = v)) } }
                        ProfileField("E-mail", p.email, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(email = v)) } }
                        ProfileField("Phone", p.phone, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(phone = v)) } }
                        ProfileField("Address", p.address, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(address = v)) } }
                        ProfileField("City", p.city, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(city = v)) } }
                        ProfileField("Postcode", p.postcode, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(postcode = v)) } }
                        ProfileField("Country", p.country, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(country = v)) } }
                        ProfileField("Occupation", p.occupation, fieldsEnabled) { v -> onUpdate { it.copy(profile = it.profile.copy(occupation = v)) } }
                        OutlinedTextField(
                            value = p.otherDetails,
                            enabled = fieldsEnabled,
                            onValueChange = { v ->
                                onUpdate { it.copy(profile = it.profile.copy(otherDetails = v.take(AppSettings.MAX_OTHER_DETAILS))) }
                            },
                            label = { Text("Other details (one per line, for example: School: ..., Blood group: ...)") },
                            minLines = 2,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        "Never type passwords or card numbers here. The details stay on this phone and go to Gemini only inside the assistant's instructions; they are not written to the log.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // SCREEN
            item {
                SettingsSection("SCREEN") {
                    EnumDropdownRow(
                        label = "Screen frames",
                        selected = settings.frameRateMode,
                        options = FrameRateMode.entries,
                        textOf = { it.label },
                        onSelect = { v -> onUpdate { it.copy(frameRateMode = v) } }
                    )
                    ToggleRow(
                        title = "Send a fresh frame right after actions",
                        hint = "The assistant sees what its taps did before it plans the next step.",
                        checked = settings.sendFreshFrameAfterActions,
                        onCheckedChange = { v -> onUpdate { it.copy(sendFreshFrameAfterActions = v) } }
                    )
                    EnumDropdownRow(
                        label = "Frame detail",
                        selected = settings.frameDetailMode,
                        options = FrameDetailMode.entries,
                        textOf = { it.label },
                        onSelect = { v -> onUpdate { it.copy(frameDetailMode = v) } }
                    )
                    ToggleRow(
                        title = "Draw a coordinate grid on the frames",
                        hint = "A faint grid with numbers every 100 units (0 to 1000 across the frame) helps the model read positions.",
                        checked = settings.drawGrid,
                        onCheckedChange = { v -> onUpdate { it.copy(drawGrid = v) } }
                    )
                    ToggleRow(
                        title = "Let the assistant comment on what it sees",
                        hint = "Only Gemini 4 Live takes this.",
                        checked = settings.proactiveCommenting,
                        enabled = caps.proactivity,
                        onCheckedChange = { v -> onUpdate { it.copy(proactiveCommenting = v) } }
                    )
                }
            }

            // ASSISTANT
            item {
                SettingsSection("ASSISTANT") {
                    if (caps.thinkingLevel) {
                        EnumDropdownRow(
                            label = "Thinking",
                            selected = settings.thinkingLevel,
                            options = ThinkingLevel.entries,
                            textOf = { it.label },
                            onSelect = { v -> onUpdate { it.copy(thinkingLevel = v) } }
                        )
                    } else {
                        Text(
                            "This model does not take a thinking level; the setting is left out.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ToggleRow(
                        title = "Guide mode: teach instead of doing",
                        hint = "The assistant explains and draws on the screen, and waits for you to act.",
                        checked = settings.guideMode,
                        onCheckedChange = { v -> onUpdate { it.copy(guideMode = v) } }
                    )
                    ToggleRow(
                        title = "Look before speaking",
                        hint = "The assistant says that something is done only after it has seen it on a fresh screenshot. Words it starts to say while its own action is still running are not played.",
                        checked = settings.lookBeforeSpeaking,
                        onCheckedChange = { v -> onUpdate { it.copy(lookBeforeSpeaking = v) } }
                    )
                }
            }

            // LONG TASKS
            item {
                SettingsSection("LONG TASKS") {
                    ToggleRow(
                        title = "Keep long tasks going on their own",
                        hint = "For a big job the assistant makes a to-do list. When it stops before the list is done, it is reminded of the next step; without this it waits for you.",
                        checked = settings.keepLongTasksGoing,
                        onCheckedChange = { v -> onUpdate { it.copy(keepLongTasksGoing = v) } }
                    )
                    SliderRow(
                        label = "Longest time for one task",
                        valueText = "${settings.maxTaskMinutes} min",
                        value = settings.maxTaskMinutes.toFloat(),
                        range = 5f..480f,
                        onValueChange = { v -> onUpdate { it.copy(maxTaskMinutes = v.toInt().coerceIn(5, 480)) } }
                    )
                    SliderRow(
                        label = "Longest time for watching the screen",
                        hint = "When you ask for something to be done whenever something new appears, the assistant watches the screen and acts on its own.",
                        valueText = "${settings.maxWatchMinutes} min",
                        value = settings.maxWatchMinutes.toFloat(),
                        range = 5f..480f,
                        onValueChange = { v -> onUpdate { it.copy(maxWatchMinutes = v.toInt().coerceIn(5, 480)) } }
                    )
                    ToggleRow(
                        title = "Quiet: no talking while apps and files are handled",
                        hint = "The assistant waits for quick tools (opening apps, files, the task list) instead of talking over them. Works when Thinking is Minimal.",
                        checked = settings.quietMode,
                        onCheckedChange = { v -> onUpdate { it.copy(quietMode = v) } }
                    )
                    LinkRow(label = "Reports", hint = "View saved Markdown task reports.", onClick = onOpenReports)
                }
            }

            // MEMORY AND ROUTINES
            item {
                SettingsSection("MEMORY AND ROUTINES") {
                    LinkRow(
                        label = "Memory and routines",
                        hint = "Manage saved facts and repeatable routines.",
                        onClick = onOpenMemory
                    )
                }
            }

            // TOUCH AND TYPING
            item {
                SettingsSection("TOUCH AND TYPING") {
                    EnumDropdownRow(
                        label = "Action speed",
                        selected = settings.actionSpeed,
                        options = ActionSpeed.entries,
                        textOf = { it.label },
                        onSelect = { v -> onUpdate { it.copy(actionSpeed = v) } }
                    )
                    SliderRow(
                        label = "Pointer speed",
                        valueText = String.format(Locale.US, "%.2f×", settings.pointerSpeed),
                        value = settings.pointerSpeed,
                        range = 0.25f..3.0f,
                        onValueChange = { v -> onUpdate { it.copy(pointerSpeed = v.coerceIn(0.25f, 3.0f)) } }
                    )
                    ToggleRow(
                        title = "Show the assistant's own pointer",
                        hint = "A coloured pointer shows where the assistant taps.",
                        checked = settings.showPointer,
                        onCheckedChange = { v -> onUpdate { it.copy(showPointer = v) } }
                    )
                    Column(
                        modifier = Modifier.alpha(if (settings.showPointer) 1f else 0.45f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        EnumDropdownRow(
                            label = "Pointer look",
                            selected = settings.pointerLook,
                            options = PointerLook.entries,
                            textOf = { it.label },
                            enabled = settings.showPointer,
                            onSelect = { v -> onUpdate { it.copy(pointerLook = v) } }
                        )
                        PointerLookPreviewRow(look = settings.pointerLook)
                    }
                    ToggleRow(
                        title = "Pull taps onto the control at or next to the point",
                        hint = "Uses the accessibility tree to find the exact rectangle of a button.",
                        checked = settings.snapTapsToControl,
                        onCheckedChange = { v -> onUpdate { it.copy(snapTapsToControl = v) } }
                    )
                    ToggleRow(
                        title = "Check every tap and re-aim the ones that miss",
                        hint = "When nothing changed after a tap, shows a zoomed view and re-taps.",
                        checked = settings.checkAndReaimTaps,
                        onCheckedChange = { v -> onUpdate { it.copy(checkAndReaimTaps = v) } }
                    )
                    ToggleRow(
                        title = "Stop when I touch the screen",
                        hint = "The assistant hands control back as soon as you touch the screen while it acts.",
                        checked = settings.stopOnUserTouch,
                        onCheckedChange = { v -> onUpdate { it.copy(stopOnUserTouch = v) } }
                    )
                    ToggleRow(
                        title = "Ask before closing apps",
                        hint = "Off: closes apps and tabs right away. Still asks when an app wants to save your work.",
                        checked = settings.askBeforeClosingApps,
                        onCheckedChange = { v -> onUpdate { it.copy(askBeforeClosingApps = v) } }
                    )
                    ToggleRow(
                        title = "Ask before deleting or paying",
                        hint = "Deleting/replacing files and pressing Pay, Buy or Place order wait until you say yes.",
                        checked = settings.askBeforeDeletingOrPaying,
                        onCheckedChange = { v -> onUpdate { it.copy(askBeforeDeletingOrPaying = v) } }
                    )
                }
            }

            // VOICE
            item {
                SettingsSection("VOICE") {
                    EnumDropdownRow(
                        label = "Speakers and microphone",
                        selected = settings.echoMode,
                        options = EchoMode.entries,
                        textOf = { it.label },
                        onSelect = { v -> onUpdate { it.copy(echoMode = v) } }
                    )
                    ToggleRow(
                        title = "I can interrupt the assistant by speaking",
                        hint = "With this off, the assistant finishes what it is saying.",
                        checked = settings.allowInterrupt,
                        enabled = settings.echoMode != EchoMode.SHUT_MIC,
                        onCheckedChange = { v -> onUpdate { it.copy(allowInterrupt = v) } }
                    )
                    EnumDropdownRow(
                        label = "Reply speed",
                        selected = settings.replySpeed,
                        options = ReplySpeed.entries,
                        textOf = { it.label },
                        onSelect = { v -> onUpdate { it.copy(replySpeed = v) } }
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = onTestMicrophone, enabled = !micTesting) {
                            Text(if (micTesting) "Listening (5 s)…" else "Test microphone")
                        }
                        if (micTesting) {
                            LinearProgressIndicator(
                                progress = { micTestLevel.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                            )
                        }
                        micTestMessage?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    ToggleRow(
                        title = "Use the headset or Bluetooth microphone when one is connected",
                        hint = "Prefers external audio input devices during sessions.",
                        checked = settings.useHeadsetOrBluetoothMic,
                        onCheckedChange = { v -> onUpdate { it.copy(useHeadsetOrBluetoothMic = v) } }
                    )
                    ToggleRow(
                        title = "Let Android clean up the microphone",
                        hint = "Adds Android's noise suppression and automatic gain. Takes effect the next time a session starts.",
                        checked = settings.androidAudioCleanup,
                        onCheckedChange = { v -> onUpdate { it.copy(androidAudioCleanup = v) } }
                    )
                }
            }

            // APP
            item {
                SettingsSection("APP") {
                    ToggleRow(
                        title = "Show the floating control bubble",
                        hint = "A small bar over other apps with Stop, Mute and Open app.",
                        checked = settings.showFloatingBubble,
                        onCheckedChange = { v -> onUpdate { it.copy(showFloatingBubble = v) } }
                    )
                    ToggleRow(
                        title = "Go to the home screen when the session starts",
                        hint = "Leaves Skydive Live so the assistant can act immediately.",
                        checked = settings.goHomeOnStart,
                        onCheckedChange = { v -> onUpdate { it.copy(goHomeOnStart = v) } }
                    )
                    EnumDropdownRow(
                        label = "Theme",
                        selected = settings.themeMode,
                        options = AppThemeMode.entries,
                        textOf = { it.label },
                        onSelect = { v -> onUpdate { it.copy(themeMode = v) } }
                    )
                    LinkRow(label = "Permissions", hint = "Open setup checklist and accessibility status.", onClick = onOpenPermissions)
                    LinkRow(label = "Share session log", hint = "Export session.log (secrets and typed text redacted).", onClick = onShareLog)
                }
            }

            item {
                Text(
                    "Connection and voice settings are read when a session starts. Stop and start the session to apply them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp)
        )
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    hint: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun ProfileField(
    label: String,
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        enabled = enabled,
        onValueChange = { onValueChange(it.take(AppSettings.MAX_PROFILE_FIELD)) },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    hint: String? = null,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun <T> EnumDropdownRow(
    label: String,
    selected: T,
    options: List<T>,
    textOf: (T) -> String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(textOf(selected), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { opt ->
                DropdownMenuItem(
                    text = { Text(textOf(opt)) },
                    onClick = {
                        open = false
                        onSelect(opt)
                    }
                )
            }
        }
    }
}

@Composable
private fun LinkRow(label: String, hint: String, onClick: () -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
    }
}
