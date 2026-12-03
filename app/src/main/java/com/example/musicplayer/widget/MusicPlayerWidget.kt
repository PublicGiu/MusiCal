package com.example.musicplayer.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.example.musicplayer.MainActivity
import com.example.musicplayer.R

/**
 * Widget Home Screen di MusiCal realizzato con Jetpack Glance (Material 3).
 *
 * Supporta 3 layout responsive tramite [SizeMode.Exact] (4x1 Compatto, 4x2 Medio, 4x3+ Espanso)
 * con look minimale a 3 controlli (Precedente, Play/Pausa, Successivo) e apertura diretta
 * del Player a schermo intero al tap su copertina o titolo.
 */
class MusicPlayerWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        WidgetStateStore.ensureInitialized(context)

        provideContent {
            // Lettura reattiva sia dello stato Glance (persistito da updateAppWidgetState)
            // sia dello StateFlow in memoria per ricomposizioni immediate dentro la sessione attiva.
            val glancePrefs = currentState<Preferences>()
            val liveState by WidgetStateStore.stateFlow.collectAsState()
            val state = remember(glancePrefs, liveState) {
                if (liveState.hasTrack) {
                    liveState
                } else {
                    WidgetStateStore.fromGlancePreferences(glancePrefs) ?: liveState
                }
            }
            val coverBitmap = remember(state.hasCover, state.coverVersion) {
                if (state.hasCover) WidgetStateStore.loadCoverBitmap(context) else null
            }

            GlanceTheme(colors = MusicWidgetColorScheme.colors) {
                val size = LocalSize.current
                val tier = resolveWidgetSizeTier(size.width.value, size.height.value)

                if (!state.hasTrack) {
                    EmptyWidgetContent(context = context)
                } else {
                    when (tier) {
                        WidgetSizeTier.COMPACT -> CompactWidgetContent(
                            context = context,
                            state = state,
                            coverBitmap = coverBitmap
                        )
                        WidgetSizeTier.MEDIUM -> MediumWidgetContent(
                            context = context,
                            state = state,
                            coverBitmap = coverBitmap
                        )
                        WidgetSizeTier.EXPANDED -> ExpandedWidgetContent(
                            context = context,
                            state = state,
                            coverBitmap = coverBitmap
                        )
                    }
                }
            }
        }
    }
}

private fun openAppAction(context: Context, openFullPlayer: Boolean): Action {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        if (openFullPlayer) {
            putExtra(MainActivity.EXTRA_OPEN_FULL_PLAYER, true)
        }
    }
    return actionStartActivity(intent)
}

private fun playbackAction(actionName: String): Action {
    return actionRunCallback<MusicWidgetActionCallback>(
        actionParametersOf(MusicWidgetActionCallback.KEY_WIDGET_ACTION to actionName)
    )
}

@Composable
private fun EmptyWidgetContent(context: Context) {
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(GlanceTheme.colors.surface)
            .clickable(openAppAction(context, openFullPlayer = false))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = GlanceModifier
                .size(46.dp)
                .cornerRadius(12.dp)
                .background(GlanceTheme.colors.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_music_note),
                contentDescription = null,
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
                modifier = GlanceModifier.size(24.dp)
            )
        }
        Spacer(modifier = GlanceModifier.width(12.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = context.getString(R.string.widget_empty_title),
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            Text(
                text = context.getString(R.string.widget_empty_subtitle),
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp
                )
            )
        }
        Spacer(modifier = GlanceModifier.width(8.dp))
        PlayPauseButton(
            isPlaying = false,
            size = 42.dp,
            iconSize = 22.dp,
            contentDescription = context.getString(R.string.play)
        )
    }
}

@Composable
private fun CompactWidgetContent(
    context: Context,
    state: MusicWidgetState,
    coverBitmap: Bitmap?
) {
    val openPlayer = openAppAction(context, openFullPlayer = true)
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(GlanceTheme.colors.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WidgetCoverArt(
            coverBitmap = coverBitmap,
            size = 46.dp,
            cornerRadius = 11.dp,
            onClick = openPlayer
        )
        Spacer(modifier = GlanceModifier.width(10.dp))
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(openPlayer)
        ) {
            Text(
                text = state.title,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            Text(
                text = state.artist,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 12.sp
                )
            )
        }
        Spacer(modifier = GlanceModifier.width(6.dp))
        MinimalControlsRow(
            context = context,
            isPlaying = state.isPlaying,
            skipButtonSize = 34.dp,
            playButtonSize = 40.dp,
            iconSize = 20.dp
        )
    }
}

