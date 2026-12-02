package com.example.musicplayer

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.musicplayer.data.ThemeMode
import com.example.musicplayer.ui.MainScreen
import com.example.musicplayer.ui.MusicViewModel
import com.example.musicplayer.ui.theme.MusicPlayerTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MusicViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Abilita la visualizzazione edge-to-edge nativa di Android 16
        enableEdgeToEdge()
        handleWidgetLaunchIntent(intent)

        setContent {
            val appLanguage by viewModel.appLanguage.collectAsStateWithLifecycle()
            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
            val dynamicColor by viewModel.isDynamicColorEnabled.collectAsStateWithLifecycle()
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            MusicPlayerTheme(darkTheme = darkTheme, dynamicColor = dynamicColor) {
                MainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetLaunchIntent(intent)
    }

    private fun handleWidgetLaunchIntent(launchIntent: Intent?) {
        if (launchIntent?.getBooleanExtra(EXTRA_OPEN_FULL_PLAYER, false) == true) {
            launchIntent.removeExtra(EXTRA_OPEN_FULL_PLAYER)
            viewModel.requestOpenFullScreenPlayer()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
    }

    companion object {
        const val EXTRA_OPEN_FULL_PLAYER = "com.example.musicplayer.extra.OPEN_FULL_PLAYER"
    }
}
