package com.example.musicplayer.widget

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.glance.material3.ColorProviders
import com.example.musicplayer.ui.theme.LocalMusicDarkBackground
import com.example.musicplayer.ui.theme.LocalMusicDarkPrimaryContainer
import com.example.musicplayer.ui.theme.LocalMusicDarkSurfaceCard
import com.example.musicplayer.ui.theme.LocalMusicDarkSurfaceVariant
import com.example.musicplayer.ui.theme.LocalMusicDarkTextPrimary
import com.example.musicplayer.ui.theme.LocalMusicDarkTextSecondary
import com.example.musicplayer.ui.theme.LocalMusicLightBackground
import com.example.musicplayer.ui.theme.LocalMusicLightOnPrimaryContainer
import com.example.musicplayer.ui.theme.LocalMusicLightPrimaryContainer
import com.example.musicplayer.ui.theme.LocalMusicLightSurfaceCard
import com.example.musicplayer.ui.theme.LocalMusicLightSurfaceVariant
import com.example.musicplayer.ui.theme.LocalMusicLightTextPrimary
import com.example.musicplayer.ui.theme.LocalMusicLightTextSecondary
import com.example.musicplayer.ui.theme.LocalMusicVioletDark
import com.example.musicplayer.ui.theme.LocalMusicVioletLight
import com.example.musicplayer.ui.theme.LocalMusicVioletNeon
import com.example.musicplayer.ui.theme.LocalMusicVioletPrimary
import com.example.musicplayer.ui.theme.LocalMusicVioletSoft

/**
 * Schema colori Material 3 per il Widget Jetpack Glance allineato alla palette MusiCal
 * (Obsidian & Electric Violet in Dark Mode, Soft Lavender & Platinum Mist in Light Mode).
 */
object MusicWidgetColorScheme {
    private val DarkColors = darkColorScheme(
        primary = LocalMusicVioletNeon,
        onPrimary = Color.White,
        primaryContainer = LocalMusicDarkPrimaryContainer,
        onPrimaryContainer = LocalMusicVioletSoft,
        secondary = LocalMusicVioletLight,
        onSecondary = LocalMusicDarkBackground,
        background = LocalMusicDarkBackground,
        onBackground = LocalMusicDarkTextPrimary,
        surface = LocalMusicDarkSurfaceCard,
        onSurface = LocalMusicDarkTextPrimary,
        surfaceVariant = LocalMusicDarkSurfaceVariant,
        onSurfaceVariant = LocalMusicDarkTextSecondary
    )

    private val LightColors = lightColorScheme(
        primary = LocalMusicVioletDark,
        onPrimary = Color.White,
        primaryContainer = LocalMusicLightPrimaryContainer,
        onPrimaryContainer = LocalMusicLightOnPrimaryContainer,
        secondary = LocalMusicVioletPrimary,
        onSecondary = Color.White,
        background = LocalMusicLightBackground,
        onBackground = LocalMusicLightTextPrimary,
        surface = LocalMusicLightSurfaceCard,
        onSurface = LocalMusicLightTextPrimary,
        surfaceVariant = LocalMusicLightSurfaceVariant,
        onSurfaceVariant = LocalMusicLightTextSecondary
    )

    val colors = ColorProviders(
        light = LightColors,
        dark = DarkColors
    )
}