@Composable
private fun MediumWidgetContent(
    context: Context,
    state: MusicWidgetState,
    coverBitmap: Bitmap?
) {
    val openPlayer = openAppAction(context, openFullPlayer = true)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(24.dp)
            .background(GlanceTheme.colors.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .clickable(openPlayer),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WidgetCoverArt(
                coverBitmap = coverBitmap,
                size = 64.dp,
                cornerRadius = 14.dp,
                onClick = openPlayer
            )
            Spacer(modifier = GlanceModifier.width(12.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = state.title,
                    maxLines = 1,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = state.artist,
                    maxLines = 1,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurfaceVariant,
                        fontSize = 13.sp
                    )
                )
                if (state.album.isNotBlank()) {
                    Spacer(modifier = GlanceModifier.height(1.dp))
                    Text(
                        text = state.album,
                        maxLines = 1,
                        style = TextStyle(
                            color = GlanceTheme.colors.onSurfaceVariant,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }
        Spacer(modifier = GlanceModifier.height(10.dp))
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MinimalControlsRow(
                context = context,
                isPlaying = state.isPlaying,
                skipButtonSize = 42.dp,
                playButtonSize = 48.dp,
                iconSize = 24.dp,
                spacing = 18.dp
            )
        }
    }
}

@Composable
private fun ExpandedWidgetContent(
    context: Context,
    state: MusicWidgetState,
    coverBitmap: Bitmap?
) {
    val openPlayer = openAppAction(context, openFullPlayer = true)
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(26.dp)
            .background(GlanceTheme.colors.surface)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically
    ) {
        WidgetCoverArt(
            coverBitmap = coverBitmap,
            size = 112.dp,
            cornerRadius = 18.dp,
            onClick = openPlayer
        )
        Spacer(modifier = GlanceModifier.height(10.dp))
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .clickable(openPlayer),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = state.title,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
            )
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = state.artist,
                maxLines = 1,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurfaceVariant,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            )
        }
        Spacer(modifier = GlanceModifier.height(12.dp))
        MinimalControlsRow(
            context = context,
            isPlaying = state.isPlaying,
            skipButtonSize = 44.dp,
            playButtonSize = 52.dp,
            iconSize = 26.dp,
            spacing = 22.dp
        )
    }
}

@Composable
private fun WidgetCoverArt(
    coverBitmap: Bitmap?,
    size: Dp,
    cornerRadius: Dp,
    onClick: Action
) {
    Box(
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(cornerRadius)
            .background(GlanceTheme.colors.primaryContainer)
            .clickable(onClick),
        contentAlignment = Alignment.Center
    ) {
        if (coverBitmap != null) {
            Image(
                provider = ImageProvider(coverBitmap),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(cornerRadius)
            )
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_music_note),
                contentDescription = null,
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer),
                modifier = GlanceModifier.size(size * 0.5f)
            )
        }
    }
}

@Composable
private fun MinimalControlsRow(
    context: Context,
    isPlaying: Boolean,
    skipButtonSize: Dp,
    playButtonSize: Dp,
    iconSize: Dp,
    spacing: Dp = 4.dp
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = GlanceModifier
                .size(skipButtonSize)
                .cornerRadius(skipButtonSize / 2)
                .clickable(playbackAction(MusicWidgetActionCallback.ACTION_PREVIOUS)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_skip_previous),
                contentDescription = context.getString(R.string.skip_previous),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
                modifier = GlanceModifier.size(iconSize)
            )
        }
        Spacer(modifier = GlanceModifier.width(spacing))
        PlayPauseButton(
            isPlaying = isPlaying,
            size = playButtonSize,
            iconSize = iconSize,
            contentDescription = if (isPlaying) {
                context.getString(R.string.pause)
            } else {
                context.getString(R.string.play)
            }
        )
        Spacer(modifier = GlanceModifier.width(spacing))
        Box(
            modifier = GlanceModifier
                .size(skipButtonSize)
                .cornerRadius(skipButtonSize / 2)
                .clickable(playbackAction(MusicWidgetActionCallback.ACTION_NEXT)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_skip_next),
                contentDescription = context.getString(R.string.skip_next),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
                modifier = GlanceModifier.size(iconSize)
            )
        }
    }
}

@Composable
private fun PlayPauseButton(
    isPlaying: Boolean,
    size: Dp,
    iconSize: Dp,
    contentDescription: String
) {
    Box(
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(size / 2)
            .background(GlanceTheme.colors.primary)
            .clickable(playbackAction(MusicWidgetActionCallback.ACTION_PLAY_PAUSE)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(
                if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
            ),
            contentDescription = contentDescription,
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimary),
            modifier = GlanceModifier.size(iconSize)
        )
    }
}
