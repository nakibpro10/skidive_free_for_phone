package com.example.live

import com.example.data.AppSettings
import com.example.data.FrameDetailMode
import com.example.data.ThinkingLevel
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class IncomingToolCall(
    val id: String,
    val name: String,
    val args: JSONObject
)

sealed class ServerEvent {
    data object SetupComplete : ServerEvent()
    data class AudioChunk(val base64Pcm: String) : ServerEvent()
    data class ModelText(val text: String) : ServerEvent()
    data class OutputTranscription(val text: String) : ServerEvent()
    data class InputTranscription(val text: String) : ServerEvent()
    data object Interrupted : ServerEvent()
    data object TurnComplete : ServerEvent()
    data class ToolCalls(val calls: List<IncomingToolCall>) : ServerEvent()
    data class ToolCallCancellation(val ids: List<String>) : ServerEvent()
    data class SessionResumption(val resumable: Boolean, val newHandle: String?) : ServerEvent()
    data class GoAway(val timeLeft: String?) : ServerEvent()
    data class UsageMetadata(val totalTokenCount: Int) : ServerEvent()
    data class VoiceActivity(val type: String) : ServerEvent()
    data class Error(val message: String) : ServerEvent()
}

object LiveProtocol {
    private const val WS_BASE =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    fun buildWebSocketUrl(apiKey: String): String {
        val encoded = URLEncoder.encode(apiKey.trim(), "UTF-8")
        return "$WS_BASE?key=$encoded"
    }

    fun buildSetupMessage(
        settings: AppSettings,
        systemInstruction: String,
        resumptionHandle: String? = null
    ): JSONObject {
        val modelName = settings.effectiveModel
        val caps = ModelCapabilities.forModel(modelName)

        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray(listOf("AUDIO")))
            .put(
                "mediaResolution",
                if (settings.frameDetailMode == FrameDetailMode.LOW) "MEDIA_RESOLUTION_LOW"
                else "MEDIA_RESOLUTION_HIGH"
            )

        // speechConfig: only when Voice is set, or Voice language is set and supported
        val voice = settings.voice.trim()
        val lang = settings.voiceLanguage.trim()
        val includeVoice = voice.isNotEmpty()
        val includeLang = lang.isNotEmpty() && caps.languageCode
        if (includeVoice || includeLang) {
            val speechConfig = JSONObject()
            if (includeVoice) {
                speechConfig.put(
                    "voiceConfig",
                    JSONObject().put(
                        "prebuiltVoiceConfig",
                        JSONObject().put("voiceName", voice)
                    )
                )
            }
            if (includeLang) {
                speechConfig.put("languageCode", lang)
            }
            generationConfig.put("speechConfig", speechConfig)
        }

        // thinkingConfig: only when supported
        if (caps.thinkingLevel) {
            generationConfig.put(
                "thinkingConfig",
                JSONObject().put("thinkingLevel", settings.thinkingLevel.apiValue)
            )
        }

