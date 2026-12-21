package com.example.data

import android.content.Context
import android.content.Intent
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileToolsManager(private val context: Context) {
    private val storageRoot = File("/storage/emulated/0").canonicalFile
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    private fun noPermissionMessage(): String =
        "File access is not allowed yet. Ask the user to allow \"All files access\" for Skydive Live (Settings > Permissions in the app)."

    private fun resolveInsideStorage(rawPath: String): File? {
        if (rawPath.isBlank()) return null
        val file = File(rawPath.trim()).canonicalFile
        val rootPath = storageRoot.path
        return if (file.path == rootPath || file.path.startsWith("$rootPath/")) file else null
    }

    fun fileExists(rawPath: String): Boolean {
        if (!hasAllFilesAccess()) return false
        return resolveInsideStorage(rawPath)?.exists() == true
    }

    fun listFolder(path: String): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val dir = resolveInsideStorage(path.ifBlank { storageRoot.path })
            ?: return false to "Path must be inside /storage/emulated/0."
        if (!dir.exists()) return false to "Folder does not exist: ${dir.path}"
        if (!dir.isDirectory) return false to "Not a folder: ${dir.path}"
        val items = dir.listFiles().orEmpty().sortedWith(
            compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) }
        )
        if (items.isEmpty()) return true to "Folder ${dir.path} is empty."
        val sb = StringBuilder("Contents of ${dir.path} (${items.size} items):\n")
        items.take(200).forEach { f ->
            val kind = if (f.isDirectory) "[DIR]" else "${formatSize(f.length())}"
            val modified = dateFormat.format(Date(f.lastModified()))
            sb.appendLine("- ${f.name} ($kind, $modified)")
        }
        if (items.size > 200) sb.appendLine("... (${items.size - 200} more)")
        return true to sb.toString().trimEnd()
    }

    fun searchFiles(folder: String, query: String, recursive: Boolean): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return false to "search_files needs a non-empty query."
        val start = resolveInsideStorage(folder.ifBlank { storageRoot.path })
            ?: return false to "Path must be inside /storage/emulated/0."
        if (!start.exists() || !start.isDirectory) {
            return false to "Folder does not exist: ${start.path}"
        }
        val matches = mutableListOf<File>()
        fun walk(dir: File) {
            if (matches.size >= 200) return
            val children = dir.listFiles() ?: return
            for (c in children) {
                if (matches.size >= 200) return
                if (c.name.lowercase(Locale.ROOT).contains(q)) {
                    matches.add(c)
                }
                if (recursive && c.isDirectory) {
                    walk(c)
                }
            }
        }
        walk(start)
        if (matches.isEmpty()) return true to "No files or folders matching \"$query\" found in ${start.path}."
        val sb = StringBuilder("Found ${matches.size} match(es) for \"$query\":\n")
        matches.forEach { f ->
            val kind = if (f.isDirectory) "[DIR]" else formatSize(f.length())
            sb.appendLine("- ${f.path} ($kind)")
        }
        return true to sb.toString().trimEnd()
    }

    fun readTextFile(path: String, maxChars: Int = 20000): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val file = resolveInsideStorage(path)
            ?: return false to "Path must be inside /storage/emulated/0."
        if (!file.exists()) return false to "File does not exist: ${file.path}"
        if (file.isDirectory) return false to "Path is a folder, not a file: ${file.path}"
        val limit = maxChars.coerceIn(100, 100000)
        val content = runCatching { file.readText(Charsets.UTF_8) }.getOrElse {
            return false to "Could not read ${file.path}: ${it.message}"
        }
        val truncated = content.length > limit
        val text = if (truncated) content.take(limit) + "\n... (truncated)" else content
        return true to text
    }

    fun writeTextFile(path: String, text: String, append: Boolean): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val file = resolveInsideStorage(path)
            ?: return false to "Path must be inside /storage/emulated/0."
        return try {
            file.parentFile?.mkdirs()
            if (append) {
                file.appendText(text, Charsets.UTF_8)
                true to "Appended ${text.length} characters to ${file.path}."
            } else {
                file.writeText(text, Charsets.UTF_8)
                true to "Wrote ${text.length} characters to ${file.path}."
            }
        } catch (e: Exception) {
            false to "Could not write ${file.path}: ${e.message}"
        }
    }

    fun createFolder(path: String): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val dir = resolveInsideStorage(path)
            ?: return false to "Path must be inside /storage/emulated/0."
        if (dir.exists()) {
            return if (dir.isDirectory) true to "Folder already exists: ${dir.path}"
            else false to "A file already exists at ${dir.path}"
        }
        return if (dir.mkdirs()) true to "Created folder ${dir.path}"
        else false to "Could not create folder ${dir.path}"
    }

    fun copyPath(from: String, to: String): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val src = resolveInsideStorage(from) ?: return false to "Source path must be inside /storage/emulated/0."
        val dst = resolveInsideStorage(to) ?: return false to "Destination path must be inside /storage/emulated/0."
        if (!src.exists()) return false to "Source does not exist: ${src.path}"
        return try {
            if (src.isDirectory) {
                src.copyRecursively(dst, overwrite = true)
            } else {
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
            true to "Copied ${src.path} to ${dst.path}."
        } catch (e: Exception) {
            false to "Copy failed: ${e.message}"
        }
    }

    fun movePath(from: String, to: String): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        val src = resolveInsideStorage(from) ?: return false to "Source path must be inside /storage/emulated/0."
        val dst = resolveInsideStorage(to) ?: return false to "Destination path must be inside /storage/emulated/0."
        if (!src.exists()) return false to "Source does not exist: ${src.path}"
        return try {
            dst.parentFile?.mkdirs()
            if (src.renameTo(dst)) {
                true to "Moved ${src.path} to ${dst.path}."
            } else {
                if (src.isDirectory) src.copyRecursively(dst, overwrite = true)
                else src.copyTo(dst, overwrite = true)
                src.deleteRecursively()
                true to "Moved ${src.path} to ${dst.path}."
            }
        } catch (e: Exception) {
            false to "Move failed: ${e.message}"
        }
    }

    fun deletePath(path: String, confirm: Boolean, recursive: Boolean): Pair<Boolean, String> {
        if (!hasAllFilesAccess()) return false to noPermissionMessage()
        if (!confirm) return false to "delete_path requires confirm = true after the user clearly agrees."
        val target = resolveInsideStorage(path) ?: return false to "Path must be inside /storage/emulated/0."
        if (!target.exists()) return false to "Path does not exist: ${target.path}"
        if (target.path == storageRoot.path) return false to "Refused: cannot delete storage root."
        if (target.isDirectory && !recursive) {
            return false to "${target.path} is a folder. Pass recursive = true to delete it."
        }
        return try {
            val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (ok) true to "Deleted ${target.path}." else false to "Could not delete ${target.path}."
        } catch (e: Exception) {
            false to "Delete failed: ${e.message}"
        }
    }

    fun openPath(rawPath: String): Pair<Boolean, String> {
        val file = resolveInsideStorage(rawPath)
            ?: return false to "Path must be inside /storage/emulated/0."
        if (!file.exists()) return false to "File does not exist: ${file.path}"
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val ext = file.extension.lowercase(Locale.ROOT)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true to "Opened ${file.name}."
        } catch (e: Exception) {
            false to "No app could open ${file.name}: ${e.message}"
        }
    }

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
