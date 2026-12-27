package com.example.overlay

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.MutablePreferences
import com.example.R
import com.example.data.AppSettings
import com.example.data.SettingKeys

enum class OverlayTheme(
    @param:StringRes val titleRes: Int,
    val backgroundColor: Color,
    val textColor: Color,
    val originalTextColor: Color,
    val headerColor: Color,
    val borderColor: Color
) {
    CINEMA_DARK(
        titleRes = R.string.theme_dark,
        backgroundColor = Color(0xDD0F172A), // Translucent obsidian / deep charcoal
        textColor = Color(0xFFF8FAFC),       // Crisp high-contrast pure white
        originalTextColor = Color(0xFFCBD5E1),
        headerColor = Color(0xEB1E293B),
        borderColor = Color(0x3338BDF8)
    ),
    OLED_BLACK(
        titleRes = R.string.theme_black,
        backgroundColor = Color(0xF2000000),
        textColor = Color(0xFFFFFFFF),
        originalTextColor = Color(0xFFD1D5DB),
        headerColor = Color(0xFF111111),
        borderColor = Color(0x33FFFFFF)
    ),
    FROST_CLEAN(
        titleRes = R.string.theme_light,
        backgroundColor = Color(0xDCE2E8F0), // Translucent white with dark text
        textColor = Color(0xFF0F172A),
        originalTextColor = Color(0xFF475569),
        headerColor = Color(0xE6F8FAFC),
        borderColor = Color(0x4094A3B8)
    ),
    NEON_CYBER(
        titleRes = R.string.theme_neon,
        backgroundColor = Color(0xDE090D16),
        textColor = Color(0xFF00F5FF),
        originalTextColor = Color(0xFFFF8FA3),
        headerColor = Color(0xEB0F172A),
        borderColor = Color(0x6000F5FF)
    );

    /** For a control that is switched on. */
    val activeColor: Color
        get() = if (this == FROST_CLEAN) Color(0xFF2563EB) else Color(0xFF8AB4FF)
}

/**
 * How subtitles are presented (the three standard caption styles):
 * - MOVIE (pop-on): a card fills the box, holds for reading, then is replaced.
 * - ROLL_UP: sentences stack, newest at the bottom; older lines roll up and fade. Can be
 *   scrolled back. The usual style for live TV and fast speech.
 * - LIVE (paint-on): the current sentence is rewritten in place as words arrive.
 * [code] is what is stored in settings.
 */
enum class SubtitleStyle(val code: Int) {
    MOVIE(0), ROLL_UP(1), LIVE(2);

    companion object {
        fun fromCode(code: Int): SubtitleStyle = entries.firstOrNull { it.code == code } ?: ROLL_UP
    }
}

enum class SubtitleAlignment(val code: Int, @param:StringRes val labelRes: Int) {
    AUTO(0, R.string.align_auto), LEFT(1, R.string.align_left), CENTER(2, R.string.align_center), RIGHT(3, R.string.align_right);

    companion object {
        fun fromCode(code: Int): SubtitleAlignment = entries.firstOrNull { it.code == code } ?: AUTO
    }
}

data class OverlaySubtitle(
    val originalText: String,
    val translatedText: String,
    val isFinal: Boolean,
    val utteranceId: Long
)

/** Most subtitle lines the window can show at once. */
const val MAX_OVERLAY_LINES = 8

// Text sizes offered, the same in Settings and in the window's own panel
const val MIN_FONT_SP = 12f
const val MAX_FONT_SP = 30f

/** Choices for how many past subtitles Roll-up keeps for scrolling back. */
val ROLL_UP_HISTORY_CHOICES = listOf(10, 25, 50, 100, 200)
const val DEFAULT_ROLL_UP_HISTORY = 50

// All fields are vals of stable types; marking it lets Compose skip SubtitleOverlay when unchanged
@Immutable
data class OverlaySettings(
    val theme: OverlayTheme = OverlayTheme.CINEMA_DARK,
    val fontSizeSp: Float = 17f,
    val opacity: Float = 0.95f,
    val showOriginal: Boolean = true,
    val isPaused: Boolean = false,
    val isLocked: Boolean = false,
    val maxSubtitleLines: Int = 2, // 1 to MAX_OVERLAY_LINES visible lines
    // Roll-up style: longer at the bottom while a sentence needs more lines
    val growsWithText: Boolean = true,
    val lingerTimeSeconds: Float = 3.5f, // 1.0s to 10.0s, or 0f for 'Keep on Screen'
    val isTextOutlineShadowEnabled: Boolean = true,
    val textShadowRadius: Float = 3.0f,
    val style: SubtitleStyle = SubtitleStyle.ROLL_UP,
    // Window width chosen by resizing, in dp; 0 = automatic
    val widthDp: Int = 0,
    // Whole-phrase model: subtitles arrive per phrase and stay up longer
    val isAccuracyMode: Boolean = false,
    // Roll-up style: how many past subtitles are kept to scroll back to (upper limit)
    val rollUpHistory: Int = DEFAULT_ROLL_UP_HISTORY,
    val alignment: SubtitleAlignment = SubtitleAlignment.AUTO
) {
    /** These settings with everything the user saved applied; pause and lock stay as they are. */
    fun with(saved: AppSettings): OverlaySettings = copy(
        fontSizeSp = saved.fontSizeSp,
        opacity = saved.overlayOpacity,
        maxSubtitleLines = saved.maxDisplayLines,
        growsWithText = saved.isWindowGrowing,
        showOriginal = saved.showOriginalSpeech,
        lingerTimeSeconds = saved.subtitleLingerTimeSeconds,
        isTextOutlineShadowEnabled = saved.isTextOutlineShadowEnabled,
        textShadowRadius = saved.textShadowRadius,
        style = SubtitleStyle.fromCode(saved.subtitleStyle),
        widthDp = saved.overlayWidthDp,
        rollUpHistory = saved.rollUpHistory,
        alignment = SubtitleAlignment.fromCode(saved.subtitleAlignment),
        theme = OverlayTheme.entries.firstOrNull { it.name == saved.overlayTheme } ?: OverlayTheme.CINEMA_DARK
    )

    /** The other half of [with]: what the window's own settings panel can change. */
    fun saveTo(preferences: MutablePreferences) {
        preferences[SettingKeys.OVERLAY_THEME] = theme.name
        preferences[SettingKeys.FONT_SIZE] = fontSizeSp
        preferences[SettingKeys.OPACITY] = opacity
        preferences[SettingKeys.MAX_LINES] = maxSubtitleLines
        preferences[SettingKeys.WINDOW_GROWS] = growsWithText
        preferences[SettingKeys.SHOW_ORIGINAL] = showOriginal
        preferences[SettingKeys.LINGER_TIME] = lingerTimeSeconds
        preferences[SettingKeys.TEXT_OUTLINE_SHADOW] = isTextOutlineShadowEnabled
        preferences[SettingKeys.TEXT_SHADOW_RADIUS] = textShadowRadius
        preferences[SettingKeys.SUBTITLE_STYLE] = style.code
        preferences[SettingKeys.ROLL_UP_HISTORY] = rollUpHistory
        preferences[SettingKeys.SUBTITLE_ALIGNMENT] = alignment.code
    }
}
