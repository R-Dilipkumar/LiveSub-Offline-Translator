package com.example.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.AppErrors
import com.example.ErrorKind
import com.example.R
import com.example.audio.NoiseReduction
import com.example.i18n.uiText
import com.example.overlay.DEFAULT_ROLL_UP_HISTORY
import com.example.overlay.MAX_OVERLAY_LINES
import com.example.overlay.OverlaySettings
import com.example.overlay.ROLL_UP_HISTORY_CHOICES
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private const val TAG = "SettingsRepository"

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "live_sub_settings",
    // Without a handler a damaged file throws on every read, which crashed the app at each start
    corruptionHandler = ReplaceFileCorruptionHandler {
        Log.e(TAG, "The settings file was damaged; starting from the defaults", it)
        emptyPreferences()
    }
)

/**
 * Defaults are tuned so quiet, soft or husky voices are still recognized and translated:
 * rumble filter on, quiet-voice boost on, noise gate off.
 */
data class AppSettings(
    // ---- Developer: audio ----
    val isVoiceIsolationEnabled: Boolean = true, // 80 Hz rumble filter
    val isQuietVoiceBoostEnabled: Boolean = true, // automatic gain for soft voices
    val noiseGateThreshold: Float = 0f, // 0 = off. Range 0.000 to 0.050

    // ---- Developer: recognition and translation ----
    val silenceEndpointDelay: Float = 0.8f, // seconds, 0.5 to 2.5
    val maxUtteranceWindow: Float = 15.0f,  // seconds, 5 to 25
    val noSpeechRestartDelay: Float = 1.2f, // seconds, 0.5 to 3.0: no words -> fresh stream
    val minSentenceLength: Float = 0.0f,    // seconds, 0 to 3: shortest sentence a pause may end
    val singleCharacterMode: Int = 0, // 0 join to next sentence, 1 drop, 2 keep as its own line
    val isSentenceJoiningEnabled: Boolean = true, // hold pieces until the sentence ends, then translate it whole
    val isNoiseTextFilterEnabled: Boolean = true, // drop text that looks like music or noise
    val languageIdConfidence: Float = 0.5f, // 0.30 to 0.90
    val isAntiFreezeWatchdogEnabled: Boolean = true,
    val isDebugAudioRecordingEnabled: Boolean = false, // saves recognizer input to files/debug

    // ---- User: recognition ----
    // NoiseReduction code: 0 off, 1 normal (some original audio mixed back in), 2 strong
    val noiseReduction: Int = NoiseReduction.DEFAULT.code,

    // ---- User: subtitles ----
    val subtitleLingerTimeSeconds: Float = 4.0f, // 1 to 10 s, or 0 for "until the next sentence"
    val overlayOpacity: Float = 0.9f, // 0.20 to 1.00
    val fontSizeSp: Float = 18.0f, // 12 to 26
    val maxDisplayLines: Int = 2, // 1 to MAX_OVERLAY_LINES
    // Roll-up style: past subtitles kept to scroll back to
    val rollUpHistory: Int = DEFAULT_ROLL_UP_HISTORY,
    val showOriginalSpeech: Boolean = true,
    val subtitleStyle: Int = 1, // SubtitleStyle code: 0 movie cards, 1 roll-up, 2 live
    val subtitleAlignment: Int = 0,
    val overlayTheme: String = "",
    val isAutoOverlayEnabled: Boolean = true, // open the floating subtitles when capture starts
    val overlayWidthDp: Int = 0, // floating window width set by resizing; 0 = automatic

    // ---- Developer: subtitle rendering ----
    val isTextOutlineShadowEnabled: Boolean = true,
    val textShadowRadius: Float = 4.0f
)

/** The saved settings by name. The names in quotes must never change: they are on people's phones. */
object SettingKeys {
    val VOICE_ISOLATION = booleanPreferencesKey("pref_voice_isolation")
    val NOISE_GATE = floatPreferencesKey("pref_noise_gate")
    val QUIET_BOOST = booleanPreferencesKey("pref_quiet_voice_boost")
    val NOISE_REDUCTION = intPreferencesKey("pref_noise_reduction")
    val NO_SPEECH_RESTART = floatPreferencesKey("pref_no_speech_restart")
    val MIN_SENTENCE = floatPreferencesKey("pref_min_sentence_length")
    val SINGLE_CHAR_MODE = intPreferencesKey("pref_single_char_mode")
    val SENTENCE_JOINING = booleanPreferencesKey("pref_sentence_joining")
    val NOISE_TEXT_FILTER = booleanPreferencesKey("pref_noise_text_filter")
    val DEBUG_RECORD = booleanPreferencesKey("pref_debug_record_audio")
    val SETTINGS_VERSION = intPreferencesKey("pref_settings_version")
    val ENDPOINT_DELAY = floatPreferencesKey("pref_endpoint_delay")
    val MAX_UTTERANCE = floatPreferencesKey("pref_max_utterance")
    val LANG_CONFIDENCE = floatPreferencesKey("pref_lang_confidence")
    val ANTI_FREEZE = booleanPreferencesKey("pref_anti_freeze")
    val LINGER_TIME = floatPreferencesKey("pref_linger_time")
    val OPACITY = floatPreferencesKey("pref_opacity")
    val FONT_SIZE = floatPreferencesKey("pref_font_size")
    val MAX_LINES = intPreferencesKey("pref_max_lines")
    val SHOW_ORIGINAL = booleanPreferencesKey("pref_show_original")
    // Older on/off setting (movie vs live); only read to carry a saved choice over
    val MOVIE_STYLE = booleanPreferencesKey("pref_movie_subtitle_style")
    val SUBTITLE_STYLE = intPreferencesKey("pref_subtitle_style")
    val AUTO_OVERLAY = booleanPreferencesKey("pref_auto_overlay")
    val OVERLAY_WIDTH = intPreferencesKey("pref_overlay_width_dp")
    val ROLL_UP_HISTORY = intPreferencesKey("pref_roll_up_history")
    val TEXT_OUTLINE_SHADOW = booleanPreferencesKey("pref_text_outline_shadow")
    val TEXT_SHADOW_RADIUS = floatPreferencesKey("pref_text_shadow_radius")
    val SUBTITLE_ALIGNMENT = intPreferencesKey("pref_subtitle_alignment")
    val OVERLAY_THEME = stringPreferencesKey("pref_overlay_theme")
}

