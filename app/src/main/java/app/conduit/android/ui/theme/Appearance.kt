package app.conduit.android.ui.theme

import app.conduit.android.data.tr
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Settings > Appearance > Theme (iOS `ThemePreference`). */
enum class ThemePreference(val key: String, private val titleEn: String) {
    DARK("dark", "Dark"),
    LIGHT("light", "Light"),
    SYSTEM("system", "System");
    val title: String get() = tr(titleEn)

    companion object {
        fun fromKey(key: String?): ThemePreference = entries.firstOrNull { it.key == key } ?: DARK
    }
}

/** The accent in force: a preset, or [CustomAccentColorPick] (iOS `ConduitAccent`). */
sealed interface Accent {
    fun color(isDark: Boolean): Color
    fun softColor(isDark: Boolean): Color
    /** What is stored under the accent key: a preset's name, or "#RRGGBB". */
    val storageValue: String

    companion object {
        /** Reads a stored value; a preset name, a "#RRGGBB" custom colour, else the default. */
        fun fromStorage(value: String?): Accent =
            AccentChoice.entries.firstOrNull { it.key == value }
                ?: CustomAccentColor.fromHex(value)?.let { CustomAccentColorPick(it) }
                ?: AccentChoice.Default
    }
}

/** A colour of the user's own, drawn in the shades [CustomAccentColor] works out. */
data class CustomAccentColorPick(val custom: CustomAccentColor) : Accent {
    private fun c(v: CustomAccentColor.RGB) = Color(v.red.toFloat(), v.green.toFloat(), v.blue.toFloat(), 1f)
    override fun color(isDark: Boolean): Color = c(if (isDark) custom.darkShade else custom.lightShade)
    override fun softColor(isDark: Boolean): Color = c(if (isDark) custom.softDarkShade else custom.softLightShade)
    override val storageValue: String get() = custom.hex
    /** The pick itself, for the picker and the swatch's centre. */
    val pickedColor: Color get() = c(custom.picked)
}

/**
 * Settings > Appearance > Accent color: the presets of iOS `ConduitAccentChoice`
 * (Theme.swift:93-147), as sRGB bytes. The light-mode shade is darker so white
 * text on a sent bubble stays readable.
 */
enum class AccentChoice(
    val key: String,
    private val titleEn: String,
    val dark: Long,
    val light: Long,
    val softDark: Long,
    val softLight: Long) : Accent {
    AMBER("amber", "Amber", 0xFFE0AA47, 0xFF8C5E21, 0xFFFACF7A, 0xFFAB7D47),
    BLUE("blue", "Blue", 0xFF5494FA, 0xFF1F5CCC, 0xFF94C2FF, 0xFF457AD9),
    GREEN("green", "Green", 0xFF4DB878, 0xFF177845, 0xFF8ADBA3, 0xFF368F5E),
    TEAL("teal", "Teal", 0xFF38B3BF, 0xFF0A7382, 0xFF80DBE3, 0xFF298C99),
    PURPLE("purple", "Purple", 0xFF9E7AF5, 0xFF6E47CC, 0xFFC9B3FF, 0xFF8A69D9),
    PINK("pink", "Pink", 0xFFED6BA3, 0xFFC23070, 0xFFFFA6C9, 0xFFD4598F);
    val title: String get() = tr(titleEn)

    override fun color(isDark: Boolean): Color = Color(if (isDark) dark else light)
    override fun softColor(isDark: Boolean): Color = Color(if (isDark) softDark else softLight)
    override val storageValue: String get() = key

    companion object {
        /** The pick before the user makes one: the original look. */
        val Default = AMBER
        fun fromKey(key: String?): AccentChoice = entries.firstOrNull { it.key == key } ?: Default
    }
}

/**
 * Settings > Appearance > Avatar shape (iOS `BotFaceStyle`): a squircle (the
 * default, corner radius 28.57% of the side) or a circle.
 */
enum class BotFaceStyle(val key: String, private val titleEn: String, val cornerRatio: Float) {
    SQUIRCLE("squircle", "Squircle", 0.2857f),
    CIRCLE("circle", "Circle", 0.5f);
    val title: String get() = tr(titleEn)

    companion object {
        val Default = SQUIRCLE
        fun fromKey(key: String?): BotFaceStyle = entries.firstOrNull { it.key == key } ?: Default
    }
}

/**
 * Corner size equal to [ratio] times the shape's shorter side (`0.2857f` for a squircle, `0.5f` for a circle).
 * Compose's `CornerSize(Float)` factory interprets floats as raw pixels rather than percentages, so using a
 * proportional [CornerSize] keeps clipped bot avatars strictly aligned with [BotFaceStyle.cornerRatio] at
 * every size and display density.
 */
private data class FractionalCornerSize(val ratio: Float) : androidx.compose.foundation.shape.CornerSize {
    override fun toPx(
        shapeSize: androidx.compose.ui.geometry.Size,
        density: androidx.compose.ui.unit.Density,
    ): Float = shapeSize.minDimension * ratio
}

/** The outline of every bot face and group icon in the picked [BotFaceStyle]. Reads Compose state, so it redraws on a change. */
fun botFaceShape(style: BotFaceStyle = AppearanceSettings.faceStyle): androidx.compose.ui.graphics.Shape =
    androidx.compose.foundation.shape.RoundedCornerShape(FractionalCornerSize(style.cornerRatio))

