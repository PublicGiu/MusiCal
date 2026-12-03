package com.example.musicplayer.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Process
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.MediaStyleNotificationHelper
import androidx.media3.session.SessionCommands
import com.example.musicplayer.MainActivity
import com.example.musicplayer.R
import com.example.musicplayer.data.AppPreferences
import com.example.musicplayer.data.LibraryCacheRepository
import com.example.musicplayer.widget.WidgetStateStore
import com.example.musicplayer.widget.resolveEffectivePlayingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Servizio di riproduzione in background basato su AndroidX Media3 MediaSessionService
 * e gestito da un'istanza di ExoPlayer.
 *
 * Configurato per gestire sessioni audio, controlli da notifica di sistema e lock screen.
 */
class PlaybackService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var bitmapLoader: Media3BitmapLoader? = null
    private var isForegroundActive = false
    private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        ensurePlaybackNotificationChannel()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.playback_notification_channel_name)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_music_note)
            }
        setMediaNotificationProvider(notificationProvider)

        // Configurazione degli AudioAttributes per la gestione automatica dell'Audio Focus di sistema
        val audioAttributes = androidx.media3.common.AudioAttributes.Builder()
            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(androidx.media3.common.C.USAGE_MEDIA)
            .build()

        // Pre-allocazione deterministica della sessione audio di sistema
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val allocatedAudioSessionId = audioManager.generateAudioSessionId()

        // Creazione dell'istanza di ExoPlayer con gestione Audio Focus e disconnessione cuffie
        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(androidx.media3.common.C.WAKE_MODE_LOCAL)
            .build()

        exoPlayer.setAudioSessionId(allocatedAudioSessionId)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setAudioOffloadPreferences(
                TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED)
                    .build()
            )
            .build()
        player = exoPlayer

        // Inizializzazione immediata di equalizzatore ed effetti hardware collegati alla sessione audio pre-allocata
        EqualizerManager.init(this, allocatedAudioSessionId)
        exoPlayer.addListener(object : androidx.media3.common.Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != androidx.media3.common.C.AUDIO_SESSION_ID_UNSET && audioSessionId != 0) {
                    EqualizerManager.init(this@PlaybackService, audioSessionId)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                syncWidgetFromPlayer(exoPlayer)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncWidgetFromPlayer(exoPlayer)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                syncWidgetFromPlayer(exoPlayer)
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                syncWidgetFromPlayer(exoPlayer)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                syncWidgetFromPlayer(exoPlayer)
            }
        })

        // PendingIntent per consentire all'utente di toccare la notifica e riaprire l'app
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // ForwardingPlayer per garantire l'avvio immediato della riproduzione
        // al passaggio traccia successivo/precedente anche se il lettore era in pausa
        val autoPlayForwardingPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun seekToNextMediaItem() {
                super.seekToNextMediaItem()
                play()
            }

            override fun seekToPreviousMediaItem() {
                super.seekToPreviousMediaItem()
                play()
            }

            override fun seekToNext() {
                super.seekToNext()
                play()
            }

            override fun seekToPrevious() {
                super.seekToPrevious()
                play()
            }
        }

        // Configurazione del BitmapLoader per copertine su notifiche e lock screen
        val loader = Media3BitmapLoader(this)
        bitmapLoader = loader

        // Configurazione della MediaSession associata al ForwardingPlayer
        // con verifica del chiamante e restrizione dei comandi concessi (CWE-284)
        mediaSession = MediaSession.Builder(this, autoPlayForwardingPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .setBitmapLoader(loader)
            .setCallback(object : MediaSession.Callback {
                override fun onDisconnected(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ) {
                    if (isSelfOrNotificationController(session, controller)) {
                        // Ripristina il volume se la UI si disconnette durante un fade-out dello Sleep Timer
                        player?.let { p ->
                            if (p.volume < 0.99f) {
                                p.volume = 1.0f
                            }
                        }
                    }
                    super.onDisconnected(session, controller)
                }

                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo
                ): MediaSession.ConnectionResult {
                    if (isSelfOrNotificationController(session, controller)) {
                        return MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
                    }
                    if (isTrustedSystemController(session, controller)) {
                        val safePlayerCommands = Player.Commands.Builder()
                            .addAll(
                                Player.COMMAND_PLAY_PAUSE,
                                Player.COMMAND_SEEK_TO_NEXT,
                                Player.COMMAND_SEEK_TO_PREVIOUS,
                                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                                Player.COMMAND_STOP,
                                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                                Player.COMMAND_GET_METADATA,
                                Player.COMMAND_GET_TIMELINE,
                                Player.COMMAND_GET_AUDIO_ATTRIBUTES,
                                Player.COMMAND_GET_VOLUME,
                                Player.COMMAND_GET_DEVICE_VOLUME
                            )
                            .build()
                        return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                            .setAvailableSessionCommands(SessionCommands.EMPTY)
                            .setAvailablePlayerCommands(safePlayerCommands)
                            .build()
                    }
                    return MediaSession.ConnectionResult.reject()
                }
            })
            .build()
    }

    @OptIn(UnstableApi::class)
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        val session = mediaSession ?: return null
        return if (
            isSelfOrNotificationController(session, controllerInfo) ||
            isTrustedSystemController(session, controllerInfo)
        ) {
            session
        } else {
            null
        }
    }

    @OptIn(UnstableApi::class)
    private fun isSelfOrNotificationController(
        session: MediaSession,
        controllerInfo: MediaSession.ControllerInfo
    ): Boolean {
        val isOwnApp = controllerInfo.uid == Process.myUid() &&
            controllerInfo.packageName == packageName
        return isOwnApp || session.isMediaNotificationController(controllerInfo)
    }

    @OptIn(UnstableApi::class)
    private fun isTrustedSystemController(
        session: MediaSession,
        controllerInfo: MediaSession.ControllerInfo
    ): Boolean {
        return controllerInfo.uid == Process.SYSTEM_UID ||
            controllerInfo.isTrusted ||
            session.isAutomotiveController(controllerInfo) ||
            session.isAutoCompanionController(controllerInfo)
    }

    @OptIn(UnstableApi::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        val action = intent?.action
        val token = intent?.getStringExtra(EXTRA_INTERNAL_TOKEN)
        when (action) {
            ACTION_START_FOREGROUND -> {
                if (token == INTERNAL_FOREGROUND_TOKEN) {
                    // Promozione sicura: se Media3 è già in foreground con la notifica MediaStyle
                    // NON sovrascriviamo ID 1001 con una notifica semplice (che farebbe sparire il miniplayer in lock screen).
                    promoteToForegroundSafely()
                } else if (player?.playWhenReady != true) {
                    stopSelfResult(startId)
                }
            }
            ACTION_WIDGET_PLAY_PAUSE,
            ACTION_WIDGET_NEXT,
            ACTION_WIDGET_PREVIOUS -> {
                if (token == INTERNAL_FOREGROUND_TOKEN) {
                    val startedInForeground = intent.getBooleanExtra(EXTRA_STARTED_IN_FOREGROUND, true)
                    if (startedInForeground) {
                        promoteToForegroundSafely()
                    }
                    handleWidgetAction(action)
                } else if (player?.playWhenReady != true) {
                    stopSelfResult(startId)
                }
            }
        }
        return result
    }

    private fun handleWidgetAction(action: String) {
        val exo = player ?: return
        when (action) {
            ACTION_WIDGET_PLAY_PAUSE -> {
                if (exo.mediaItemCount == 0) {
                    startPlaybackFromCachedLibrary(exo)
                } else if (exo.isPlaying) {
                    exo.pause()
                } else {
                    if (exo.playbackState == Player.STATE_ENDED) {
                        exo.seekToDefaultPosition(0)
                    }
                    exo.play()
                }
            }
            ACTION_WIDGET_NEXT -> {
                if (exo.mediaItemCount == 0) {
                    startPlaybackFromCachedLibrary(exo)
                } else if (exo.hasNextMediaItem()) {
                    exo.seekToNextMediaItem()
                    exo.play()
                }
            }
            ACTION_WIDGET_PREVIOUS -> {
                if (exo.mediaItemCount == 0) {
                    startPlaybackFromCachedLibrary(exo)
                } else if (exo.currentPosition > 3_000L) {
                    exo.seekTo(0L)
                } else if (exo.hasPreviousMediaItem()) {
                    exo.seekToPreviousMediaItem()
                    exo.play()
                } else {
                    exo.seekTo(0L)
                }
            }
        }
        syncWidgetFromPlayer(exo)
    }

    private fun startPlaybackFromCachedLibrary(exo: ExoPlayer) {
        widgetScope.launch {
            val prefs = AppPreferences(applicationContext)
            val cached = LibraryCacheRepository(applicationContext).loadCache(
                expectedSourceMode = prefs.getAudioSourceMode(),
                expectedCustomFolders = prefs.getCustomFolders()
            )
            val tracks = cached?.first.orEmpty()
            if (tracks.isEmpty()) {
                withContext(Dispatchers.Main) {
                    val launchIntent = Intent(this@PlaybackService, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                    startActivity(launchIntent)
                }
                return@launch
            }
            val savedId = prefs.getLastPlayedTrackId()
            val startIdx = tracks.indexOfFirst { it.id == savedId }.takeIf { it >= 0 } ?: 0
            val savedPos = if (tracks[startIdx].id == savedId) prefs.getLastPlaybackPositionMs().coerceAtLeast(0L) else 0L
            val items = tracks.map { track ->
                val metaBuilder = MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                track.albumArtUri?.let { metaBuilder.setArtworkUri(it) }
                MediaItem.Builder()
                    .setMediaId(track.id.toString())
                    .setUri(track.uri)
                    .setMediaMetadata(metaBuilder.build())
                    .build()
            }
            withContext(Dispatchers.Main) {
                if (player === exo && exo.mediaItemCount == 0) {
                    exo.setMediaItems(items, startIdx, savedPos)
                    exo.prepare()
                    exo.play()
                }
            }
        }
    }

    private fun syncWidgetFromPlayer(exo: ExoPlayer) {
        val currentItem = exo.currentMediaItem ?: return
        val trackId = currentItem.mediaId.toLongOrNull() ?: -1L
        val meta = currentItem.mediaMetadata
        val title = meta.title?.toString()?.takeIf { it.isNotBlank() } ?: return
        val artist = meta.artist?.toString().orEmpty()
        val album = meta.albumTitle?.toString().orEmpty()
        val artUri = meta.artworkUri
        val playing = resolveEffectivePlayingState(
            isPlaying = exo.isPlaying,
            playWhenReady = exo.playWhenReady,
            playbackState = exo.playbackState
        )

        widgetScope.launch {
            WidgetStateStore.syncAndRefreshWidgets(
                context = applicationContext,
                trackId = trackId,
                title = title,
                artist = artist,
                album = album,
                albumArtUri = artUri,
                isPlaying = playing
            )
        }
    }

    @OptIn(UnstableApi::class)
    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        isForegroundActive = startInForegroundRequired
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    private fun ensurePlaybackNotificationChannel() {
        val notificationManager = getSystemService(NotificationManager::class.java) ?: return
        if (notificationManager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.playback_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    @OptIn(UnstableApi::class)
    private fun promoteToForegroundSafely() {
        val session = mediaSession
        val itemCount = player?.mediaItemCount ?: 0
        when (resolveForegroundPromotionStrategy(isForegroundActive, session != null, itemCount)) {
            ForegroundPromotionStrategy.SKIP_ALREADY_FOREGROUND -> {
                // Media3 sta già gestendo la notifica MediaStyle attiva in foreground su ID 1001.
                return
            }
            ForegroundPromotionStrategy.DELEGATE_TO_MEDIA3 -> {
                if (session != null) {
                    onUpdateNotification(session, /* startInForegroundRequired= */ true)
                }
                if (!isForegroundActive) {
                    promoteToForegroundWithMediaStyleFallback(session)
                }
            }
            ForegroundPromotionStrategy.MEDIA_STYLE_FALLBACK -> {
                promoteToForegroundWithMediaStyleFallback(session)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun promoteToForegroundWithMediaStyleFallback(session: MediaSession?) {
        ensurePlaybackNotificationChannel()
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val currentMeta = player?.currentMediaItem?.mediaMetadata
        val title = currentMeta?.title?.toString()?.takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
        val artist = currentMeta?.artist?.toString()?.takeIf { it.isNotBlank() }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentTitle(title)
            .apply { if (artist != null) setContentText(artist) }
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        if (session != null) {
            builder.setStyle(MediaStyleNotificationHelper.MediaStyle(session))
        }
        try {
            startForeground(
                FALLBACK_NOTIFICATION_ID,
                builder.build(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
            isForegroundActive = true
        } catch (_: Exception) {
            // Il sistema può bloccare la promozione in scenari restrittivi; Media3 tenterà al primo update.
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Arrestiamo il servizio dai recenti solo quando la riproduzione è effettivamente ferma o terminata.
        val activePlayer = player
        val shouldStop = activePlayer == null || shouldStopServiceOnTaskRemoved(
            isPlaying = activePlayer.isPlaying,
            playWhenReady = activePlayer.playWhenReady,
            playbackState = activePlayer.playbackState,
            mediaItemCount = activePlayer.mediaItemCount
        )
        if (shouldStop) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        isForegroundActive = false
        widgetScope.cancel()
        EqualizerManager.release()
        bitmapLoader?.close()
        bitmapLoader = null
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        player = null
        super.onDestroy()
    }

    internal enum class ForegroundPromotionStrategy {
        SKIP_ALREADY_FOREGROUND,
        DELEGATE_TO_MEDIA3,
        MEDIA_STYLE_FALLBACK
    }

    companion object {
        const val ACTION_START_FOREGROUND = "com.example.musicplayer.action.START_FOREGROUND"
        const val ACTION_WIDGET_PLAY_PAUSE = "com.example.musicplayer.action.WIDGET_PLAY_PAUSE"
        const val ACTION_WIDGET_NEXT = "com.example.musicplayer.action.WIDGET_NEXT"
        const val ACTION_WIDGET_PREVIOUS = "com.example.musicplayer.action.WIDGET_PREVIOUS"
        const val EXTRA_INTERNAL_TOKEN = "com.example.musicplayer.extra.INTERNAL_TOKEN"
        const val EXTRA_STARTED_IN_FOREGROUND = "com.example.musicplayer.extra.STARTED_IN_FOREGROUND"
        internal val INTERNAL_FOREGROUND_TOKEN: String = java.util.UUID.randomUUID().toString()
        const val CHANNEL_ID = "musical_playback_channel"
        const val FALLBACK_NOTIFICATION_ID = 1001

        internal fun resolveForegroundPromotionStrategy(
            isForegroundActive: Boolean,
            hasMediaSession: Boolean,
            mediaItemCount: Int
        ): ForegroundPromotionStrategy {
            return when {
                isForegroundActive && hasMediaSession && mediaItemCount > 0 ->
                    ForegroundPromotionStrategy.SKIP_ALREADY_FOREGROUND
                hasMediaSession && mediaItemCount > 0 ->
                    ForegroundPromotionStrategy.DELEGATE_TO_MEDIA3
                else ->
                    ForegroundPromotionStrategy.MEDIA_STYLE_FALLBACK
            }
        }

        /**
         * Determina se `PlaybackService` deve arrestarsi alla rimozione del task dai recenti.
         * Restituisce false finché c'è riproduzione attiva o `playWhenReady = true` (es. buffering
         * o perdita transitoria dell'Audio Focus) su una coda non vuota e non terminata.
         */
        fun shouldStopServiceOnTaskRemoved(
            isPlaying: Boolean,
            playWhenReady: Boolean,
            playbackState: Int,
            mediaItemCount: Int
        ): Boolean {
            if (mediaItemCount <= 0) return true
            if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) return true
            return !isPlaying && !playWhenReady
        }
    }
}