class SettingsRepository(context: Context) {

    // Hold the application context so a repository created from a Service or Activity never keeps it alive
    private val appContext: Context = context.applicationContext ?: context

    companion object {
        private const val SETTINGS_VERSION = 3
    }

    private val storedPreferences: Flow<Preferences> = appContext.dataStore.data.catch { error ->
        if (error !is IOException) throw error
        Log.e(TAG, "Could not read the settings; using the defaults", error)
        emit(emptyPreferences())
    }

    /** Saves a change. A failed write (full storage) is shown to the user instead of crashing. */
    private suspend fun save(change: (MutablePreferences) -> Unit) {
        try {
            appContext.dataStore.edit { change(it) }
        } catch (e: IOException) {
            Log.e(TAG, "Could not save the settings", e)
            AppErrors.show(ErrorKind.STORAGE, uiText(R.string.error_setting))
        }
    }

    val settingsFlow: Flow<AppSettings> = storedPreferences.map { preferences ->
        val d = AppSettings()
        AppSettings(
            isVoiceIsolationEnabled = preferences[SettingKeys.VOICE_ISOLATION] ?: d.isVoiceIsolationEnabled,
            isQuietVoiceBoostEnabled = preferences[SettingKeys.QUIET_BOOST] ?: d.isQuietVoiceBoostEnabled,
            noiseGateThreshold = preferences[SettingKeys.NOISE_GATE] ?: d.noiseGateThreshold,
            silenceEndpointDelay = preferences[SettingKeys.ENDPOINT_DELAY] ?: d.silenceEndpointDelay,
            maxUtteranceWindow = preferences[SettingKeys.MAX_UTTERANCE] ?: d.maxUtteranceWindow,
            noSpeechRestartDelay = preferences[SettingKeys.NO_SPEECH_RESTART] ?: d.noSpeechRestartDelay,
            minSentenceLength = preferences[SettingKeys.MIN_SENTENCE] ?: d.minSentenceLength,
            singleCharacterMode = preferences[SettingKeys.SINGLE_CHAR_MODE] ?: d.singleCharacterMode,
            isSentenceJoiningEnabled = preferences[SettingKeys.SENTENCE_JOINING] ?: d.isSentenceJoiningEnabled,
            isNoiseTextFilterEnabled = preferences[SettingKeys.NOISE_TEXT_FILTER] ?: d.isNoiseTextFilterEnabled,
            languageIdConfidence = preferences[SettingKeys.LANG_CONFIDENCE] ?: d.languageIdConfidence,
            isAntiFreezeWatchdogEnabled = preferences[SettingKeys.ANTI_FREEZE] ?: d.isAntiFreezeWatchdogEnabled,
            isDebugAudioRecordingEnabled = preferences[SettingKeys.DEBUG_RECORD] ?: d.isDebugAudioRecordingEnabled,
            noiseReduction = preferences[SettingKeys.NOISE_REDUCTION] ?: d.noiseReduction,
            subtitleLingerTimeSeconds = preferences[SettingKeys.LINGER_TIME] ?: d.subtitleLingerTimeSeconds,
            overlayOpacity = preferences[SettingKeys.OPACITY] ?: d.overlayOpacity,
            fontSizeSp = preferences[SettingKeys.FONT_SIZE] ?: d.fontSizeSp,
            maxDisplayLines = (preferences[SettingKeys.MAX_LINES] ?: d.maxDisplayLines)
                .coerceIn(1, MAX_OVERLAY_LINES),
            rollUpHistory = (preferences[SettingKeys.ROLL_UP_HISTORY] ?: d.rollUpHistory)
                .coerceIn(ROLL_UP_HISTORY_CHOICES.first(), ROLL_UP_HISTORY_CHOICES.last()),
            showOriginalSpeech = preferences[SettingKeys.SHOW_ORIGINAL] ?: d.showOriginalSpeech,
            subtitleStyle = preferences[SettingKeys.SUBTITLE_STYLE]
                ?: preferences[SettingKeys.MOVIE_STYLE]?.let { movie -> if (movie) 0 else 2 }
                ?: d.subtitleStyle,
            subtitleAlignment = preferences[SettingKeys.SUBTITLE_ALIGNMENT] ?: d.subtitleAlignment,
            overlayTheme = preferences[SettingKeys.OVERLAY_THEME] ?: d.overlayTheme,
            isAutoOverlayEnabled = preferences[SettingKeys.AUTO_OVERLAY] ?: d.isAutoOverlayEnabled,
            overlayWidthDp = preferences[SettingKeys.OVERLAY_WIDTH] ?: d.overlayWidthDp,
            isTextOutlineShadowEnabled = preferences[SettingKeys.TEXT_OUTLINE_SHADOW] ?: d.isTextOutlineShadowEnabled,
            textShadowRadius = preferences[SettingKeys.TEXT_SHADOW_RADIUS] ?: d.textShadowRadius
        )
    }

