package com.example.live

import com.example.data.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

interface LiveSocketListener {
    fun onOpen()
    fun onMessage(events: List<ServerEvent>, rawText: String)
    fun onClosed(code: Int, reason: String)
    fun onFailure(error: Throwable, responseMessage: String?)
}

class GeminiLiveClient(
    private val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(15, TimeUnit.SECONDS)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()
) {
    private var webSocket: WebSocket? = null

    fun connect(apiKey: String, listener: LiveSocketListener) {
        disconnect(1000, "reconnecting")
        val url = LiveProtocol.buildWebSocketUrl(apiKey)
        val request = Request.Builder().url(url).build()
        webSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val events = LiveProtocol.parseServerMessage(text)
                listener.onMessage(events, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val text = bytes.utf8()
                val events = LiveProtocol.parseServerMessage(text)
                listener.onMessage(events, text)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                listener.onClosed(code, reason)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val respMsg = try {
                    response?.message
                } catch (_: Exception) {
                    null
                }
                listener.onFailure(t, respMsg)
            }
        })
    }

    fun send(text: String): Boolean {
        return webSocket?.send(text) == true
    }

    fun disconnect(code: Int = 1000, reason: String = "bye") {
        val ws = webSocket
        webSocket = null
        try {
            ws?.close(code, reason)
        } catch (_: Exception) {
            ws?.cancel()
        }
    }

    suspend fun testConnection(settings: AppSettings, timeoutMs: Long = 10_000L): Pair<Boolean, String> {
        val key = settings.apiKey.trim()
        if (key.isEmpty()) return false to "Enter an API key first."
        val result = CompletableDeferred<Pair<Boolean, String>>()
        val tempClient = GeminiLiveClient(okHttpClient)
        val setupJson = LiveProtocol.buildSetupMessage(
            settings = settings,
            systemInstruction = SystemInstructionBuilder.build(settings)
        ).toString()

        tempClient.connect(key, object : LiveSocketListener {
            override fun onOpen() {
                tempClient.send(setupJson)
            }

            override fun onMessage(events: List<ServerEvent>, rawText: String) {
                for (event in events) {
                    when (event) {
                        is ServerEvent.SetupComplete -> {
                            result.complete(true to "Connection works.")
                            tempClient.disconnect(1000, "test done")
                        }
                        is ServerEvent.Error -> {
                            result.complete(false to event.message)
                            tempClient.disconnect(1000, "test error")
                        }
                        else -> Unit
                    }
                }
            }

            override fun onClosed(code: Int, reason: String) {
                if (!result.isCompleted) {
                    val msg = reason.ifBlank { "Closed by server (code $code)." }
                    result.complete(false to msg)
                }
            }

            override fun onFailure(error: Throwable, responseMessage: String?) {
                if (!result.isCompleted) {
                    val msg = responseMessage?.takeIf { it.isNotBlank() }
                        ?: error.message
                        ?: "Connection failed."
                    result.complete(false to msg)
                }
            }
        })

        val outcome = withTimeoutOrNull(timeoutMs) { result.await() }
            ?: (false to "Timed out waiting for setupComplete. Check the API key and internet connection.")
        tempClient.disconnect(1000, "test done")
        return outcome
    }
}
