package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TaskReportItem(
    val id: String,
    val title: String,
    val fileName: String,
    val finishedAt: Long,
    val content: String,
    val uriString: String? = null
)

class ReportStore(private val context: Context) {
    private val localDir = File(context.filesDir, "reports")

    suspend fun saveReport(
        goal: String,
        success: Boolean,
        summary: String,
        stepsMarkdown: String,
        notesMarkdown: String,
        minutesWorked: Int
    ): TaskReportItem = withContext(Dispatchers.IO) {
        val now = Date()
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(now)
        val finishedStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(now)
        val slug = goal.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}]+"""), "-")
            .trim('-')
            .take(40)
            .ifEmpty { "task" }
        val fileName = "$stamp-$slug.md"
        val resultLabel = if (success) "Completed" else "Could not finish"
        val markdown = buildString {
            appendLine("# $goal")
            appendLine()
            appendLine("- Result: $resultLabel")
            appendLine("- Finished: $finishedStr")
            appendLine("- Time worked: $minutesWorked min")
            appendLine()
            appendLine("## Result")
            appendLine(summary.ifBlank { "(no summary)" })
            appendLine()
            appendLine("## Steps")
            appendLine(stepsMarkdown.ifBlank { "(no steps)" })
            appendLine()
            appendLine("## Notes")
            appendLine(notesMarkdown.ifBlank { "(none)" })
        }

        // Save internal copy for reliable in-app listing and viewing
        localDir.mkdirs()
        val localFile = File(localDir, fileName)
        localFile.writeText(markdown, Charsets.UTF_8)

        // Also save to Documents/SkydiveLive/reports via MediaStore (no permission needed on API 30+)
        var mediaUri: Uri? = null
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/markdown")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOCUMENTS}/SkydiveLive/reports"
                )
            }
            mediaUri = context.contentResolver.insert(
                MediaStore.Files.getContentUri("external"),
                values
            )
            if (mediaUri != null) {
                context.contentResolver.openOutputStream(mediaUri)?.use { out ->
                    out.write(markdown.toByteArray(Charsets.UTF_8))
                }
            }
        } catch (_: Exception) {
            // Keep internal copy even if MediaStore fails
        }

        TaskReportItem(
            id = fileName,
            title = goal,
            fileName = fileName,
            finishedAt = now.time,
            content = markdown,
            uriString = mediaUri?.toString()
        )
    }

    suspend fun listReports(): List<TaskReportItem> = withContext(Dispatchers.IO) {
        if (!localDir.exists()) return@withContext emptyList()
        localDir.listFiles { f -> f.extension.equals("md", ignoreCase = true) }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { file ->
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
                val title = text.lineSequence()
                    .firstOrNull { it.startsWith("# ") }
                    ?.removePrefix("# ")
                    ?.trim()
                    .orEmpty()
                    .ifEmpty { file.nameWithoutExtension }
                TaskReportItem(
                    id = file.name,
                    title = title,
                    fileName = file.name,
                    finishedAt = file.lastModified(),
                    content = text
                )
            }
    }

    fun shareReport(report: TaskReportItem) {
        localDir.mkdirs()
        val file = File(localDir, report.fileName)
        if (!file.exists()) {
            file.writeText(report.content, Charsets.UTF_8)
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/markdown"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, report.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share report").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