    suspend fun <T> set(key: Preferences.Key<T>, value: T) = save { it[key] = value }

    /**
     * Saves everything the floating window's own settings panel can change, in one write. One
     * write means one settingsFlow emission, so no half-saved state flows back into the window.
     */
    suspend fun updateOverlaySettings(settings: OverlaySettings) = save {
        it[SettingKeys.OVERLAY_THEME] = settings.theme.name
        it[SettingKeys.FONT_SIZE] = settings.fontSizeSp
        it[SettingKeys.OPACITY] = settings.opacity
        it[SettingKeys.MAX_LINES] = settings.maxSubtitleLines
        it[SettingKeys.SHOW_ORIGINAL] = settings.showOriginal
        it[SettingKeys.LINGER_TIME] = settings.lingerTimeSeconds
        it[SettingKeys.TEXT_OUTLINE_SHADOW] = settings.isTextOutlineShadowEnabled
        it[SettingKeys.TEXT_SHADOW_RADIUS] = settings.textShadowRadius
        it[SettingKeys.SUBTITLE_STYLE] = settings.style.code
        it[SettingKeys.ROLL_UP_HISTORY] = settings.rollUpHistory
        it[SettingKeys.SUBTITLE_ALIGNMENT] = settings.alignment.code
    }

    /**
     * Older versions saved audio settings that cut quiet speech (a noise gate and a 3.5 kHz
     * filter). Resets the developer settings once so existing installs get the tuned defaults.
     */
    suspend fun applyTunedDefaultsOnce() {
        val alreadyApplied = storedPreferences.first()[SettingKeys.SETTINGS_VERSION] ?: 0
        if (alreadyApplied >= SETTINGS_VERSION) return
        save { preferences ->
            removeDeveloperSettings(preferences)
            preferences[SettingKeys.SETTINGS_VERSION] = SETTINGS_VERSION
        }
    }

    /** Resets the user-facing settings. Developer settings are left as they are. */
    suspend fun resetUserDefaults() {
        save { preferences ->
            listOf(
                SettingKeys.NOISE_REDUCTION,
                SettingKeys.LINGER_TIME,
                SettingKeys.OPACITY,
                SettingKeys.FONT_SIZE,
                SettingKeys.MAX_LINES,
                SettingKeys.SHOW_ORIGINAL,
                SettingKeys.MOVIE_STYLE,
                SettingKeys.SUBTITLE_STYLE,
                SettingKeys.AUTO_OVERLAY,
                SettingKeys.OVERLAY_WIDTH,
                SettingKeys.ROLL_UP_HISTORY,
                SettingKeys.SUBTITLE_ALIGNMENT,
                SettingKeys.OVERLAY_THEME
            ).forEach { preferences.remove(it) }
        }
    }

    /** Resets the developer settings (audio, recognition, text rendering) to the tuned defaults. */
    suspend fun resetDeveloperDefaults() = save { removeDeveloperSettings(it) }

    private fun removeDeveloperSettings(preferences: MutablePreferences) {
        listOf(
            SettingKeys.VOICE_ISOLATION,
            SettingKeys.QUIET_BOOST,
            SettingKeys.NOISE_GATE,
            SettingKeys.ENDPOINT_DELAY,
            SettingKeys.MAX_UTTERANCE,
            SettingKeys.NO_SPEECH_RESTART,
            SettingKeys.MIN_SENTENCE,
            SettingKeys.SINGLE_CHAR_MODE,
            SettingKeys.SENTENCE_JOINING,
            SettingKeys.NOISE_TEXT_FILTER,
            SettingKeys.LANG_CONFIDENCE,
            SettingKeys.ANTI_FREEZE,
            SettingKeys.DEBUG_RECORD,
            SettingKeys.TEXT_OUTLINE_SHADOW,
            SettingKeys.TEXT_SHADOW_RADIUS
        ).forEach { preferences.remove(it) }
    }
}
