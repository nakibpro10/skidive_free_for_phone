package com.example.session

import android.graphics.Bitmap
import com.example.data.TaskReportItem
import com.example.screen.GridPoint

enum class ConnectionStatus(val badge: String) {
    DISCONNECTED("Not connected"),
    CONNECTING("Connecting…"),
    LIVE("Live"),
    RECONNECTING("Reconnecting…"),
    ERROR("Error")
}

enum class NoticeKind { INFO, WARNING, ERROR }

sealed class ChatItem(val id: Long, val timestampMs: Long) {
    class UserMessage(
        id: Long,
        timestampMs: Long,
        val text: String
    ) : ChatItem(id, timestampMs)

    class AssistantMessage(
        id: Long,
        timestampMs: Long,
        val text: String
    ) : ChatItem(id, timestampMs)

    class Notice(
        id: Long,
        timestampMs: Long,
        val text: String,
        val kind: NoticeKind
    ) : ChatItem(id, timestampMs)

    class ToolCard(
        id: Long,
        timestampMs: Long,
        val toolName: String,
        val ok: Boolean,
        val durationMs: Long,
        val argsPrettyJson: String,
        val resultText: String
    ) : ChatItem(id, timestampMs)
}

enum class StepState(val mark: String, val tag: String) {
    TODO("○", "to do"),
    NOW("▶", "now"),
    DONE("✓", "done"),
    SKIPPED("–", "skipped")
}

data class TaskStep(
    val text: String,
    val state: StepState
)

enum class TaskStatus {
    RUNNING, WAITING, PAUSED, DONE, FAILED
}

data class LongTaskState(
    val goal: String,
    val steps: List<TaskStep>,
    val notes: List<String> = emptyList(),
    val status: TaskStatus = TaskStatus.RUNNING,
    val statusReason: String = "",
    val startedAtMs: Long = 0L,
    val secondsWorked: Long = 0L,
    val summary: String = "",
    val savedReport: TaskReportItem? = null
)

data class WatchState(
    val goal: String,
    val lookFor: String = "",
    val appPackage: String? = null,
    val appLabel: String? = null,
    val startedAtMs: Long = 0L,
    val limitMinutes: Int = 120,
    val wakes: Int = 0,
    val acted: Int = 0,
    val pausedNotInFront: Boolean = false
)

data class PreviewState(
    val bitmap: Bitmap? = null,
    val width: Int = 0,
    val height: Int = 0,
    val captureMs: Long = 0L,
    val actedPoints: List<GridPoint> = emptyList()
)

data class SessionUiState(
    val status: ConnectionStatus = ConnectionStatus.DISCONNECTED,
    val sessionRunning: Boolean = false,
    val muted: Boolean = false,
    val assistantSpeaking: Boolean = false,
    val assistantActing: Boolean = false,
    val micLevel: Float = 0f,
    val assistantLevel: Float = 0f,
    val chatItems: List<ChatItem> = emptyList(),
    val task: LongTaskState? = null,
    val watch: WatchState? = null,
    val preview: PreviewState = PreviewState(),
    val lastError: String? = null
)

object AppNotices {
    const val CONNECTED = "Connected. Say what you want done."
    const val RECONNECTING = "Reconnecting…"
    const val STOPPED = "Stopped. The assistant is waiting for you."
    const val SESSION_ENDED = "The session ended."
    const val USER_TOUCHED = "You touched the screen, so the assistant stopped and handed control back."
    const val SILENCE_WARNING = "The microphone sends only silence. Check that it is not muted or used by another app."
    const val TIMEOUT = "Gemini did not answer. Check the API key and the internet connection."

    fun watchLimitReached(minutes: Int) =
        "Stopped watching the screen after $minutes minutes (the limit in Settings > Long tasks)."

    fun taskLimitReached(minutes: Int) =
        "The task was paused after $minutes minutes (the limit in Settings > Long tasks)."
}
