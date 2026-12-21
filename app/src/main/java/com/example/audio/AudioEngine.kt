package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Base64
import com.example.data.AppSettings
import com.example.data.EchoMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class AudioEngine(private val context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val running = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val isAssistantPlaying = AtomicBoolean(false)

    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var agc: AutomaticGainControl? = null

    private var audioTrack: AudioTrack? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var lastPlaybackEndMs: Long = 0L
    private var silenceWarningFired = false
    private var consecutiveZeroMs = 0L

    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()

    private val _assistantLevel = MutableStateFlow(0f)
    val assistantLevel: StateFlow<Float> = _assistantLevel.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private var currentSettings: AppSettings = AppSettings()
    private var onMicChunk: ((String) -> Unit)? = null
    private var onSilenceWarning: (() -> Unit)? = null
    private var onLocalSpeechJump: (() -> Unit)? = null
    private var lastSpeechJumpMs = 0L

    @SuppressLint("MissingPermission")
    fun start(
        settings: AppSettings,
        onChunk: (String) -> Unit,
        onSilenceWarning: () -> Unit,
        onLocalSpeechJump: () -> Unit
    ) {
        stop()
        currentSettings = settings
        this.onMicChunk = onChunk
        this.onSilenceWarning = onSilenceWarning
        this.onLocalSpeechJump = onLocalSpeechJump
        running.set(true)
        muted.set(false)
        silenceWarningFired = false
        consecutiveZeroMs = 0L

        setupPlayback(settings)
        setupCapture(settings)
    }

    fun setMuted(value: Boolean) {
        muted.set(value)
        if (value) {
            _micLevel.value = 0f
        }
    }

    fun isMuted(): Boolean = muted.get()

    private fun setupPlayback(settings: AppSettings) {
        val echoCancel = settings.echoMode == EchoMode.ECHO_CANCELLATION
        val minBuf = AudioTrack.getMinBufferSize(
            OUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(OUT_SAMPLE_RATE * 2 / 5)

        val usage = if (echoCancel) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT
        val contentType = if (echoCancel) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_SPEECH

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(contentType)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (echoCancel) {
            previousAudioMode = audioManager.mode
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            routeOutputForEchoCancel(settings.useHeadsetOrBluetoothMic)
        }
        track.play()
        audioTrack = track
    }

    @Suppress("DEPRECATION")
    private fun routeOutputForEchoCancel(preferHeadset: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val devices = audioManager.availableCommunicationDevices
            val target = if (preferHeadset) {
                devices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            } else {
                devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            }
            if (target != null) {
                runCatching { audioManager.setCommunicationDevice(target) }
            }
        } else {
            val hasHeadset = preferHeadset && (audioManager.isBluetoothScoOn || audioManager.isWiredHeadsetOn)
            audioManager.isSpeakerphoneOn = !hasHeadset
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupCapture(settings: AppSettings) {
        val source = if (settings.echoMode == EchoMode.ECHO_CANCELLATION) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        } else {
            MediaRecorder.AudioSource.MIC
        }
        val minBuf = AudioRecord.getMinBufferSize(
            IN_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(IN_CHUNK_BYTES * 4)

        val record = try {
            AudioRecord(source, IN_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
        } catch (_: Exception) {
            return
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return
        }

        if (settings.useHeadsetOrBluetoothMic) {
            val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            val headset = inputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (headset != null) {
                runCatching { record.setPreferredDevice(headset) }
            }
        }

        val sessionId = record.audioSessionId
        if (settings.echoMode == EchoMode.ECHO_CANCELLATION && AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }.getOrNull()
        }
        if (settings.androidAudioCleanup) {
            if (NoiseSuppressor.isAvailable()) {
                ns = runCatching { NoiseSuppressor.create(sessionId)?.apply { enabled = true } }.getOrNull()
            }
            if (AutomaticGainControl.isAvailable()) {
                agc = runCatching { AutomaticGainControl.create(sessionId)?.apply { enabled = true } }.getOrNull()
            }
        }

        audioRecord = record
        record.startRecording()

        recordThread = Thread({
            val buf = ByteArray(IN_CHUNK_BYTES)
            var smoothed = 0f
            while (running.get()) {
                val read = record.read(buf, 0, buf.size)
                if (read <= 0) continue

                val rms = computeRms(buf, read)
                smoothed = smoothed * 0.65f + rms * 0.35f

                if (muted.get()) {
                    _micLevel.value = 0f
                    consecutiveZeroMs = 0L
                    continue
                }

                // Silence detector: exactly zero for 5 s
                val allZero = (0 until read).all { buf[it].toInt() == 0 }
                if (allZero) {
                    consecutiveZeroMs += IN_CHUNK_MS
                    if (!silenceWarningFired && consecutiveZeroMs >= 5000L) {
                        silenceWarningFired = true
                        onSilenceWarning?.invoke()
                    }
                } else {
                    consecutiveZeroMs = 0L
                }

                _micLevel.value = smoothed.coerceIn(0f, 1f)

                val now = System.currentTimeMillis()
                if (smoothed > 0.14f && now - lastSpeechJumpMs > 2000L) {
                    lastSpeechJumpMs = now
                    onLocalSpeechJump?.invoke()
                }

                // Shut mic while speaking + 300 ms tail
                if (currentSettings.echoMode == EchoMode.SHUT_MIC) {
                    if (isAssistantPlaying.get() || (now - lastPlaybackEndMs) < 300L) {
                        continue
                    }
                }

                val chunk = if (read == buf.size) buf else buf.copyOf(read)
                val b64 = Base64.encodeToString(chunk, Base64.NO_WRAP)
                onMicChunk?.invoke(b64)
            }
        }, "SkydiveMicThread").apply { start() }
    }

    fun playPcm24k(base64Pcm: String) {
        val track = audioTrack ?: return
        val bytes = try {
            Base64.decode(base64Pcm, Base64.NO_WRAP)
        } catch (_: Exception) {
            return
        }
        if (bytes.isEmpty()) return
        isAssistantPlaying.set(true)
        _isSpeaking.value = true
        val rms = computeRms(bytes, bytes.size)
        _assistantLevel.value = (_assistantLevel.value * 0.4f + rms * 0.6f).coerceIn(0f, 1f)
        runCatching {
            if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                track.play()
            }
            track.write(bytes, 0, bytes.size)
        }
        lastPlaybackEndMs = System.currentTimeMillis()
    }

    fun markTurnEnded() {
        isAssistantPlaying.set(false)
        _isSpeaking.value = false
        _assistantLevel.value = 0f
        lastPlaybackEndMs = System.currentTimeMillis()
    }

    fun flushPlayback() {
        isAssistantPlaying.set(false)
        _isSpeaking.value = false
        _assistantLevel.value = 0f
        lastPlaybackEndMs = System.currentTimeMillis()
        val track = audioTrack ?: return
        runCatching {
            track.pause()
            track.flush()
            track.play()
        }
    }

    @Suppress("DEPRECATION")
    fun stop() {
        running.set(false)
        isAssistantPlaying.set(false)
        _isSpeaking.value = false
        _micLevel.value = 0f
        _assistantLevel.value = 0f

        recordThread?.join(500)
        recordThread = null

        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null

        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
        runCatching { agc?.release() }; agc = null

        runCatching {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null

        if (currentSettings.echoMode == EchoMode.ECHO_CANCELLATION) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { audioManager.clearCommunicationDevice() }
            } else {
                audioManager.isSpeakerphoneOn = false
            }
            runCatching { audioManager.mode = previousAudioMode }
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun runMicTest(
        durationMs: Long = 5000L,
        onLevel: (Float) -> Unit
    ): Pair<Boolean, String> {
        val minBuf = AudioRecord.getMinBufferSize(
            IN_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(IN_CHUNK_BYTES * 2)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                IN_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf
            )
        } catch (e: Exception) {
            return false to "Could not open microphone: ${e.message}"
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false to "Microphone could not initialize."
        }
        var maxRms = 0f
        try {
            record.startRecording()
            val buf = ByteArray(IN_CHUNK_BYTES)
            val endAt = System.currentTimeMillis() + durationMs
            while (System.currentTimeMillis() < endAt) {
                val read = record.read(buf, 0, buf.size)
                if (read > 0) {
                    val rms = computeRms(buf, read)
                    if (rms > maxRms) maxRms = rms
                    onLevel(rms.coerceIn(0f, 1f))
                }
                delay(40)
            }
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
            onLevel(0f)
        }
        return if (maxRms > 0.015f) {
            true to "The microphone hears you."
        } else {
            false to "The microphone hears nothing."
        }
    }

    companion object {
        const val IN_SAMPLE_RATE = 16000
        const val OUT_SAMPLE_RATE = 24000
        const val IN_CHUNK_MS = 40L
        const val IN_CHUNK_BYTES = 1280 // 16000 * 2 * 0.04

        fun computeRms(pcm16Le: ByteArray, length: Int): Float {
            val samples = length / 2
            if (samples <= 0) return 0f
            val bb = ByteBuffer.wrap(pcm16Le, 0, samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            var sumSq = 0.0
            for (i in 0 until samples) {
                val s = bb.short / 32768.0
                sumSq += s * s
            }
            return (sqrt(sumSq / samples) * 3.5).toFloat().coerceIn(0f, 1f)
        }
    }
}