        val setup = JSONObject()
            .put("model", if (modelName.startsWith("models/")) modelName else "models/$modelName")
            .put("generationConfig", generationConfig)
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
            .put(
                "tools",
                JSONArray().put(
                    JSONObject().put(
                        "functionDeclarations",
                        ToolDeclarations.buildDeclarationsArray(settings, caps)
                    )
                )
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))

        val resumptionObj = JSONObject()
        if (!resumptionHandle.isNullOrBlank()) {
            resumptionObj.put("handle", resumptionHandle)
        }
        setup.put("sessionResumption", resumptionObj)

        // realtimeInputConfig
        val realtimeInputConfig = JSONObject()
        if (!settings.canUserInterrupt) {
            realtimeInputConfig.put("activityHandling", "NO_INTERRUPTION")
        }
        val silenceMs = settings.replySpeed.silenceDurationMs
        val endSens = settings.replySpeed.endSensitivity
        if (silenceMs != null && endSens != null) {
            realtimeInputConfig.put(
                "automaticActivityDetection",
                JSONObject()
                    .put("silenceDurationMs", silenceMs)
                    .put("endOfSpeechSensitivity", endSens)
            )
        }
        if (realtimeInputConfig.length() > 0) {
            setup.put("realtimeInputConfig", realtimeInputConfig)
        }

        // proactivity: only for gemini-4-live with toggle ON
        if (caps.proactivity && settings.proactiveCommenting) {
            setup.put(
                "proactivity",
                JSONObject()
                    .put("proactiveAudio", true)
                    .put("proactiveVideo", true)
            )
        }

        return JSONObject().put("setup", setup)
    }

    fun buildAudioChunk(base64Pcm: String): String =
        JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("data", base64Pcm)
                    .put("mimeType", "audio/pcm;rate=16000")
            )
        ).toString()

    fun buildAudioStreamEnd(): String =
        JSONObject().put(
            "realtimeInput",
            JSONObject().put("audioStreamEnd", true)
        ).toString()

    fun buildVideoFrame(base64Jpeg: String, light: Boolean): String {
        val realtime = JSONObject().put(
            "video",
            JSONObject()
                .put("data", base64Jpeg)
                .put("mimeType", "image/jpeg")
        )
        if (light) {
            realtime.put("mediaResolution", "MEDIA_RESOLUTION_LOW")
        }
        return JSONObject().put("realtimeInput", realtime).toString()
    }

    fun buildTextMessage(text: String): String =
        JSONObject().put(
            "realtimeInput",
            JSONObject().put("text", text)
        ).toString()

    fun buildZoomPictureTurn(promptText: String, base64Jpeg: String): String {
        val parts = JSONArray()
            .put(JSONObject().put("text", promptText))
            .put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", base64Jpeg)
                )
            )
        val turn = JSONObject()
            .put("role", "user")
            .put("parts", parts)
        return JSONObject().put(
            "clientContent",
            JSONObject()
                .put("turns", JSONArray().put(turn))
                .put("turnComplete", true)
        ).toString()
    }

    fun buildToolResponse(
        callId: String,
        toolName: String,
        resultText: String,
        settings: AppSettings,
        caps: ModelCapabilities
    ): String {
        val responseObj = JSONObject().put("result", resultText)
        val behavior = ToolDeclarations.behaviorFor(toolName, settings, caps)
        if (caps.asyncTools &&
            settings.thinkingLevel == ThinkingLevel.MINIMAL &&
            behavior == "NON_BLOCKING"
        ) {
            val scheduling = if (toolName in ToolDeclarations.DRAWING_TOOLS) "SILENT" else "WHEN_IDLE"
            responseObj.put("scheduling", scheduling)
        }
        val funcResp = JSONObject()
            .put("id", callId)
            .put("name", toolName)
            .put("response", responseObj)
        return JSONObject().put(
            "toolResponse",
            JSONObject().put("functionResponses", JSONArray().put(funcResp))
        ).toString()
    }

    fun buildContextUpdate(systemInstruction: String): String =
        JSONObject().put(
            "contextUpdate",
            JSONObject().put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        ).toString()

    fun parseServerMessage(rawJson: String): List<ServerEvent> {
        val events = mutableListOf<ServerEvent>()
        val root = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return events
        }

        if (root.has("setupComplete")) {
            events.add(ServerEvent.SetupComplete)
        }

        root.optJSONObject("error")?.let { err ->
            val msg = err.optString("message").ifBlank { err.toString() }
            events.add(ServerEvent.Error(msg))
        }

        root.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted", false)) {
                events.add(ServerEvent.Interrupted)
            }
            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    part.optJSONObject("inlineData")?.let { inline ->
                        val data = inline.optString("data")
                        if (data.isNotEmpty()) {
                            events.add(ServerEvent.AudioChunk(data))
                        }
                    }
                    if (part.has("text") && !part.isNull("text")) {
                        val txt = part.optString("text")
                        if (txt.isNotEmpty()) {
                            events.add(ServerEvent.ModelText(txt))
                        }
                    }
                }
            }
            sc.optJSONObject("outputTranscription")?.optString("text")?.let { txt ->
                if (txt.isNotEmpty()) events.add(ServerEvent.OutputTranscription(txt))
            }
            sc.optJSONObject("inputTranscription")?.optString("text")?.let { txt ->
                if (txt.isNotEmpty()) events.add(ServerEvent.InputTranscription(txt))
            }
            val interactionIdle = sc.optString("interactionStatus").equals("IDLE", ignoreCase = true)
            if (sc.optBoolean("turnComplete", false) || interactionIdle) {
                events.add(ServerEvent.TurnComplete)
            }
        }

        root.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { arr ->
            val calls = mutableListOf<IncomingToolCall>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                val name = obj.optString("name")
                val args = obj.optJSONObject("args") ?: JSONObject()
                if (name.isNotEmpty()) {
                    calls.add(IncomingToolCall(id = id, name = name, args = args))
                }
            }
            if (calls.isNotEmpty()) events.add(ServerEvent.ToolCalls(calls))
        }

        root.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { arr ->
            val ids = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i)
                if (id.isNotEmpty()) ids.add(id)
            }
            if (ids.isNotEmpty()) events.add(ServerEvent.ToolCallCancellation(ids))
        }

        root.optJSONObject("sessionResumptionUpdate")?.let { upd ->
            val resumable = upd.optBoolean("resumable", false)
            val newHandle = upd.optString("newHandle").ifBlank { null }
            events.add(ServerEvent.SessionResumption(resumable, newHandle))
        }

        root.optJSONObject("goAway")?.let { ga ->
            events.add(ServerEvent.GoAway(ga.optString("timeLeft").ifBlank { null }))
        }

        root.optJSONObject("usageMetadata")?.let { usage ->
            if (usage.has("totalTokenCount")) {
                events.add(ServerEvent.UsageMetadata(usage.optInt("totalTokenCount")))
            }
        }

        root.optJSONObject("voiceActivity")?.optString("type")?.let { type ->
            if (type.isNotEmpty()) events.add(ServerEvent.VoiceActivity(type))
        }

        return events
    }

    fun isApiKeyError(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("api key") ||
            lower.contains("api_key") ||
            lower.contains("invalid key") ||
            lower.contains("permission_denied") && lower.contains("key")
    }
}
