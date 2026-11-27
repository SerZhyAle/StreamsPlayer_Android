package com.sza.streamsplayer.core.util

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.sza.streamsplayer.core.debug.StrictModeHelper
import com.sza.streamsplayer.core.theme.ColorThemePrefs

/**
 * S0049 + STRMOB-0204: the interface theme of the first settings page (SETTINGS-NAVIGATION 2.0 section 3.1) -
 * system, light, dark, and the six custom accent themes ported from FMS_A.
 *
 * Kept in the synchronous preference file the language already uses and mirrored to [ColorThemePrefs] so the night
 * mode and accent overlay apply before the first activity inflates. AppCompat re-applies night-mode changes to open
 * activities, and switching between two accent overlays with the same night mode recreates the active activity live.
 */
object ThemeModeStore {

    enum class Mode(val key: String, val colorThemeValue: String, val nightMode: Int) {
        SYSTEM("system", "AUTO", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
        LIGHT("light", "LIGHT", AppCompatDelegate.MODE_NIGHT_NO),
        DARK("dark", "DARK", AppCompatDelegate.MODE_NIGHT_YES),
        DARK_GREEN("dark_green", "DARK_GREEN", AppCompatDelegate.MODE_NIGHT_YES),
        DARK_BLUE("dark_blue", "DARK_BLUE", AppCompatDelegate.MODE_NIGHT_YES),
        DARK_RED("dark_red", "DARK_RED", AppCompatDelegate.MODE_NIGHT_YES),
        LIGHT_GREEN("light_green", "LIGHT_GREEN", AppCompatDelegate.MODE_NIGHT_NO),
        LIGHT_BLUE("light_blue", "LIGHT_BLUE", AppCompatDelegate.MODE_NIGHT_NO),
        LIGHT_RED("light_red", "LIGHT_RED", AppCompatDelegate.MODE_NIGHT_NO),
    }

    private const val PREFS = "app_settings"
    private const val KEY_THEME_MODE = "theme_mode"

    fun read(context: Context): Mode = StrictModeHelper.allowDiskReads {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_THEME_MODE, null)
        Mode.entries.firstOrNull { it.key == stored } ?: Mode.SYSTEM
    }

    /** Applies the stored mode; called once by the application, before any activity exists. */
    fun applyStored(context: Context) {
        val mode = read(context)
        ColorThemePrefs.setMode(context, mode.colorThemeValue)
        ColorThemePrefs.applySavedMode(context)
    }

    /** Applies the active custom accent ThemeOverlay onto [activity] before view inflation. */
    fun applyThemeOverlay(activity: Activity) {
        ColorThemePrefs.applyThemeOverlay(activity)
    }

    /** Stores [mode] and applies it to every open activity. */
    fun save(context: Context, mode: Mode) {
        StrictModeHelper.allowDiskWrites {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_THEME_MODE, mode.key).apply()
        }
        ColorThemePrefs.setMode(context, mode.colorThemeValue)
        ColorThemePrefs.applyMode(mode.colorThemeValue)
    }
}
