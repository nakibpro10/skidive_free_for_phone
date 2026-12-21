package com.example.data

enum class FrameRateMode(val label: String, val intervalMs: Long?) {
    EVERY_SECOND("Every second (fastest the API allows)", 1000L),
    EVERY_2_SECONDS("Every 2 seconds", 2000L),
    AFTER_ACTIONS_ONLY("Only after actions", null)
}

enum class FrameDetailMode(val label: String) {
    AUTO("Auto (sharp while working, light while idle: fastest)"),
    LOW("Low (about 70 tokens a frame)"),
    HIGH("High (about 280 tokens a frame, reads small text)")
}

enum class ThinkingLevel(val label: String, val apiValue: String) {
    MINIMAL("Minimal (fastest)", "MINIMAL"),
    LOW("Low", "LOW"),
    MEDIUM("Medium", "MEDIUM"),
    HIGH("High (slowest, plans ahead)", "HIGH")
}

enum class ActionSpeed(val label: String, val pauseMs: Long, val pointerGlideMultiplier: Float) {
    DELIBERATE("Deliberate (easy to follow, slower)", 400L, 2.0f),
    BALANCED("Balanced", 150L, 1.0f),
    FAST("Fast (no pauses)", 0L, 0.0f)
}

enum class PointerLook(
    val label: String,
    val tipColor: Long,
    val tailColor: Long,
    val glowColor: Long?,
    val hasSparkles: Boolean,
    val isClassic: Boolean,
    val tapRingColor: Long,
    val longPressRingColor: Long
) {
    SKYDIVE(
        label = "Skydive (blue and violet, with an AI sparkle)",
        tipColor = 0xFF38BDF8L,
        tailColor = 0xFF7C3AEDL,
        glowColor = 0xFF818CF8L,
        hasSparkles = true,
        isClassic = false,
        tapRingColor = 0xFF38BDF8L,
        longPressRingColor = 0xFFEC4899L
    ),
    SUNSET(
        label = "Sunset (orange and pink)",
        tipColor = 0xFFFB923CL,
        tailColor = 0xFFEC4899L,
        glowColor = 0xFFF472B6L,
        hasSparkles = false,
        isClassic = false,
        tapRingColor = 0xFFFB923CL,
        longPressRingColor = 0xFFA855F7L
    ),
    MINT(
        label = "Mint (green and teal)",
        tipColor = 0xFF34D399L,
        tailColor = 0xFF0D9488L,
        glowColor = 0xFF5EEAD4L,
        hasSparkles = false,
        isClassic = false,
        tapRingColor = 0xFF34D399L,
        longPressRingColor = 0xFFFB923CL
    ),
    CLASSIC(
        label = "Classic (white and black)",
        tipColor = 0xFFFFFFFFL,
        tailColor = 0xFFFFFFFFL,
        glowColor = null,
        hasSparkles = false,
        isClassic = true,
        tapRingColor = 0xFF00E6FFL,
        longPressRingColor = 0xFFFF50C8L
    )
}

enum class EchoMode(val label: String) {
    ECHO_CANCELLATION("Echo cancellation (you can interrupt by speaking)"),
    SHUT_MIC("Shut the microphone while it speaks (safest)"),
    OFF("Off")
}

enum class ReplySpeed(val label: String, val silenceDurationMs: Int?, val endSensitivity: String?) {
    QUICK("Quick (answers 0.5 s after you stop)", 500, "END_SENSITIVITY_HIGH"),
    NORMAL("Normal (Google's default, about 0.8 s)", null, null),
    PATIENT("Patient (waits through long pauses)", 1300, "END_SENSITIVITY_LOW")
}

enum class AppThemeMode(val label: String) {
    SYSTEM("Follow system"),
    DARK("Dark"),
    LIGHT("Light")
}

data class UserProfile(
    val fullName: String = "",
    val dateOfBirth: String = "",
    val age: String = "",
    val gender: String = "",
    val email: String = "",
    val phone: String = "",
    val address: String = "",
    val city: String = "",
    val postcode: String = "",
    val country: String = "",
    val occupation: String = "",
    val otherDetails: String = ""
) {
    fun toCardLines(): List<String> {
        val lines = mutableListOf<String>()
        fun add(label: String, value: String) {
            val trimmed = value.trim()
            if (trimmed.isNotEmpty()) lines.add("- $label: $trimmed")
        }
        add("Full name", fullName)
        add("Date of birth", dateOfBirth)
        add("Age", age)
        add("Gender", gender)
        add("E-mail", email)
        add("Phone", phone)
        add("Address", address)
        add("City", city)
        add("Postcode", postcode)
        add("Country", country)
        add("Occupation", occupation)
        val other = otherDetails.trim()
        if (other.isNotEmpty()) {
            other.lines().forEach { line ->
                val clean = line.trim()
                if (clean.isNotEmpty()) {
                    lines.add(if (clean.startsWith("-")) clean else "- $clean")
                }
            }
        }
        return lines
    }

    fun hasAnyDetail(): Boolean = toCardLines().isNotEmpty()
}

data class AppSettings(
    // Gemini connection
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    val voice: String = "",
    val voiceLanguage: String = "",
    // About you
    val customInstructions: String = "",
    val useProfileForForms: Boolean = true,
    val profile: UserProfile = UserProfile(),
    // Screen
    val frameRateMode: FrameRateMode = FrameRateMode.EVERY_SECOND,
    val sendFreshFrameAfterActions: Boolean = true,
    val frameDetailMode: FrameDetailMode = FrameDetailMode.AUTO,
    val drawGrid: Boolean = true,
    val proactiveCommenting: Boolean = false,
    // Assistant
    val thinkingLevel: ThinkingLevel = ThinkingLevel.MINIMAL,
    val guideMode: Boolean = false,
    val lookBeforeSpeaking: Boolean = true,
    // Long tasks
    val keepLongTasksGoing: Boolean = true,
    val maxTaskMinutes: Int = 45,
    val maxWatchMinutes: Int = 120,
    val quietMode: Boolean = true,
    // Touch and typing
    val actionSpeed: ActionSpeed = ActionSpeed.BALANCED,
    val pointerSpeed: Float = 1.0f,
    val showPointer: Boolean = true,
    val pointerLook: PointerLook = PointerLook.SKYDIVE,
    val snapTapsToControl: Boolean = true,
    val checkAndReaimTaps: Boolean = true,
    val stopOnUserTouch: Boolean = true,
    val askBeforeClosingApps: Boolean = true,
    val askBeforeDeletingOrPaying: Boolean = true,
    // Voice
    val echoMode: EchoMode = EchoMode.ECHO_CANCELLATION,
    val allowInterrupt: Boolean = true,
    val replySpeed: ReplySpeed = ReplySpeed.QUICK,
    val useHeadsetOrBluetoothMic: Boolean = true,
    val androidAudioCleanup: Boolean = false,
    // App
    val showFloatingBubble: Boolean = true,
    val goHomeOnStart: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    // Persisted bubble position
    val bubbleXFraction: Float = 0.92f,
    val bubbleYFraction: Float = 0.35f
) {
    val effectiveModel: String
        get() = model.trim().ifEmpty { DEFAULT_MODEL }

    val canUserInterrupt: Boolean
        get() = allowInterrupt && echoMode != EchoMode.SHUT_MIC

    companion object {
        const val DEFAULT_MODEL = "gemini-4-live"
        const val MAX_CUSTOM_INSTRUCTIONS = 4000
        const val MAX_PROFILE_FIELD = 200
        const val MAX_OTHER_DETAILS = 1500
    }
}
