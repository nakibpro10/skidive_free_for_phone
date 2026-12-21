package com.example.live

import java.util.Locale

data class ModelCapabilities(
    val asyncTools: Boolean,
    val thinkingLevel: Boolean,
    val languageCode: Boolean,
    val proactivity: Boolean,
    val contextUpdates: Boolean,
    val perFrameMediaResolution: Boolean
) {
    companion object {
        fun forModel(modelName: String): ModelCapabilities {
            val clean = modelName.trim()
                .removePrefix("models/")
                .lowercase(Locale.ROOT)
            return when {
                clean.startsWith("gemini-4-live") && !clean.contains("translate") -> ModelCapabilities(
                    asyncTools = true,
                    thinkingLevel = true,
                    languageCode = true,
                    proactivity = true,
                    contextUpdates = true,
                    perFrameMediaResolution = true
                )
                clean.startsWith("gemini-3.8-live") -> ModelCapabilities(
                    asyncTools = true,
                    thinkingLevel = false,
                    languageCode = true,
                    proactivity = false,
                    contextUpdates = false,
                    perFrameMediaResolution = false
                )
                else -> ModelCapabilities(
                    asyncTools = false,
                    thinkingLevel = false,
                    languageCode = false,
                    proactivity = false,
                    contextUpdates = false,
                    perFrameMediaResolution = false
                )
            }
        }
    }
}
