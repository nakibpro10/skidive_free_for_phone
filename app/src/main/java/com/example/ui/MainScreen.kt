package com.example.ui

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TaskReportItem
import com.example.session.ChatItem
import com.example.session.ConnectionStatus
import com.example.session.LongTaskState
import com.example.session.NoticeKind
import com.example.session.PreviewState
import com.example.session.SessionUiState
import com.example.session.TaskStatus
import com.example.session.WatchState
import com.example.ui.theme.StatusConnected
import com.example.ui.theme.StatusConnecting
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusIdle
import com.example.ui.theme.WarningAmber

@Composable
fun MainScreen(
    state: SessionUiState,
    onStartVoice: () -> Unit,
    onEndSession: () -> Unit,
    onOpenSettings: () -> Unit,
    onSendText: (String) -> Unit,
    onToggleMute: () -> Unit,
    onStopAction: () -> Unit,
    onPauseResumeTask: () -> Unit,
    onCancelTask: () -> Unit,
    onOpenReport: (TaskReportItem) -> Unit,
    onCloseTaskCard: () -> Unit,
    onStopWatching: () -> Unit
) {
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE
    var previewExpanded by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            TopSessionBar(
                state = state,
                onOpenSettings = onOpenSettings,
                onStartVoice = onStartVoice,
                onEndSession = onEndSession
            )

            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1.3f).fillMaxHeight()) {
                        state.watch?.let { WatchBanner(it, onStopWatching) }
                        state.task?.let {
                            TaskCard(
                                task = it,
                                onPauseResume = onPauseResumeTask,
                                onCancel = onCancelTask,
                                onOpenReport = onOpenReport,
                                onClose = onCloseTaskCard
                            )
                        }
                        ChatList(
                            items = state.chatItems,
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        )
                        LiveMetersRow(state.micLevel, state.assistantLevel)
                    }
                    Column(
                        modifier = Modifier
                            .weight(0.9f)
                            .fillMaxHeight()
                            .padding(vertical = 8.dp)
                    ) {
                        PreviewSection(
                            preview = state.preview,
                            expanded = true,
                            onToggle = { previewExpanded = !previewExpanded },
                            alwaysExpanded = true
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.watch?.let { WatchBanner(it, onStopWatching) }
                    state.task?.let {
                        TaskCard(
                            task = it,
                            onPauseResume = onPauseResumeTask,
                            onCancel = onCancelTask,
                            onOpenReport = onOpenReport,
                            onClose = onCloseTaskCard
                        )
                    }
                    ChatList(
                        items = state.chatItems,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                    PreviewSection(
                        preview = state.preview,
                        expanded = previewExpanded,
                        onToggle = { previewExpanded = !previewExpanded },
                        alwaysExpanded = false
                    )
                    LiveMetersRow(state.micLevel, state.assistantLevel)
                }
            }

            BottomInputBar(
                sessionRunning = state.sessionRunning,
                muted = state.muted,
                actingOrSpeaking = state.assistantActing || state.assistantSpeaking,
                onSendText = onSendText,
                onToggleMute = onToggleMute,
                onStopAction = onStopAction
            )
        }
    }
}

@Composable
private fun TopSessionBar(
    state: SessionUiState,
    onOpenSettings: () -> Unit,
    onStartVoice: () -> Unit,
    onEndSession: () -> Unit
) {
    val dotColor = when (state.status) {
        ConnectionStatus.DISCONNECTED -> StatusIdle
        ConnectionStatus.CONNECTING, ConnectionStatus.RECONNECTING -> StatusConnecting
        ConnectionStatus.LIVE -> StatusConnected
        ConnectionStatus.ERROR -> StatusError
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Skydive Live",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = dotColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = state.status.badge,
                            style = MaterialTheme.typography.labelSmall,
                            color = dotColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = "Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.sessionRunning) {
                    Button(
                        onClick = onEndSession,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StatusError,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("end_session_button")
                    ) {
                        Text("End session", maxLines = 1)
                    }
                } else {
                    Button(
                        onClick = onStartVoice,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("start_voice_button")
                    ) {
                        Text("Start voice", maxLines = 1)
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        }
    }
}