/**
 * The appearance choices, read by [ConduitColors] and [app.conduit.android.ui.ConduitTheme].
 * Compose state, so a new pick redraws every screen; kept in SharedPreferences.
 * The default is the original dark amber look.
 */
object AppearanceSettings {
    var preference by mutableStateOf(ThemePreference.DARK)
        private set
    var accent: Accent by mutableStateOf(AccentChoice.Default)
        private set
    /** The last colour of the user's own, kept while a preset is picked so the custom swatch reopens on it. */
    var lastCustom: CustomAccentColor by mutableStateOf(CustomAccentColor.FirstPick)
        private set
    /** Settings > Appearance > Avatar shape. */
    var faceStyle: BotFaceStyle by mutableStateOf(BotFaceStyle.Default)
        private set
    /** Settings > Appearance > Tabs. */
    var tabs by mutableStateOf(V2TabLayout.standard)
        private set
    /** What the device is set to, for the System theme; ConduitTheme keeps it current. */
    var systemDark by mutableStateOf(true)
    /** Whether the system asks for increased contrast; ConduitTheme keeps it current. */
    var highContrast by mutableStateOf(false)
    /**
     * Settings > Appearance > Show chat preview in session list (issue
     * #150): each chat row's second line. On by default, so installs that
     * predate the pick keep today's rows.
     */
    var showChatPreview by mutableStateOf(true)
        private set
    /**
     * Settings > Appearance > Moving background: whether the backdrop glows
     * drift. On by default, so installs that predate the pick keep drifting.
     */
    var backdropDrift by mutableStateOf(true)
        private set

    val isDark: Boolean
        get() = when (preference) {
            ThemePreference.DARK -> true
            ThemePreference.LIGHT -> false
            ThemePreference.SYSTEM -> systemDark
        }

    /** Sets both picks without storing them (tests, and [load]). */
    internal fun apply(
        theme: ThemePreference,
        accentChoice: Accent,
        chatPreview: Boolean = true,
        backdropDrift: Boolean = true,
    ) {
        preference = theme
        accent = accentChoice
        showChatPreview = chatPreview
        this.backdropDrift = backdropDrift
        (accentChoice as? CustomAccentColorPick)?.let { lastCustom = it.custom }
    }

    /**
     * What a stored chat-preview pick means: absent (an install from
     * before the pick existed) reads as on, as today's rows do.
     */
    internal fun chatPreviewFromStored(stored: Boolean?): Boolean = stored ?: true

    fun load(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        apply(
            ThemePreference.fromKey(prefs.getString(KEY_THEME, null)),
            Accent.fromStorage(prefs.getString(KEY_ACCENT, null)),
            chatPreview = chatPreviewFromStored(
                if (prefs.contains(KEY_CHAT_PREVIEW)) prefs.getBoolean(KEY_CHAT_PREVIEW, true) else null,
            ),
            // Absent (an install from before the pick existed) reads as on.
            backdropDrift = prefs.getBoolean(KEY_BACKDROP_DRIFT, true),
        )
        CustomAccentColor.fromHex(prefs.getString(KEY_LAST_CUSTOM, null))?.let { lastCustom = it }
        faceStyle = BotFaceStyle.fromKey(prefs.getString(KEY_FACE, null))
        // Text only: a value of another type under this key reads as unset.
        tabs = V2TabLayout.parse(prefs.all[KEY_TABS] as? String)
    }

    fun setTabs(context: Context, value: V2TabLayout) {
        tabs = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TABS, value.stored).apply()
    }

    fun setPreference(context: Context, value: ThemePreference) {
        preference = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_THEME, value.key).apply()
    }

    fun setAccent(context: Context, value: Accent) {
        accent = value
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ACCENT, value.storageValue)
        (value as? CustomAccentColorPick)?.let {
            lastCustom = it.custom
            edit.putString(KEY_LAST_CUSTOM, it.custom.hex)
        }
        edit.apply()
    }

    fun setFaceStyle(context: Context, value: BotFaceStyle) {
        faceStyle = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_FACE, value.key).apply()
    }

    fun setShowChatPreview(context: Context, value: Boolean) {
        showChatPreview = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_CHAT_PREVIEW, value).apply()
    }

    fun setBackdropDrift(context: Context, value: Boolean) {
        backdropDrift = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_BACKDROP_DRIFT, value).apply()
    }

    private const val PREFS = "conduit.appearance"
    private const val KEY_THEME = "theme"
    private const val KEY_ACCENT = "accentChoice"
    private const val KEY_LAST_CUSTOM = "accentLastCustomColor"
    private const val KEY_FACE = "botFaceStyle"
    private const val KEY_TABS = "conduit.v2.tabs"
    private const val KEY_CHAT_PREVIEW = "showChatPreview"
    private const val KEY_BACKDROP_DRIFT = "backdropDrift"
}

/**
 * Whether the system asks for increased contrast: Android 14+ color
 * contrast at or above the medium level, or the accessibility
 * high-contrast-text setting. [uiModeContrast] is null below API 34.
 */
internal fun isHighContrast(uiModeContrast: Float?, highTextContrastSetting: Int): Boolean =
    (uiModeContrast != null && uiModeContrast >= 0.5f) || highTextContrastSetting == 1
