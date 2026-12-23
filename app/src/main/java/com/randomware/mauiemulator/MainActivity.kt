package com.randomware.mauiemulator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.randomware.mauiemulator.data.preferences.AppSettings
import com.randomware.mauiemulator.ui.navigation.MauiEmulatorRoot
import com.randomware.mauiemulator.ui.theme.MauiEmulatorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as MauiEmulatorApp).container

        setContent {
            val settings by container.preferencesRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettings())

            MauiEmulatorTheme(
                themeMode = settings.themeMode,
                useDynamicColor = settings.useDynamicColor,
            ) {
                MauiEmulatorRoot(
                    container = container,
                    settings = settings,
                )
            }
        }
    }
}
