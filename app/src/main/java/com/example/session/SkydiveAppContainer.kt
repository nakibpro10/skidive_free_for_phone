package com.example.session

import android.content.Context
import com.example.data.MemoryStore
import com.example.data.ReportStore
import com.example.data.SessionLogger
import com.example.data.SettingsRepository
import java.io.File

object SkydiveAppContainer {
    @Volatile
    private var settingsRepo: SettingsRepository? = null

    @Volatile
    private var memoryStore: MemoryStore? = null

    @Volatile
    private var reportStore: ReportStore? = null

    @Volatile
    private var logger: SessionLogger? = null

    fun settings(context: Context): SettingsRepository =
        settingsRepo ?: synchronized(this) {
            settingsRepo ?: SettingsRepository(context.applicationContext).also { settingsRepo = it }
        }

    fun memory(context: Context): MemoryStore =
        memoryStore ?: synchronized(this) {
            memoryStore ?: MemoryStore(File(context.applicationContext.filesDir, "memory.json"))
                .also { memoryStore = it }
        }

    fun reports(context: Context): ReportStore =
        reportStore ?: synchronized(this) {
            reportStore ?: ReportStore(context.applicationContext).also { reportStore = it }
        }

    fun logger(context: Context): SessionLogger =
        logger ?: synchronized(this) {
            logger ?: SessionLogger(File(context.applicationContext.filesDir, "logs"))
                .also { logger = it }
        }
}
