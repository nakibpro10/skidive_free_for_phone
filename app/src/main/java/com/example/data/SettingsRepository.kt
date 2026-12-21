package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.skydiveDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "skydive_live_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val apiKeyEnc = stringPreferencesKey("api_key_enc")
        val model = stringPreferencesKey("model")
        val voice = stringPreferencesKey("voice")
        val voiceLanguage = stringPreferencesKey("voice_language")
        val customInstructions = stringPreferencesKey("custom_instructions")
        val useProfileForForms = booleanPreferencesKey("use_profile_for_forms")
        val pFullName = stringPreferencesKey("p_full_name")
        val pDob = stringPreferencesKey("p_dob")
        val pAge = stringPreferencesKey("p_age")
        val pGender = stringPreferencesKey("p_gender")
        val pEmail = stringPreferencesKey("p_email")
        val pPhone = stringPreferencesKey("p_phone")
        val pAddress = stringPreferencesKey("p_address")
        val pCity = stringPreferencesKey("p_city")
        val pPostcode = stringPreferencesKey("p_postcode")
        val pCountry = stringPreferencesKey("p_country")
        val pOccupation = stringPreferencesKey("p_occupation")
        val pOther = stringPreferencesKey("p_other")
        val frameRateMode = stringPreferencesKey("frame_rate_mode")
        val sendFreshFrameAfterActions = booleanPreferencesKey("send_fresh_frame_after_actions")
        val frameDetailMode = stringPreferencesKey("frame_detail_mode")
        val drawGrid = booleanPreferencesKey("draw_grid")
        val proactiveCommenting = booleanPreferencesKey("proactive_commenting")
        val thinkingLevel = stringPreferencesKey("thinking_level")
        val guideMode = booleanPreferencesKey("guide_mode")
        val lookBeforeSpeaking = booleanPreferencesKey("look_before_speaking")
        val keepLongTasksGoing = booleanPreferencesKey("keep_long_tasks_going")
        val maxTaskMinutes = intPreferencesKey("max_task_minutes")
        val maxWatchMinutes = intPreferencesKey("max_watch_minutes")
        val quietMode = booleanPreferencesKey("quiet_mode")
        val actionSpeed = stringPreferencesKey("action_speed")
        val pointerSpeed = floatPreferencesKey("pointer_speed")
        val showPointer = booleanPreferencesKey("show_pointer")
        val pointerLook = stringPreferencesKey("pointer_look")
        val snapTapsToControl = booleanPreferencesKey("snap_taps_to_control")
        val checkAndReaimTaps = booleanPreferencesKey("check_and_reaim_taps")
        val stopOnUserTouch = booleanPreferencesKey("stop_on_user_touch")
        val askBeforeClosingApps = booleanPreferencesKey("ask_before_closing_apps")
        val askBeforeDeletingOrPaying = booleanPreferencesKey("ask_before_deleting_or_paying")
        val echoMode = stringPreferencesKey("echo_mode")
        val allowInterrupt = booleanPreferencesKey("allow_interrupt")
        val replySpeed = stringPreferencesKey("reply_speed")
        val useHeadsetOrBluetoothMic = booleanPreferencesKey("use_headset_bt_mic")
        val androidAudioCleanup = booleanPreferencesKey("android_audio_cleanup")
        val showFloatingBubble = booleanPreferencesKey("show_floating_bubble")
        val goHomeOnStart = booleanPreferencesKey("go_home_on_start")
        val themeMode = stringPreferencesKey("theme_mode")
        val bubbleX = floatPreferencesKey("bubble_x_frac")
        val bubbleY = floatPreferencesKey("bubble_y_frac")
    }

    val settingsFlow: Flow<AppSettings> = context.skydiveDataStore.data.map { prefs ->
        val encKey = prefs[Keys.apiKeyEnc].orEmpty()
        AppSettings(
            apiKey = KeystoreCipher.decrypt(encKey),
            model = prefs[Keys.model] ?: AppSettings.DEFAULT_MODEL,
            voice = prefs[Keys.voice].orEmpty(),
            voiceLanguage = prefs[Keys.voiceLanguage].orEmpty(),
            customInstructions = prefs[Keys.customInstructions].orEmpty(),
            useProfileForForms = prefs[Keys.useProfileForForms] ?: true,
            profile = UserProfile(
                fullName = prefs[Keys.pFullName].orEmpty(),
                dateOfBirth = prefs[Keys.pDob].orEmpty(),
                age = prefs[Keys.pAge].orEmpty(),
                gender = prefs[Keys.pGender].orEmpty(),
                email = prefs[Keys.pEmail].orEmpty(),
                phone = prefs[Keys.pPhone].orEmpty(),
                address = prefs[Keys.pAddress].orEmpty(),
                city = prefs[Keys.pCity].orEmpty(),
                postcode = prefs[Keys.pPostcode].orEmpty(),
                country = prefs[Keys.pCountry].orEmpty(),
                occupation = prefs[Keys.pOccupation].orEmpty(),
                otherDetails = prefs[Keys.pOther].orEmpty()
            ),
            frameRateMode = enumOrDefault(prefs[Keys.frameRateMode], FrameRateMode.EVERY_SECOND),
            sendFreshFrameAfterActions = prefs[Keys.sendFreshFrameAfterActions] ?: true,
            frameDetailMode = enumOrDefault(prefs[Keys.frameDetailMode], FrameDetailMode.AUTO),
            drawGrid = prefs[Keys.drawGrid] ?: true,
            proactiveCommenting = prefs[Keys.proactiveCommenting] ?: false,
            thinkingLevel = enumOrDefault(prefs[Keys.thinkingLevel], ThinkingLevel.MINIMAL),
            guideMode = prefs[Keys.guideMode] ?: false,
            lookBeforeSpeaking = prefs[Keys.lookBeforeSpeaking] ?: true,
            keepLongTasksGoing = prefs[Keys.keepLongTasksGoing] ?: true,
            maxTaskMinutes = (prefs[Keys.maxTaskMinutes] ?: 45).coerceIn(5, 480),
            maxWatchMinutes = (prefs[Keys.maxWatchMinutes] ?: 120).coerceIn(5, 480),
            quietMode = prefs[Keys.quietMode] ?: true,
            actionSpeed = enumOrDefault(prefs[Keys.actionSpeed], ActionSpeed.BALANCED),
            pointerSpeed = (prefs[Keys.pointerSpeed] ?: 1.0f).coerceIn(0.25f, 3.0f),
            showPointer = prefs[Keys.showPointer] ?: true,
            pointerLook = enumOrDefault(prefs[Keys.pointerLook], PointerLook.SKYDIVE),
            snapTapsToControl = prefs[Keys.snapTapsToControl] ?: true,
            checkAndReaimTaps = prefs[Keys.checkAndReaimTaps] ?: true,
            stopOnUserTouch = prefs[Keys.stopOnUserTouch] ?: true,
            askBeforeClosingApps = prefs[Keys.askBeforeClosingApps] ?: true,
            askBeforeDeletingOrPaying = prefs[Keys.askBeforeDeletingOrPaying] ?: true,
            echoMode = enumOrDefault(prefs[Keys.echoMode], EchoMode.ECHO_CANCELLATION),
            allowInterrupt = prefs[Keys.allowInterrupt] ?: true,
            replySpeed = enumOrDefault(prefs[Keys.replySpeed], ReplySpeed.QUICK),
            useHeadsetOrBluetoothMic = prefs[Keys.useHeadsetOrBluetoothMic] ?: true,
            androidAudioCleanup = prefs[Keys.androidAudioCleanup] ?: false,
            showFloatingBubble = prefs[Keys.showFloatingBubble] ?: true,
            goHomeOnStart = prefs[Keys.goHomeOnStart] ?: true,
            themeMode = enumOrDefault(prefs[Keys.themeMode], AppThemeMode.SYSTEM),
            bubbleXFraction = (prefs[Keys.bubbleX] ?: 0.92f).coerceIn(0f, 1f),
            bubbleYFraction = (prefs[Keys.bubbleY] ?: 0.35f).coerceIn(0f, 1f)
        )
    }

    suspend fun getCurrentSettings(): AppSettings = settingsFlow.first()

    suspend fun save(settings: AppSettings) {
        val encKey = KeystoreCipher.encrypt(settings.apiKey.trim())
        context.skydiveDataStore.edit { prefs ->
            prefs[Keys.apiKeyEnc] = encKey
            prefs[Keys.model] = settings.model.trim()
            prefs[Keys.voice] = settings.voice.trim()
            prefs[Keys.voiceLanguage] = settings.voiceLanguage.trim()
            prefs[Keys.customInstructions] = settings.customInstructions.take(AppSettings.MAX_CUSTOM_INSTRUCTIONS)
            prefs[Keys.useProfileForForms] = settings.useProfileForForms
            val p = settings.profile
            prefs[Keys.pFullName] = p.fullName.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pDob] = p.dateOfBirth.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pAge] = p.age.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pGender] = p.gender.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pEmail] = p.email.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pPhone] = p.phone.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pAddress] = p.address.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pCity] = p.city.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pPostcode] = p.postcode.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pCountry] = p.country.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pOccupation] = p.occupation.trim().take(AppSettings.MAX_PROFILE_FIELD)
            prefs[Keys.pOther] = p.otherDetails.take(AppSettings.MAX_OTHER_DETAILS)
            prefs[Keys.frameRateMode] = settings.frameRateMode.name
            prefs[Keys.sendFreshFrameAfterActions] = settings.sendFreshFrameAfterActions
            prefs[Keys.frameDetailMode] = settings.frameDetailMode.name
            prefs[Keys.drawGrid] = settings.drawGrid
            prefs[Keys.proactiveCommenting] = settings.proactiveCommenting
            prefs[Keys.thinkingLevel] = settings.thinkingLevel.name
            prefs[Keys.guideMode] = settings.guideMode
            prefs[Keys.lookBeforeSpeaking] = settings.lookBeforeSpeaking
            prefs[Keys.keepLongTasksGoing] = settings.keepLongTasksGoing
            prefs[Keys.maxTaskMinutes] = settings.maxTaskMinutes.coerceIn(5, 480)
            prefs[Keys.maxWatchMinutes] = settings.maxWatchMinutes.coerceIn(5, 480)
            prefs[Keys.quietMode] = settings.quietMode
            prefs[Keys.actionSpeed] = settings.actionSpeed.name
            prefs[Keys.pointerSpeed] = settings.pointerSpeed.coerceIn(0.25f, 3.0f)
            prefs[Keys.showPointer] = settings.showPointer
            prefs[Keys.pointerLook] = settings.pointerLook.name
            prefs[Keys.snapTapsToControl] = settings.snapTapsToControl
            prefs[Keys.checkAndReaimTaps] = settings.checkAndReaimTaps
            prefs[Keys.stopOnUserTouch] = settings.stopOnUserTouch
            prefs[Keys.askBeforeClosingApps] = settings.askBeforeClosingApps
            prefs[Keys.askBeforeDeletingOrPaying] = settings.askBeforeDeletingOrPaying
            prefs[Keys.echoMode] = settings.echoMode.name
            prefs[Keys.allowInterrupt] = settings.allowInterrupt
            prefs[Keys.replySpeed] = settings.replySpeed.name
            prefs[Keys.useHeadsetOrBluetoothMic] = settings.useHeadsetOrBluetoothMic
            prefs[Keys.androidAudioCleanup] = settings.androidAudioCleanup
            prefs[Keys.showFloatingBubble] = settings.showFloatingBubble
            prefs[Keys.goHomeOnStart] = settings.goHomeOnStart
            prefs[Keys.themeMode] = settings.themeMode.name
            prefs[Keys.bubbleX] = settings.bubbleXFraction.coerceIn(0f, 1f)
            prefs[Keys.bubbleY] = settings.bubbleYFraction.coerceIn(0f, 1f)
        }
    }

    suspend fun saveBubblePosition(xFrac: Float, yFrac: Float) {
        context.skydiveDataStore.edit { prefs ->
            prefs[Keys.bubbleX] = xFrac.coerceIn(0f, 1f)
            prefs[Keys.bubbleY] = yFrac.coerceIn(0f, 1f)
        }
    }

    private inline fun <reified T : Enum<T>> enumOrDefault(name: String?, default: T): T {
        if (name.isNullOrEmpty()) return default
        return runCatching { enumValueOf<T>(name) }.getOrDefault(default)
    }
}