@Composable
private fun WatchBanner(watch: WatchState, onStopWatching: () -> Unit) {
    val elapsedMin = ((System.currentTimeMillis() - watch.startedAtMs).coerceAtLeast(0L)) / 60_000L
    val place = if (watch.appPackage == null) "The whole screen" else "\"${watch.appLabel ?: watch.appPackage}\""
    val pausedSuffix = if (watch.pausedNotInFront && watch.appPackage != null) {
        " · paused: ${watch.appLabel ?: watch.appPackage} is not in front"
    } else ""
    val statusLine = "$place · $elapsedMin of ${watch.limitMinutes} min · woken ${watch.wakes} times · acted ${watch.acted} times$pausedSuffix"

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Watching the screen", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primary) {
                    Text(
                        "Acts on its own",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                TextButton(onClick = onStopWatching, modifier = Modifier.testTag("stop_watching_button")) {
                    Text("Stop watching")
                }
            }
            Text(watch.goal, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(statusLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun TaskCard(
    task: LongTaskState,
    onPauseResume: () -> Unit,
    onCancel: () -> Unit,
    onOpenReport: (TaskReportItem) -> Unit,
    onClose: () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(true) }
    var notesExpanded by rememberSaveable { mutableStateOf(false) }

    val statusText = when (task.status) {
        TaskStatus.RUNNING -> "Working"
        TaskStatus.WAITING -> "Waiting for your answer: \"${task.statusReason}\""
        TaskStatus.PAUSED -> "Paused (${task.statusReason})"
        TaskStatus.DONE -> "Done"
        TaskStatus.FAILED -> "Could not finish"
    }
    val workedMin = (task.secondsWorked / 60L).toInt()
    val isFinished = task.status == TaskStatus.DONE || task.status == TaskStatus.FAILED

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(task.goal, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(statusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "Collapse task" else "Expand task"
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    task.steps.forEach { step ->
                        Text(
                            text = "${step.state.mark}  ${step.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (task.notes.isNotEmpty()) {
                        Text(
                            text = if (notesExpanded) "Hide notes (${task.notes.size})" else "Notes (${task.notes.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { notesExpanded = !notesExpanded }.padding(vertical = 4.dp)
                        )
                        if (notesExpanded) {
                            task.notes.forEach { n ->
                                Text("• $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    Text(
                        "Time worked: $workedMin min",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isFinished) {
                            task.savedReport?.let { rep ->
                                Button(onClick = { onOpenReport(rep) }) {
                                    Text("Open report")
                                }
                            }
                            OutlinedButton(onClick = onClose) { Text("Close") }
                        } else {
                            OutlinedButton(onClick = onPauseResume) {
                                Icon(
                                    if (task.status == TaskStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (task.status == TaskStatus.PAUSED) "Resume" else "Pause")
                            }
                            TextButton(onClick = onCancel) {
                                Text("Cancel task", color = StatusError)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatList(items: List<ChatItem>, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(items.size) {
        if (items.isNotEmpty()) listState.animateScrollToItem(items.lastIndex)
    }

    if (items.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Forum,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                )
                Text(
                    "Tap Start voice and speak in Bangla, Banglish, or English.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        contentPadding = PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(items, key = { it.id }) { item ->
            when (item) {
                is ChatItem.UserMessage -> UserBubble(item.text)
                is ChatItem.AssistantMessage -> AssistantBubble(item.text)
                is ChatItem.Notice -> NoticeRow(item.text, item.kind)
                is ChatItem.ToolCard -> ToolCardRow(item)
            }
        }
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun AssistantBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Surface(
            shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
    }
}

@Composable
private fun NoticeRow(text: String, kind: NoticeKind) {
    val color = when (kind) {
        NoticeKind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
        NoticeKind.WARNING -> WarningAmber
        NoticeKind.ERROR -> StatusError
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun ToolCardRow(item: ChatItem.ToolCard) {
    var expanded by remember(item.id) { mutableStateOf(!item.ok) }
    val badgeColor = if (item.ok) StatusConnected else StatusError

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, if (item.ok) MaterialTheme.colorScheme.outline else StatusError.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.clickable { expanded = !expanded }.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(item.toolName, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(6.dp), color = badgeColor.copy(alpha = 0.16f)) {
                    Text(
                        if (item.ok) "ok" else "failed",
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text("${item.durationMs} ms", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(
                    if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Arguments", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            item.argsPrettyJson,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                    Text("Result", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(item.resultText, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun PreviewSection(
    preview: PreviewState,
    expanded: Boolean,
    onToggle: () -> Unit,
    alwaysExpanded: Boolean
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(enabled = !alwaysExpanded) { onToggle() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("What the assistant sees", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (!alwaysExpanded) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Collapse preview" else "Expand preview"
                    )
                }
            }
            AnimatedVisibility(visible = expanded || alwaysExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val bmp = preview.bitmap
                    if (bmp != null) {
                        val ratio = (preview.width.toFloat() / preview.height.coerceAtLeast(1)).coerceIn(0.4f, 2.2f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Latest screen frame sent to Gemini",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            // Red crosshair markers at acted-on points
                            if (preview.actedPoints.isNotEmpty()) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    preview.actedPoints.forEach { pt ->
                                        val px = (pt.x / 1000.0).toFloat() * size.width
                                        val py = (pt.y / 1000.0).toFloat() * size.height
                                        val arm = 12.dp.toPx()
                                        drawCircle(StatusError, 8.dp.toPx(), Offset(px, py), style = Stroke(2.dp.toPx()))
                                        drawLine(StatusError, Offset(px - arm, py), Offset(px + arm, py), 2.dp.toPx())
                                        drawLine(StatusError, Offset(px, py - arm), Offset(px, py + arm), 2.dp.toPx())
                                    }
                                }
                            }
                        }
                        val actedStr = if (preview.actedPoints.isEmpty()) "" else {
                            " · Acted on: " + preview.actedPoints.joinToString(" ") { "(${it.x.toInt()}, ${it.y.toInt()})" }
                        }
                        Text(
                            "${preview.width} x ${preview.height} pixels · ${preview.captureMs} ms to capture$actedStr",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(100.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Frames appear here while a session runs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveMetersRow(micLevel: Float, assistantLevel: Float) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Microphone", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(
                progress = { micLevel.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = StatusConnected,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Assistant's voice", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(
                progress = { assistantLevel.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}

@Composable
private fun BottomInputBar(
    sessionRunning: Boolean,
    muted: Boolean,
    actingOrSpeaking: Boolean,
    onSendText: (String) -> Unit,
    onToggleMute: () -> Unit,
    onStopAction: () -> Unit
) {
    var draft by rememberSaveable { mutableStateOf("") }

    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 4.dp) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = sessionRunning,
                    placeholder = { Text("Type to the assistant…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.weight(1f).testTag("chat_input")
                )
                IconButton(
                    onClick = {
                        if (draft.isNotBlank()) {
                            onSendText(draft)
                            draft = ""
                        }
                    },
                    enabled = sessionRunning && draft.isNotBlank(),
                    modifier = Modifier.testTag("send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
                IconButton(
                    onClick = onToggleMute,
                    enabled = sessionRunning,
                    modifier = Modifier.testTag("mute_button")
                ) {
                    Icon(
                        imageVector = if (muted) Icons.Filled.MicOff else Icons.Filled.Mic,
                        contentDescription = if (muted) "Unmute" else "Mute",
                        tint = if (muted) StatusError else MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onStopAction,
                    enabled = sessionRunning,
                    modifier = Modifier.testTag("stop_action_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Stop,
                        contentDescription = "Stop",
                        tint = if (actingOrSpeaking) StatusError else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Text(
                text = "Stop any time: ■ on the floating bubble, in the notification, or here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp)
            )
        }
    }
}
