package com.randomware.mauiemulator.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "maui_emulator_prefs")

enum class ThemeMode(val label: String) {
    SYSTEM("Follow System"),
    LIGHT("Light"),
    DARK("Dark"),
}

data class AppSettings(
    val useDynamicColor: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val lcdPixelGrid: Boolean = true,
    val lcdIntegerScaling: Boolean = false,
    val keypadHaptics: Boolean = true,
    val defaultBootRomPath: String? = null,
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LCD_PIXEL_GRID = booleanPreferencesKey("lcd_pixel_grid")
        val LCD_INTEGER_SCALING = booleanPreferencesKey("lcd_integer_scaling")
        val KEYPAD_HAPTICS = booleanPreferencesKey("keypad_haptics")
        val DEFAULT_BOOTROM_PATH = stringPreferencesKey("default_bootrom_path")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: true,
            themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
                ?: ThemeMode.SYSTEM,
            lcdPixelGrid = prefs[Keys.LCD_PIXEL_GRID] ?: true,
            lcdIntegerScaling = prefs[Keys.LCD_INTEGER_SCALING] ?: false,
            keypadHaptics = prefs[Keys.KEYPAD_HAPTICS] ?: true,
            defaultBootRomPath = prefs[Keys.DEFAULT_BOOTROM_PATH],
        )
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLcdPixelGrid(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LCD_PIXEL_GRID] = enabled }
    }

    suspend fun setLcdIntegerScaling(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LCD_INTEGER_SCALING] = enabled }
    }

    suspend fun setKeypadHaptics(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEYPAD_HAPTICS] = enabled }
    }

    suspend fun setDefaultBootRomPath(path: String?) {
        context.dataStore.edit { prefs ->
            if (path == null) prefs.remove(Keys.DEFAULT_BOOTROM_PATH)
            else prefs[Keys.DEFAULT_BOOTROM_PATH] = path
        }
    }
}
