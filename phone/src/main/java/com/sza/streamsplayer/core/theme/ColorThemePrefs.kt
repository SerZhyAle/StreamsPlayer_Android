package com.sza.streamsplayer.core.theme

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.sza.streamsplayer.R
import com.sza.streamsplayer.core.debug.StrictModeHelper
import timber.log.Timber
import java.util.Locale

/**
 * Synchronous mirror of the app color theme used to apply the app-wide light/dark mode and
 * custom accent overlay before any Activity inflates.
 *
 * Raw values: "AUTO" (follow device night-mode, default), "LIGHT" (force light), "DARK" (force dark),
 * plus the six custom accent themes "DARK_GREEN" / "DARK_BLUE" / "DARK_RED" / "LIGHT_GREEN" /
 * "LIGHT_BLUE" / "LIGHT_RED" - each pins a fixed night mode (dark/light) and is rendered by a
 * ThemeOverlay applied per-Activity via [applyThemeOverlay].
 */
object ColorThemePrefs {
    private const val FILE_NAME = "color_theme_prefs"
    private const val KEY_COLOR_THEME = "color_theme"
    private const val DEFAULT = "AUTO"

    fun normalizeValue(value: String?): String = when (value?.trim()?.uppercase(Locale.ROOT)) {
        "LIGHT" -> "LIGHT"
        "DARK" -> "DARK"
        "DARK_GREEN" -> "DARK_GREEN"
        "DARK_BLUE" -> "DARK_BLUE"
        "DARK_RED" -> "DARK_RED"
        "LIGHT_GREEN" -> "LIGHT_GREEN"
        "LIGHT_BLUE" -> "LIGHT_BLUE"
        "LIGHT_RED" -> "LIGHT_RED"
        else -> DEFAULT
    }

    fun toNightMode(value: String): Int = when (normalizeValue(value)) {
        "LIGHT", "LIGHT_GREEN", "LIGHT_BLUE", "LIGHT_RED" -> AppCompatDelegate.MODE_NIGHT_NO
        "DARK", "DARK_GREEN", "DARK_BLUE", "DARK_RED" -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    fun setMode(context: Context, value: String) {
        val normalizedValue = normalizeValue(value)
        StrictModeHelper.allowDiskWrites {
            context.applicationContext
                .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_COLOR_THEME, normalizedValue)
                .apply()
        }
    }

    fun getMode(context: Context): String = StrictModeHelper.allowDiskReads {
        normalizeValue(
            context.applicationContext
                .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
                .getString(KEY_COLOR_THEME, DEFAULT)
        )
    }

    fun applyMode(value: String) {
        AppCompatDelegate.setDefaultNightMode(toNightMode(normalizeValue(value)))
    }

    /**
     * Layer the accent ThemeOverlay for the saved custom theme onto [activity]'s theme. Called from
     * Activity.onCreate before the content view inflates so every view and dialog resolves the custom colors.
     * The base AUTO/LIGHT/DARK themes carry no overlay - the DayNight base theme is already correct.
     */
    fun applyThemeOverlay(activity: Activity) {
        val overlayResId = when (getMode(activity)) {
            "DARK_GREEN" -> R.style.ThemeOverlay_FastMediaSorter_DarkGreen
            "DARK_BLUE" -> R.style.ThemeOverlay_FastMediaSorter_DarkBlue
            "DARK_RED" -> R.style.ThemeOverlay_FastMediaSorter_DarkRed
            "LIGHT_GREEN" -> R.style.ThemeOverlay_FastMediaSorter_LightGreen
            "LIGHT_BLUE" -> R.style.ThemeOverlay_FastMediaSorter_LightBlue
            "LIGHT_RED" -> R.style.ThemeOverlay_FastMediaSorter_LightRed
            else -> return
        }
        activity.theme.applyStyle(overlayResId, true)
    }

    fun reset(context: Context) {
        StrictModeHelper.allowDiskWrites {
            context.applicationContext
                .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
        AppCompatDelegate.setDefaultNightMode(toNightMode(DEFAULT))
    }

    fun applySavedMode(context: Context) {
        val value = StrictModeHelper.allowDiskReads {
            val prefs = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
            val rawValue = prefs.getString(KEY_COLOR_THEME, DEFAULT)
            val normalized = normalizeValue(rawValue)
            if (rawValue != normalized) {
                StrictModeHelper.allowDiskWrites {
                    prefs.edit().putString(KEY_COLOR_THEME, normalized).apply()
                }
            }
            normalized
        }
        AppCompatDelegate.setDefaultNightMode(toNightMode(value))
        Timber.i("ColorThemePrefs: applied color theme mode=%s", value)
    }
}
