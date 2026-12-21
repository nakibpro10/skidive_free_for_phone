package com.example.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

class SessionLogger(private val logsDir: File?) {
    private val lock = Any()
    private var sessionStartMs: Long = System.currentTimeMillis()
    private val currentLogFile: File? get() = logsDir?.let { File(it, "session.log") }
    private val oldLogFile: File? get() = logsDir?.let { File(it, "session.old.log") }

    fun markSessionStart() {
        synchronized(lock) {
            sessionStartMs = System.currentTimeMillis()
            logLocked("=== Session started ===")
        }
    }

    fun log(message: String) {
        synchronized(lock) {
            logLocked(message)
        }
    }

    fun logToolCall(toolName: String, argsJson: String) {
        val redacted = redactToolArgs(toolName, argsJson)
        log("tool call: $toolName $redacted")
    }

    fun logToolResult(toolName: String, ok: Boolean, durationMs: Long, result: String) {
        val short = result.replace("\n", " ").take(300)
        val status = if (ok) "ok" else "failed"
        log("tool result: $toolName [$status, ${durationMs}ms] $short")
    }

    private fun logLocked(message: String) {
        val file = currentLogFile ?: return
        try {
            file.parentFile?.mkdirs()
            if (file.exists() && file.length() > MAX_LOG_BYTES) {
                val old = oldLogFile
                if (old != null) {
                    if (old.exists()) old.delete()
                    file.renameTo(old)
                }
            }
            val elapsedSec = ((System.currentTimeMillis() - sessionStartMs).coerceAtLeast(0L)) / 1000.0
            val line = String.format(Locale.US, "%.1f s  %s\n", elapsedSec, message)
            file.appendText(line, Charsets.UTF_8)
        } catch (_: Exception) {
            // Never crash on logging
        }
    }

    fun getLogFile(): File? = currentLogFile

    companion object {
        private const val MAX_LOG_BYTES = 2L * 1024L * 1024L
        private val REDACTED_TOOLS = setOf(
            "phone_actions", "write_text_file", "fill_form", "clipboard", "remember"
        )
        private val REDACTED_KEYS = setOf("text", "value", "fact")

        fun redactToolArgs(toolName: String, rawArgs: String): String {
            if (toolName !in REDACTED_TOOLS) return rawArgs.take(300)
            return try {
                val obj = JSONObject(rawArgs)
                redactJsonObject(obj)
                obj.toString().take(300)
            } catch (_: Exception) {
                "{redacted}"
            }
        }

        private fun redactJsonObject(obj: JSONObject) {
            val keys = obj.keys()
            val toRedact = mutableListOf<String>()
            while (keys.hasNext()) {
                val key = keys.next()
                if (key in REDACTED_KEYS && obj.has(key) && !obj.isNull(key)) {
                    toRedact.add(key)
                } else {
                    when (val v = obj.opt(key)) {
                        is JSONObject -> redactJsonObject(v)
                        is JSONArray -> redactJsonArray(v)
                    }
                }
            }
            for (k in toRedact) {
                val orig = obj.optString(k)
                obj.put(k, "<redacted ${orig.length} chars>")
            }
        }

        private fun redactJsonArray(arr: JSONArray) {
            for (i in 0 until arr.length()) {
                when (val v = arr.opt(i)) {
                    is JSONObject -> redactJsonObject(v)
                    is JSONArray -> redactJsonArray(v)
                }
            }
        }

        fun shareLog(context: Context, logger: SessionLogger) {
            val file = logger.getLogFile() ?: return
            if (!file.exists()) {
                logger.log("Log shared (empty session log)")
            }
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Skydive Live session log")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Share session log").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }
}
