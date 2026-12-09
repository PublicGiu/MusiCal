package com.example.musicplayer.ui.components

import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.example.musicplayer.R
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import com.example.musicplayer.data.ArtistInfo
import com.example.musicplayer.data.ArtistInfoRepository
import com.example.musicplayer.data.AudioTrack
import com.example.musicplayer.data.LyricsData
import com.example.musicplayer.data.PlaybackContext
import com.example.musicplayer.data.extractMainArtist
import com.example.musicplayer.data.formatDurationMs
import com.example.musicplayer.data.isCollabArtist
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenPlayerSheet(
    currentTrack: AudioTrack?,
    isPlaying: Boolean,
    durationMs: Long,
    isShuffleEnabled: Boolean,
    repeatMode: Int,
    isAutoplayEnabled: Boolean,
    onDismissRequest: () -> Unit,
    onPlayPauseClick: () -> Unit,
    onPreviousClick: () -> Unit,
    onNextClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onRepeatClick: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onQueueClick: () -> Unit,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    currentPositionMs: Long = 0L,
    currentPositionProvider: () -> Long = { currentPositionMs },
    queue: List<AudioTrack> = emptyList(),
    currentQueueIndex: Int = 0,
    onSkipToQueueItem: (Int) -> Unit = {},
    onAlbumClick: (() -> Unit)? = null,
    currentLyrics: LyricsData? = null,
    onAddToQueueClick: ((AudioTrack) -> Unit)? = null,
    onAddToPlaylistClick: ((AudioTrack) -> Unit)? = null,
    onAddToFavoritesClick: ((AudioTrack) -> Unit)? = null,
    isFavorite: Boolean = false,
    onAutoTagClick: ((AudioTrack) -> Unit)? = null,
    playbackContext: PlaybackContext = PlaybackContext.Library,
    onContextClick: (() -> Unit)? = null,
    onArtistClick: ((String) -> Unit)? = null,
    onOpenSleepTimer: () -> Unit = {},
    artistInfoRepository: ArtistInfoRepository? = null,
    referenceTrackTitles: List<String> = emptyList(),
    referenceAlbumTitles: List<String> = emptyList(),
    isFetchingLyrics: Boolean = false,
    lyricsFetchNotFoundTrackId: Long? = null,
    onFetchLyricsClick: ((AudioTrack) -> Unit)? = null
) {
    val context = LocalContext.current
    var isLyricsViewActive by remember { mutableStateOf(false) }
    var isGestureStartedInLyrics by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            if (targetValue == SheetValue.Hidden && isGestureStartedInLyrics) {
                false
            } else {
                true
            }
        }
    )
    var menuExpanded by remember { mutableStateOf(false) }

    val currentArtistName = currentTrack?.artist?.trim().orEmpty()
    val displayArtistName = remember(currentArtistName) {
        if (isCollabArtist(currentArtistName)) {
            currentArtistName
        } else {
            extractMainArtist(currentArtistName).ifBlank { currentArtistName }
        }
    }
    val effectiveReferenceTracks = remember(referenceTrackTitles, currentTrack) {
        if (referenceTrackTitles.isNotEmpty()) {
            referenceTrackTitles
        } else {
            listOfNotNull(currentTrack?.title?.takeIf { it.isNotBlank() })
        }
    }
    val effectiveReferenceAlbums = remember(referenceAlbumTitles, currentTrack) {
        if (referenceAlbumTitles.isNotEmpty()) {
            referenceAlbumTitles
        } else {
            listOfNotNull(currentTrack?.album?.takeIf { it.isNotBlank() })
        }
    }
    val activeLocaleTag = LocalConfiguration.current.locales.toLanguageTags()
    val initialCachedArtistInfo = remember(displayArtistName, artistInfoRepository, activeLocaleTag) {
        if (displayArtistName.isNotBlank()) {
            artistInfoRepository?.peekCachedArtistInfo(displayArtistName)
        } else null
    }
    val artistInfoFlow = remember(displayArtistName, artistInfoRepository, effectiveReferenceTracks, effectiveReferenceAlbums, activeLocaleTag) {
        if (displayArtistName.isNotBlank() && artistInfoRepository != null) {
            artistInfoRepository.getArtistInfoFlow(
                artistName = displayArtistName,
                referenceTrackTitles = effectiveReferenceTracks,
                referenceAlbumTitles = effectiveReferenceAlbums
            )
        } else null
    }
    val artistInfo by (artistInfoFlow?.collectAsStateWithLifecycle(initialValue = initialCachedArtistInfo)
        ?: remember(initialCachedArtistInfo) { mutableStateOf(initialCachedArtistInfo) })

    val trackHasLyricsOrInstrumental = (currentLyrics != null &&
        (currentLyrics.lines.isNotEmpty() || currentLyrics.isInstrumental)) ||
        currentTrack?.isInstrumental() == true

    val latestLyrics by rememberUpdatedState(currentLyrics)
    val latestIsFetchingLyrics by rememberUpdatedState(isFetchingLyrics)
    val latestLyricsNotFoundTrackId by rememberUpdatedState(lyricsFetchNotFoundTrackId)
    val latestOnFetchLyricsClick by rememberUpdatedState(onFetchLyricsClick)

    LaunchedEffect(isLyricsViewActive, currentTrack?.id) {
        val activeTrack = currentTrack
        if (isLyricsViewActive && activeTrack != null && latestOnFetchLyricsClick != null) {
            kotlinx.coroutines.delay(140L)
            val freshLyrics = latestLyrics
            val stillMissing = (freshLyrics == null ||
                (freshLyrics.trackId != activeTrack.id) ||
                (freshLyrics.lines.isEmpty() && !freshLyrics.isInstrumental)) &&
                !activeTrack.isInstrumental()
            if (stillMissing && !latestIsFetchingLyrics && latestLyricsNotFoundTrackId != activeTrack.id) {
                latestOnFetchLyricsClick?.invoke(activeTrack)
            }
        }
    }

    // Coda effettiva per il Pager: usa la coda completa o la traccia corrente come fallback
    val effectiveQueue = remember(queue, currentTrack) {
        if (queue.isNotEmpty()) {
            queue
        } else if (currentTrack != null) {
            listOf(currentTrack)
        } else {
            emptyList()
        }
    }

    val initialPage = remember {
        if (effectiveQueue.isEmpty()) 0
        else currentQueueIndex.coerceIn(0, effectiveQueue.size - 1)
    }

    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { effectiveQueue.size }
    )

    val currentOnSkipToQueueItem by rememberUpdatedState(onSkipToQueueItem)
    val latestQueueIndex by rememberUpdatedState(currentQueueIndex)
    val latestEffectiveQueue by rememberUpdatedState(effectiveQueue)
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    // Sincronizzazione con ExoPlayer: quando l'utente trascina manualmente la copertina e il Pager si assesta
    LaunchedEffect(pagerState) {
        var userDragged = false
        snapshotFlow { Triple(pagerState.isScrollInProgress, pagerState.settledPage, isProgrammaticScroll) }
            .collect { (inProgress, settledPage, programmatic) ->
                if (inProgress && !programmatic) {
                    userDragged = true
                }
                if (!inProgress && !programmatic && userDragged) {
                    userDragged = false
                    val queueSnapshot = latestEffectiveQueue
                    val targetQueueIdx = latestQueueIndex
                    if (queueSnapshot.isNotEmpty() && settledPage in queueSnapshot.indices && settledPage != targetQueueIdx) {
                        currentOnSkipToQueueItem(settledPage)
                    }
                }
            }
    }

    // Sincronizzazione inversa: se il brano cambia dall'esterno (fine brano, notifiche, tasti Next/Prev),
    // aggiorna la posizione del Pager con transizione animata senza innescare un falso swipe
    LaunchedEffect(currentQueueIndex, effectiveQueue) {
        if (effectiveQueue.isNotEmpty() && currentQueueIndex in 0 until pagerState.pageCount) {
            if (pagerState.currentPage != currentQueueIndex) {
                isProgrammaticScroll = true
                try {
                    if (isLyricsViewActive) {
                        pagerState.scrollToPage(currentQueueIndex)
                    } else {
                        pagerState.animateScrollToPage(currentQueueIndex)
                    }
                } finally {
                    isProgrammaticScroll = false
                }
            }
        }
    }

    // 1. Estrazione dinamica della Palette dalla copertina della traccia corrente (solo su cambio confermato)
    val defaultFallbackColor = Color(0xFF261947) // Viola profondo abbinato all'icona
    var currentCoverDominantColor by remember { mutableStateOf(defaultFallbackColor) }

    LaunchedEffect(currentTrack?.id) {
        val artUri = currentTrack?.albumArtUri
        if (artUri == null) {
            currentCoverDominantColor = defaultFallbackColor
            return@LaunchedEffect
        }

        withContext(Dispatchers.IO) {
            try {
                val imageLoader = context.imageLoader
                val request = ImageRequest.Builder(context)
                    .data(artUri)
                    .size(128, 128) // Ridimensionamento per Palette: riduce consumo memoria e previene OOM
                    .allowHardware(false) // Necessario per consentire l'accesso ai pixel bitmap per Palette
                    .build()
                val result = imageLoader.execute(request)
                if (result is SuccessResult) {
                    val bitmap = (result.drawable as? BitmapDrawable)?.bitmap
                    if (bitmap != null) {
                        val palette = Palette.from(bitmap).generate()
                        // Ordine preferenziale per tema scuro: darkVibrant -> vibrant -> dominant -> fallback
                        val targetSwatch = palette.darkVibrantSwatch
                            ?: palette.vibrantSwatch
                            ?: palette.dominantSwatch
                        val extractedColor = targetSwatch?.rgb?.let { Color(it).copy(alpha = 1f) } ?: defaultFallbackColor
                        withContext(Dispatchers.Main) {
                            currentCoverDominantColor = extractedColor
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            currentCoverDominantColor = defaultFallbackColor
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        currentCoverDominantColor = defaultFallbackColor
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    currentCoverDominantColor = defaultFallbackColor
                }
            }
        }
    }

    // 2. Transizione animata del colore dominante (450 ms tween con FastOutSlowInEasing)
    val animatedDominantColor by animateColorAsState(
        targetValue = currentCoverDominantColor,
        animationSpec = tween(
            durationMillis = 450,
            easing = FastOutSlowInEasing
        ),
        label = "PlayerBackgroundGradientAnimation"
    )

    // 3. Effetto respiro e profondità della copertina grande (1.0f in riproduzione, 0.92f in pausa)
    val coverScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.92f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioLowBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "FullScreenCoverBreathingScale"
    )

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        dragHandle = null,
        containerColor = Color(0xFF0E0B16),
        scrimColor = Color.Black.copy(alpha = 0.75f),
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                        isGestureStartedInLyrics = false
                    }
                }
                .background(Color(0xFF0E0B16)) // Base solida opaca
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            animatedDominantColor, // Colore solido pieno in cima
                            Color(0xFF1B142E),     // Transizione morbida viola scuro
                            Color(0xFF0A0712)      // Ossidiana notte profondo in basso
                        )
                    )
                )
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = !isGestureStartedInLyrics
            ) {
                // 1. Schermata principale del Player a tutta altezza
                item {
                    Column(
                        modifier = Modifier
                            .fillParentMaxHeight()
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
            // 1. Top Bar interna: freccia in basso + sorgente/album + bilanciamento
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismissRequest) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.player_collapse_desc),
                        modifier = Modifier.size(32.dp),
                        tint = Color.White
                    )
                }

                val (headerCategory, headerTitle) = when (playbackContext) {
                    is PlaybackContext.Album -> stringResource(R.string.player_header_from_album) to playbackContext.title
                    is PlaybackContext.Playlist -> {
                        val playlistDisplayName = if (playbackContext.id == com.example.musicplayer.data.FAVORITES_PLAYLIST_ID || playbackContext.name == com.example.musicplayer.data.FAVORITES_PLAYLIST_NAME) {
                            stringResource(R.string.playlist_favorites_title)
                        } else {
                            playbackContext.name
                        }
                        stringResource(R.string.player_header_from_playlist) to playlistDisplayName
                    }
                    is PlaybackContext.Artist -> stringResource(R.string.player_header_from_artist) to playbackContext.name
                    is PlaybackContext.Library -> stringResource(R.string.player_header_from_library) to (currentTrack?.album?.takeIf { it.isNotBlank() } ?: stringResource(R.string.player_all_tracks))
                }
                val canClickHeader = onContextClick != null || onAlbumClick != null

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .then(
                            if (canClickHeader) Modifier.clickable { onContextClick?.invoke() ?: onAlbumClick?.invoke() }
                            else Modifier
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = headerCategory,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1
                    )
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.basicMarquee()
                    )
                }

                // Menu contestuale a tre puntini (Altre opzioni per il brano in riproduzione)
                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.player_more_options),
                            modifier = Modifier.size(28.dp),
                            tint = Color.White
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (currentTrack != null) {
                            if (onArtistClick != null && currentTrack.artist.isNotBlank()) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_menu_view_artist)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Person,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onArtistClick(currentTrack.artist)
                                    }
                                )
                            }
                            if (onAlbumClick != null && currentTrack.album.isNotBlank()) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_menu_view_album)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Album,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAlbumClick()
                                    }
                                )
                            }
                            if (onAddToQueueClick != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_menu_add_to_queue)) },
                                    leadingIcon = {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_queue_music_custom),
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAddToQueueClick(currentTrack)
                                    }
                                )
                            }
                            if (onAddToFavoritesClick != null) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (isFavorite) stringResource(R.string.player_menu_added_to_favorites) else stringResource(R.string.player_menu_add_to_favorites)
                                        )
                                    },
                                    leadingIcon = {
                                        if (isFavorite) {
                                            Icon(
                                                imageVector = Icons.Default.Favorite,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.FavoriteBorder,
                                                contentDescription = null
                                            )
                                        }
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAddToFavoritesClick(currentTrack)
                                    }
                                )
                            }
                            if (onAddToPlaylistClick != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_menu_add_to_playlist)) },
                                    leadingIcon = {
                                        Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = null)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAddToPlaylistClick(currentTrack)
                                    }
                                )
                            }
                            if (onAutoTagClick != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.player_menu_auto_tag)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.AutoFixHigh,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onAutoTagClick(currentTrack)
                                    }
                                )
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.player_menu_sleep_timer)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            onClick = {
                                menuExpanded = false
                                onOpenSleepTimer()
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(0.8f))

            Crossfade(
                targetState = isLyricsViewActive,
                animationSpec = tween(durationMillis = 220),
                label = "lyricsCoverCrossfade",
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) { showLyrics ->
                if (showLyrics) {
                    val noopLyricsDragState = rememberDraggableState {}
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(pass = PointerEventPass.Initial, requireUnconsumed = false)
                                    isGestureStartedInLyrics = true
                                }
                            }
                            .nestedScroll(LyricsVerticalScrollBlocker)
                            .draggable(
                                state = noopLyricsDragState,
                                orientation = Orientation.Vertical
                            )
                    ) {
                        SyncedLyricsView(
                            lyricsData = currentLyrics,
                            currentPositionProvider = currentPositionProvider,
                            onSeekTo = onSeekTo,
                            isInstrumental = currentLyrics?.isInstrumental == true || currentTrack?.isInstrumental() == true,
                            isFetchingLyrics = isFetchingLyrics,
                            onRetryFetchLyrics = if (currentTrack != null && onFetchLyricsClick != null) {
                                { onFetchLyricsClick(currentTrack) }
                            } else null,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    // 2. Copertina grande con HorizontalPager centrata in un contenitore 1:1 stabile
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        HorizontalPager(
                            state = pagerState,
                            key = { page -> if (page in effectiveQueue.indices) "${effectiveQueue[page].id}_$page" else "$page" },
                            beyondViewportPageCount = 1,
                            pageSpacing = 16.dp,
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .aspectRatio(1f)
                                .graphicsLayer {
                                    scaleX = coverScale
                                    scaleY = coverScale
                                }
                        ) { page ->
                            val trackForPage = effectiveQueue.getOrNull(page)
                            val coverImageRequest = remember(trackForPage?.albumArtUri) {
                                trackForPage?.albumArtUri?.let { uri ->
                                    ImageRequest.Builder(context)
                                        .data(uri)
                                        .size(800)
                                        .precision(Precision.INEXACT)
                                        .allowHardware(true)
                                        .crossfade(true)
                                        .build()
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(24.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                var isImageError by remember(trackForPage?.id, trackForPage?.albumArtUri) { mutableStateOf(false) }

                                if (coverImageRequest != null && !isImageError) {
                                    AsyncImage(
                                        model = coverImageRequest,
                                        contentDescription = stringResource(R.string.album_cover_content_desc, trackForPage?.title ?: ""),
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                        onError = { isImageError = true }
                                    )
                                } else {
                                    Surface(
                                        modifier = Modifier.fillMaxSize(),
                                        color = Color.White.copy(alpha = 0.1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.MusicNote,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.5f),
                                            modifier = Modifier.padding(48.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // 3. Dettagli traccia (Titolo ad alto contrasto + Artista)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = currentTrack?.title ?: stringResource(R.string.no_track_playing),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = currentTrack?.artist ?: stringResource(R.string.unknown_artist),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .then(
                            if (onArtistClick != null && currentTrack != null && currentTrack.artist.isNotBlank()) {
                                Modifier.clickable { onArtistClick(currentTrack.artist) }
                            } else Modifier
                        )
                        .basicMarquee()
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 4. Barra di avanzamento isolata: legge currentPositionProvider() esclusivamente qui dentro
            FullScreenProgressBar(
                currentPositionProvider = currentPositionProvider,
                durationMs = durationMs,
                onSeekTo = onSeekTo
            )

            Spacer(modifier = Modifier.height(18.dp))

            // 5. Controlli di riproduzione principali (Shuffle, Prev, Play/Pause grande, Next, Repeat)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Shuffle
                if (isShuffleEnabled) {
                    FilledTonalIconButton(
                        onClick = onShuffleClick,
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color.White.copy(alpha = 0.25f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = stringResource(R.string.shuffle_active)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onShuffleClick,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = stringResource(R.string.enable_shuffle),
                            tint = Color.White.copy(alpha = 0.55f)
                        )
                    }
                }

                // Traccia precedente
                IconButton(
                    onClick = onPreviousClick,
                    enabled = currentTrack != null,
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = stringResource(R.string.skip_previous),
                        modifier = Modifier.size(36.dp),
                        tint = if (currentTrack != null) Color.White else Color.White.copy(alpha = 0.38f)
                    )
                }

                // Play / Pause circolare grande (72.dp) bianco con morphing animato fluido
                FilledIconButton(
                    onClick = onPlayPauseClick,
                    modifier = Modifier.size(72.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = Color.White,
                        contentColor = Color(0xFF140C26)
                    )
                ) {
                    AnimatedContent(
                        targetState = isPlaying,
                        transitionSpec = {
                            (fadeIn(animationSpec = tween(180)) +
                                scaleIn(initialScale = 0.72f, animationSpec = tween(180)))
                                .togetherWith(
                                    fadeOut(animationSpec = tween(140)) +
                                        scaleOut(targetScale = 0.72f, animationSpec = tween(140))
                                )
                        },
                        label = "FullScreenPlayPauseIconMorph"
                    ) { playing ->
                        Icon(
                            imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (playing) stringResource(R.string.pause) else stringResource(R.string.play),
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }

                // Traccia successiva
                IconButton(
                    onClick = onNextClick,
                    enabled = currentTrack != null,
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = stringResource(R.string.skip_next),
                        modifier = Modifier.size(36.dp),
                        tint = if (currentTrack != null) Color.White else Color.White.copy(alpha = 0.38f)
                    )
                }

                // Repeat Mode
                val isRepeatActive = repeatMode != Player.REPEAT_MODE_OFF
                val repeatIcon = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat

                if (isRepeatActive) {
                    FilledTonalIconButton(
                        onClick = onRepeatClick,
                        modifier = Modifier.size(48.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = Color.White.copy(alpha = 0.25f),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = repeatIcon,
                            contentDescription = when (repeatMode) {
                                Player.REPEAT_MODE_ONE -> stringResource(R.string.repeat_track_current)
                                Player.REPEAT_MODE_ALL -> stringResource(R.string.repeat_playlist)
                                else -> stringResource(R.string.repeat)
                            }
                        )
                    }
                } else {
                    IconButton(
                        onClick = onRepeatClick,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Repeat,
                            contentDescription = stringResource(R.string.enable_repeat),
                            tint = Color.White.copy(alpha = 0.55f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 6. Pulsanti ausiliari in basso: Testi sincronizzati (sinistra) e Coda di riproduzione (destra)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Pulsante Testi Sincronizzati (in basso a sinistra): se il brano è privo di testo, lo scarica automaticamente senza Auto-Tag
                IconButton(
                    onClick = {
                        val nextActive = !isLyricsViewActive
                        isLyricsViewActive = nextActive
                        if (nextActive && currentTrack != null && !trackHasLyricsOrInstrumental && !isFetchingLyrics) {
                            onFetchLyricsClick?.invoke(currentTrack)
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.Lyrics,
                        contentDescription = stringResource(R.string.synced_lyrics_desc),
                        modifier = Modifier.size(28.dp),
                        tint = if (isLyricsViewActive) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f)
                    )
                }

                // Pulsante Coda di riproduzione (in basso a destra)
                IconButton(onClick = onQueueClick) {
                    Icon(
                        painter = painterResource(R.drawable.ic_queue_music_custom),
                        contentDescription = stringResource(R.string.view_queue),
                        tint = Color.White
                    )
                }
            }

            Spacer(modifier = Modifier.weight(0.4f))
                    }
                }

                // 2. Sezione "Sull'artista" visibile scorrendo verso il basso
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .navigationBarsPadding()
                            .padding(bottom = 32.dp, top = 8.dp)
                    ) {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(20.dp))
                                .then(
                                    if (onArtistClick != null && currentArtistName.isNotBlank()) {
                                        Modifier.clickable { onArtistClick(currentArtistName) }
                                    } else Modifier
                                ),
                            shape = RoundedCornerShape(20.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = Color.White.copy(alpha = 0.08f)
                            ),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val artistPhotoModel = artistInfo?.photoUrl ?: currentTrack?.albumArtUri
                                    Box(
                                        modifier = Modifier
                                            .size(76.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (artistPhotoModel != null) {
                                            AsyncImage(
                                                model = artistPhotoModel,
                                                contentDescription = currentArtistName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                tint = Color.White.copy(alpha = 0.8f),
                                                modifier = Modifier.size(40.dp)
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(16.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = displayArtistName.ifBlank { stringResource(R.string.unknown_artist) },
                                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                                            color = Color.White,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                val bioExtract = artistInfo?.biography?.trim()
                                if (!bioExtract.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Text(
                                        text = bioExtract,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color.White.copy(alpha = 0.85f),
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        lineHeight = 20.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Sezione SeekBar e timestamp isolata per il player a schermo intero.
 * Isola gli aggiornamenti di progresso a 250ms e disegna il pallino interamente in fase Draw (Canvas GPU).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullScreenProgressBar(
    currentPositionProvider: () -> Long,
    durationMs: Long,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragPositionMs by remember { mutableFloatStateOf(0f) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isInteracting = isDraggingSlider || isPressed || isDragged

    val safeDuration = durationMs.coerceAtLeast(1L).toFloat()
    val displayedSliderValue = if (isDraggingSlider) {
        dragPositionMs
    } else {
        currentPositionProvider().coerceIn(0L, safeDuration.toLong()).toFloat()
    }

    // Stato animato letto esclusivamente in drawBehind (fase di Draw GPU, 0 ricomposizioni)
    val interactionFractionState = animateFloatAsState(
        targetValue = if (isInteracting) 1f else 0f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "FullScreenThumbInteraction"
    )

    val displayedSeconds = displayedSliderValue.toLong() / 1000L
    val formattedCurrentTime = remember(displayedSeconds) {
        formatDurationMs(displayedSeconds * 1000L)
    }
    val durationSeconds = durationMs / 1000L
    val formattedDuration = remember(durationSeconds) {
        formatDurationMs(durationMs)
    }

    val sliderColors = SliderDefaults.colors(
        thumbColor = Color.White,
        activeTrackColor = Color.White,
        inactiveTrackColor = Color.White.copy(alpha = 0.22f)
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Slider(
            value = displayedSliderValue,
            onValueChange = { newValue ->
                isDraggingSlider = true
                dragPositionMs = newValue
            },
            onValueChangeFinished = {
                onSeekTo(dragPositionMs.toLong())
                isDraggingSlider = false
            },
            valueRange = 0f..safeDuration,
            interactionSource = interactionSource,
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp),
            colors = sliderColors,
            thumb = {
                val neonColor = Color(0xFFA855F7)
                Spacer(
                    modifier = Modifier
                        .size(40.dp)
                        .drawBehind {
                            val fraction = interactionFractionState.value
                            if (fraction > 0.001f) {
                                val haloRadius = (18.dp.toPx()) * lerp(0.4f, 1.0f, fraction)
                                drawCircle(
                                    color = neonColor.copy(alpha = 0.50f * fraction),
                                    radius = haloRadius,
                                    center = center
                                )
                            }
                            val thumbRadius = (6.dp.toPx()) * lerp(1.0f, 1.65f, fraction)
                            drawCircle(
                                color = Color.White,
                                radius = thumbRadius,
                                center = center
                            )
                            val borderStroke = lerp(1.dp.toPx(), 1.5.dp.toPx(), fraction)
                            val borderColor = lerp(
                                Color.White.copy(alpha = 0.6f),
                                neonColor,
                                fraction
                            )
                            drawCircle(
                                color = borderColor,
                                radius = thumbRadius - borderStroke * 0.5f,
                                center = center,
                                style = Stroke(width = borderStroke)
                            )
                        }
                )
            },
            track = { sliderState ->
                SliderDefaults.Track(
                    sliderState = sliderState,
                    colors = sliderColors,
                    modifier = Modifier.height(4.dp),
                    drawStopIndicator = null,
                    thumbTrackGapSize = 0.dp
                )
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formattedCurrentTime,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f)
            )
            Text(
                text = formattedDuration,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.7f)
            )
        }
    }
}
