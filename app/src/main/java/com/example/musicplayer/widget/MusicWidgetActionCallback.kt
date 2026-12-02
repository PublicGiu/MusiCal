package com.example.musicplayer.widget

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.example.musicplayer.playback.PlaybackService

/**
 * Callback Jetpack Glance per i controlli rapidi del widget Home Screen
 * (Play/Pausa, Brano precedente, Brano successivo) instradati direttamente a [PlaybackService]
 * senza dover aprire l'Activity.
 */
class MusicWidgetActionCallback : ActionCallback {

    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val actionName = parameters[KEY_WIDGET_ACTION] ?: return
        val serviceAction = when (actionName) {
            ACTION_PLAY_PAUSE -> PlaybackService.ACTION_WIDGET_PLAY_PAUSE
            ACTION_NEXT -> PlaybackService.ACTION_WIDGET_NEXT
            ACTION_PREVIOUS -> PlaybackService.ACTION_WIDGET_PREVIOUS
            else -> return
        }

        val intent = Intent(context, PlaybackService::class.java).apply {
            action = serviceAction
            putExtra(PlaybackService.EXTRA_INTERNAL_TOKEN, PlaybackService.INTERNAL_FOREGROUND_TOKEN)
        }

        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (_: ForegroundServiceStartNotAllowedException) {
            try {
                context.startService(intent)
            } catch (_: Exception) {}
        } catch (_: Exception) {}
    }

    companion object {
        val KEY_WIDGET_ACTION = ActionParameters.Key<String>("widget_action")
        const val ACTION_PLAY_PAUSE = "play_pause"
        const val ACTION_NEXT = "next"
        const val ACTION_PREVIOUS = "previous"
    }
}
