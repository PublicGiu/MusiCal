package com.example.musicplayer.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.musicplayer.data.stripLeadingSortPunctuation
import com.example.musicplayer.ui.theme.LocalMusicVioletNeon
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Estrae l'intestazione alfabetica (A-Z o #) da una stringa di testo.
 * Rimuove eventuali caratteri di punteggiatura o virgolette iniziali (es. "(Don't Fear)..." -> "D")
 * e normalizza i caratteri accentati (es. "Édith Piaf" -> "E").
 */
fun extractAlphabeticalHeader(title: String): String {
    val trimmed = stripLeadingSortPunctuation(title)
    if (trimmed.isEmpty()) return "#"
    val firstChar = trimmed.first()
    return if (firstChar.isLetter()) {
        if (firstChar.code < 128) {
            firstChar.uppercaseChar().toString()
        } else {
            val normalized = java.text.Normalizer.normalize(firstChar.toString(), java.text.Normalizer.Form.NFD)
            val stripped = normalized.replace("\\p{Mn}+".toRegex(), "")
            (stripped.firstOrNull() ?: firstChar).uppercase()
        }
    } else {
        "#"
    }
}

internal data class GridScrollTarget(
    val itemIndex: Int,
    val scrollOffsetPx: Int
)

internal data class ThumbHitBoxBounds(
    val topPx: Float,
    val heightPx: Float
)

internal fun computeThumbHitBoxBounds(
    currentThumbOffsetPx: Float,
    thumbHeightPx: Float,
    trackHeightPx: Float,
    marginPx: Float,
    minHeightPx: Float
): ThumbHitBoxBounds {
    if (trackHeightPx <= 0f || thumbHeightPx <= 0f) {
        return ThumbHitBoxBounds(0f, 0f)
    }
    val top = (currentThumbOffsetPx - marginPx).coerceIn(0f, trackHeightPx)
    val bottom = (currentThumbOffsetPx + thumbHeightPx + marginPx).coerceIn(top, trackHeightPx)
    val height = (bottom - top).coerceAtLeast(minHeightPx.coerceAtMost(trackHeightPx))
    val adjustedTop = top.coerceAtMost((trackHeightPx - height).coerceAtLeast(0f))
    return ThumbHitBoxBounds(topPx = adjustedTop, heightPx = height)
}

internal fun computeGridScrollProgress(
    totalItems: Int,
    columns: Int,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    rowHeightPx: Int,
    viewportHeightPx: Int
): Float {
    val safeColumns = columns.coerceAtLeast(1)
    if (totalItems <= 1 || rowHeightPx <= 0 || viewportHeightPx <= 0) return 0f
    val totalRows = (totalItems + safeColumns - 1) / safeColumns
    val visibleRows = (viewportHeightPx.toFloat() / rowHeightPx.toFloat()).coerceAtLeast(1f)
    val maxScrollRows = (totalRows.toFloat() - visibleRows).coerceAtLeast(0f)
    if (maxScrollRows <= 0f) return 0f
    val firstRow = firstVisibleItemIndex / safeColumns
    val rowProgress = (firstVisibleItemScrollOffset.toFloat() / rowHeightPx.toFloat()).coerceIn(0f, 1f)
    return ((firstRow.toFloat() + rowProgress) / maxScrollRows).coerceIn(0f, 1f)
}

internal fun computeGridScrollTarget(
    progress: Float,
    totalItems: Int,
    columns: Int,
    rowHeightPx: Int,
    viewportHeightPx: Int
): GridScrollTarget {
    val safeColumns = columns.coerceAtLeast(1)
    if (totalItems <= 1) return GridScrollTarget(0, 0)
    val clampedProgress = progress.coerceIn(0f, 1f)
    val totalRows = (totalItems + safeColumns - 1) / safeColumns
    if (rowHeightPx <= 0 || viewportHeightPx <= 0) {
        val targetRow = (clampedProgress * (totalRows - 1)).roundToInt().coerceIn(0, totalRows - 1)
        return GridScrollTarget((targetRow * safeColumns).coerceIn(0, totalItems - 1), 0)
    }
    val visibleRows = (viewportHeightPx.toFloat() / rowHeightPx.toFloat()).coerceAtLeast(1f)
    val maxScrollRows = (totalRows.toFloat() - visibleRows).coerceAtLeast(0f)
    if (maxScrollRows <= 0f) return GridScrollTarget(0, 0)
    val targetRowFloat = clampedProgress * maxScrollRows
    val targetRow = targetRowFloat.toInt().coerceIn(0, totalRows - 1)
    val offsetPx = ((targetRowFloat - targetRow) * rowHeightPx).roundToInt().coerceAtLeast(0)
    val itemIndex = (targetRow * safeColumns).coerceIn(0, totalItems - 1)
    return GridScrollTarget(itemIndex, offsetPx)
}

/**
 * Barra di scorrimento rapido (Fast Scroller) per [LazyListState].
 */
@Composable
fun FastScrollbar(
    state: LazyListState,
    totalItems: Int,
    modifier: Modifier = Modifier,
    isAlphabetical: Boolean = false,
    letterProvider: ((Int) -> String?)? = null,
    thumbWidth: Dp = 4.dp,
    draggedThumbWidth: Dp = 8.dp,
    thumbColor: Color = MaterialTheme.colorScheme.primary,
    draggedThumbColor: Color = LocalMusicVioletNeon
) {
    val isScrollInProgress = state.isScrollInProgress
    val firstVisibleIndex by remember(state) {
        derivedStateOf { state.firstVisibleItemIndex }
    }
    val scrollProgress by remember(state, totalItems) {
        derivedStateOf {
            val layoutInfo = state.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (totalItems <= 1 || visibleItems.isEmpty()) return@derivedStateOf 0f

            val first = visibleItems.first()
            val firstIndex = first.index
            val firstOffset = state.firstVisibleItemScrollOffset
            val firstSize = first.size.coerceAtLeast(1)
            val itemProgress = (firstOffset.toFloat() / firstSize.toFloat()).coerceIn(0f, 1f)
            val floatIndex = firstIndex.toFloat() + itemProgress
            val maxScrollIndex = (totalItems - visibleItems.size).coerceAtLeast(1).toFloat()
            (floatIndex / maxScrollIndex).coerceIn(0f, 1f)
        }
    }
    val visibleItemsCount by remember(state) {
        derivedStateOf { state.layoutInfo.visibleItemsInfo.size }
    }

    FastScrollbarCore(
        totalItems = totalItems,
        visibleItemsCount = visibleItemsCount,
        firstVisibleIndex = firstVisibleIndex,
        isScrollInProgress = isScrollInProgress,
        scrollProgress = scrollProgress,
        indexForProgress = { progress ->
            (progress * (totalItems - 1)).roundToInt().coerceIn(0, (totalItems - 1).coerceAtLeast(0))
        },
        onScrollToProgress = { progress ->
            val targetIndex = (progress * (totalItems - 1)).roundToInt().coerceIn(0, (totalItems - 1).coerceAtLeast(0))
            state.scrollToItem(targetIndex)
        },
        modifier = modifier,
        isAlphabetical = isAlphabetical,
        letterProvider = letterProvider,
        thumbWidth = thumbWidth,
        draggedThumbWidth = draggedThumbWidth,
        thumbColor = thumbColor,
        draggedThumbColor = draggedThumbColor
    )
}

/**
 * Barra di scorrimento rapido (Fast Scroller) per [LazyGridState].
 *
 * Utilizza metriche continue basate sulle righe reali (`rowHeightPx` e `viewportHeightPx`)
 * per evitare oscillazioni del pollice e salti di allineamento nelle griglie 2x2, 3x3 e 4x4.
 */
@Composable
fun FastScrollbar(
    gridState: LazyGridState,
    totalItems: Int,
    modifier: Modifier = Modifier,
    columnsCount: Int = 2,
    isAlphabetical: Boolean = false,
    letterProvider: ((Int) -> String?)? = null,
    thumbWidth: Dp = 4.dp,
    draggedThumbWidth: Dp = 8.dp,
    thumbColor: Color = MaterialTheme.colorScheme.primary,
    draggedThumbColor: Color = LocalMusicVioletNeon
) {
    val safeColumns = columnsCount.coerceAtLeast(1)
    val isScrollInProgress = gridState.isScrollInProgress
    val firstVisibleIndex by remember(gridState) {
        derivedStateOf { gridState.firstVisibleItemIndex }
    }

    // Calcolo stabile dell'altezza riga e del viewport utile (evita oscillazioni ±columns durante lo scroll)
    val gridMetrics by remember(gridState, totalItems, safeColumns) {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val first = layoutInfo.visibleItemsInfo.firstOrNull()
            val rowHeightPx = if (first != null) {
                (first.size.height + layoutInfo.mainAxisItemSpacing).coerceAtLeast(1)
            } else {
                0
            }
            val viewportHeightPx = (
                layoutInfo.viewportEndOffset -
                    layoutInfo.viewportStartOffset -
                    layoutInfo.beforeContentPadding -
                    layoutInfo.afterContentPadding
                ).coerceAtLeast(0)
            rowHeightPx to viewportHeightPx
        }
    }

    val scrollProgress by remember(gridState, totalItems, safeColumns) {
        derivedStateOf {
            val (rowHeightPx, viewportHeightPx) = gridMetrics
            computeGridScrollProgress(
                totalItems = totalItems,
                columns = safeColumns,
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                rowHeightPx = rowHeightPx,
                viewportHeightPx = viewportHeightPx
            )
        }
    }

    val visibleItemsCount by remember(gridState, totalItems, safeColumns) {
        derivedStateOf {
            val (rowHeightPx, viewportHeightPx) = gridMetrics
            if (rowHeightPx > 0 && viewportHeightPx > 0) {
                val visibleRows = (viewportHeightPx.toFloat() / rowHeightPx.toFloat()).coerceAtLeast(1f)
                (visibleRows * safeColumns).roundToInt().coerceIn(1, totalItems.coerceAtLeast(1))
            } else {
                gridState.layoutInfo.visibleItemsInfo.size
            }
        }
    }

    FastScrollbarCore(
        totalItems = totalItems,
        visibleItemsCount = visibleItemsCount,
        firstVisibleIndex = firstVisibleIndex,
        isScrollInProgress = isScrollInProgress,
        scrollProgress = scrollProgress,
        indexForProgress = { progress ->
            val (rowHeightPx, viewportHeightPx) = gridMetrics
            computeGridScrollTarget(
                progress = progress,
                totalItems = totalItems,
                columns = safeColumns,
                rowHeightPx = rowHeightPx,
                viewportHeightPx = viewportHeightPx
            ).itemIndex
        },
        onScrollToProgress = { progress ->
            val (rowHeightPx, viewportHeightPx) = gridMetrics
            val target = computeGridScrollTarget(
                progress = progress,
                totalItems = totalItems,
                columns = safeColumns,
                rowHeightPx = rowHeightPx,
                viewportHeightPx = viewportHeightPx
            )
            gridState.scrollToItem(target.itemIndex, target.scrollOffsetPx)
        },
        modifier = modifier,
        isAlphabetical = isAlphabetical,
        letterProvider = letterProvider,
        thumbWidth = thumbWidth,
        draggedThumbWidth = draggedThumbWidth,
        thumbColor = thumbColor,
        draggedThumbColor = draggedThumbColor
    )
}

/**
 * Motore condiviso di rendering, calcolo geometrico e gestione gesti touch per il Fast Scroller.
 */
@Composable
private fun FastScrollbarCore(
    totalItems: Int,
    visibleItemsCount: Int,
    firstVisibleIndex: Int,
    isScrollInProgress: Boolean,
    scrollProgress: Float,
    indexForProgress: (Float) -> Int,
    onScrollToProgress: suspend (Float) -> Unit,
    modifier: Modifier = Modifier,
    isAlphabetical: Boolean = false,
    letterProvider: ((Int) -> String?)? = null,
    thumbWidth: Dp = 4.dp,
    draggedThumbWidth: Dp = 8.dp,
    thumbColor: Color = MaterialTheme.colorScheme.primary,
    draggedThumbColor: Color = LocalMusicVioletNeon
) {
    val density = LocalDensity.current

    // Canale di scroll CONFLATED + rememberUpdatedState: assicura scroll sequenziale aggiornato
    // anche dopo cambi dinamici di colonne (es. 2x2 -> 3x3 -> 4x4) senza lambda stantie.
    val currentOnScrollToProgress by rememberUpdatedState(onScrollToProgress)
    val currentIndexForProgress by rememberUpdatedState(indexForProgress)
    val scrollChannel = remember { Channel<Float>(Channel.CONFLATED) }
    LaunchedEffect(scrollChannel) {
        for (targetProgress in scrollChannel) {
            currentOnScrollToProgress(targetProgress)
        }
    }

    var trackHeightPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var activeIndex by remember { mutableIntStateOf(0) }
    var lockedDragThumbHeightPx by remember { mutableFloatStateOf(0f) }

    val minThumbHeightPx = with(density) { 48.dp.toPx() }
    val rawThumbHeightPx by remember(totalItems, visibleItemsCount, trackHeightPx) {
        derivedStateOf {
            if (trackHeightPx <= 0f || totalItems <= 0 || visibleItemsCount >= totalItems) return@derivedStateOf 0f
            val ratio = visibleItemsCount.toFloat() / totalItems.toFloat()
            val maxHeight = trackHeightPx * 0.45f
            (trackHeightPx * ratio).coerceIn(minThumbHeightPx, maxHeight.coerceAtLeast(minThumbHeightPx))
        }
    }

    // Durante il trascinamento blocca l'altezza del pollice per evitare qualsiasi jitter geometrico
    val thumbHeightPx = if (isDragging && lockedDragThumbHeightPx > 0f) {
        lockedDragThumbHeightPx
    } else {
        rawThumbHeightPx
    }

    val maxThumbOffsetPx by remember(trackHeightPx, thumbHeightPx) {
        derivedStateOf { (trackHeightPx - thumbHeightPx).coerceAtLeast(0f) }
    }

    val currentThumbOffsetPx by remember(isDragging, dragOffsetPx, scrollProgress, maxThumbOffsetPx) {
        derivedStateOf {
            if (isDragging) {
                dragOffsetPx
            } else {
                scrollProgress * maxThumbOffsetPx
            }
        }
    }

    var isVisible by remember { mutableStateOf(false) }

    LaunchedEffect(isScrollInProgress, isDragging) {
        if (isScrollInProgress || isDragging) {
            isVisible = true
        } else {
            delay(1500)
            isVisible = false
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (isVisible && thumbHeightPx > 0f) 1f else 0f,
        animationSpec = tween(durationMillis = if (isVisible) 150 else 350, easing = FastOutSlowInEasing),
        label = "FastScrollbarAlpha"
    )

    val animatedThumbWidth by animateDpAsState(
        targetValue = if (isDragging) draggedThumbWidth else thumbWidth,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "FastScrollbarThumbWidth"
    )

    val currentLetter by remember(isAlphabetical, letterProvider, isDragging, activeIndex, firstVisibleIndex) {
        derivedStateOf {
            if (!isAlphabetical || letterProvider == null) return@derivedStateOf null
            val idx = if (isDragging) activeIndex else firstVisibleIndex
            letterProvider(idx)
        }
    }

    val activeThumbColor = if (isDragging) draggedThumbColor else thumbColor

    val isInteractive = isVisible && thumbHeightPx > 0f && totalItems > 1

    // Riferimenti sempre aggiornati letti dentro pointerInput(Unit) per evitare cancellazioni mid-drag
    // quando cambiano thumbHeightPx o visibleItemsCount durante lo scorrimento in griglia 3x3/4x4.
    val latestIsInteractive by rememberUpdatedState(isInteractive)
    val latestTrackHeightPx by rememberUpdatedState(trackHeightPx)
    val latestThumbHeightPx by rememberUpdatedState(rawThumbHeightPx)
    val latestCurrentThumbOffsetPx by rememberUpdatedState(currentThumbOffsetPx)

    // Il Box contenitore NON ha pointerInput: i tocchi fuori dal pollice (es. i 3 puntini nella
    // griglia 4x4) passano sempre direttamente alla griglia/lista sottostante.
    Box(
        modifier = modifier
            .width(36.dp)
            .fillMaxHeight()
            .onSizeChanged { size ->
                trackHeightPx = size.height.toFloat()
            }
    ) {
        if (alpha > 0.01f && thumbHeightPx > 0f) {
            // Disegno Hardware Canvas del pollice e della traccia
            androidx.compose.foundation.Canvas(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(36.dp)
                    .graphicsLayer { this.alpha = alpha }
            ) {
                val widthPx = animatedThumbWidth.toPx()
                val rightPaddingPx = 4.dp.toPx()
                val left = size.width - rightPaddingPx - widthPx
                val top = currentThumbOffsetPx

                // Sottile linea di guida della traccia durante l'interazione
                if (isDragging || isVisible) {
                    val trackWidthPx = 2.dp.toPx()
                    val trackLeft = size.width - rightPaddingPx - (widthPx / 2f) - (trackWidthPx / 2f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.08f),
                        topLeft = Offset(trackLeft, 0f),
                        size = Size(trackWidthPx, size.height),
                        cornerRadius = CornerRadius(trackWidthPx / 2f, trackWidthPx / 2f)
                    )
                }

                // Pollice arrotondato ad alta precisione
                drawRoundRect(
                    color = activeThumbColor,
                    topLeft = Offset(left, top),
                    size = Size(widthPx, thumbHeightPx),
                    cornerRadius = CornerRadius(widthPx / 2f, widthPx / 2f)
                )
            }

            // Area touch dedicata SOLO al pollice (larga 20.dp sul bordo destro, solo quando visibile).
            // Così non intercetta mai i tap sui controlli delle card (es. 3 puntini in griglia 4x4).
            if (isInteractive) {
                val thumbMarginPx = with(density) { 8.dp.toPx() }
                val hitBoxBounds = computeThumbHitBoxBounds(
                    currentThumbOffsetPx = currentThumbOffsetPx,
                    thumbHeightPx = thumbHeightPx,
                    trackHeightPx = trackHeightPx,
                    marginPx = thumbMarginPx,
                    minHeightPx = minThumbHeightPx
                )
                val hitBoxHeightDp = with(density) { hitBoxBounds.heightPx.toDp() }
                var placedTopInParentPx by remember { mutableFloatStateOf(hitBoxBounds.topPx) }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset { IntOffset(0, hitBoxBounds.topPx.roundToInt()) }
                        .width(20.dp)
                        .height(hitBoxHeightDp)
                        .onPlaced { coordinates ->
                            placedTopInParentPx = coordinates.positionInParent().y
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                try {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val currentTrack = latestTrackHeightPx
                                    val currentThumb = latestThumbHeightPx
                                    if (!latestIsInteractive || currentTrack <= 0f || currentThumb <= 0f) {
                                        return@awaitEachGesture
                                    }

                                    down.consume()
                                    val maxOffset = (currentTrack - currentThumb).coerceAtLeast(1f)
                                    lockedDragThumbHeightPx = currentThumb
                                    isDragging = true

                                    val downTrackY = placedTopInParentPx + down.position.y
                                    val grabOffsetInThumb = (downTrackY - latestCurrentThumbOffsetPx)
                                        .coerceIn(0f, currentThumb)
                                    dragOffsetPx = (downTrackY - grabOffsetInThumb).coerceIn(0f, maxOffset)
                                    var progress = (dragOffsetPx / maxOffset).coerceIn(0f, 1f)
                                    activeIndex = currentIndexForProgress(progress)
                                    scrollChannel.trySend(progress)

                                    do {
                                        val event = awaitPointerEvent()
                                        val dragChange = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (dragChange.pressed) {
                                            val currentTrackY = placedTopInParentPx + dragChange.position.y
                                            val newOffset = (currentTrackY - grabOffsetInThumb).coerceIn(0f, maxOffset)
                                            if (newOffset != dragOffsetPx) {
                                                dragChange.consume()
                                                dragOffsetPx = newOffset
                                                progress = (dragOffsetPx / maxOffset).coerceIn(0f, 1f)
                                                activeIndex = currentIndexForProgress(progress)
                                                scrollChannel.trySend(progress)
                                            }
                                        }
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    isDragging = false
                                    lockedDragThumbHeightPx = 0f
                                }
                            }
                        }
                )
            }

            // Badge alfabetico fluttuante alla sinistra della barra
            val badgeVisible = isAlphabetical && currentLetter != null && alpha > 0.1f
            val badgeAlpha by animateFloatAsState(
                targetValue = if (badgeVisible) 1f else 0f,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                label = "FastScrollbarBadgeAlpha"
            )
            val badgeScale by animateFloatAsState(
                targetValue = if (badgeVisible) 1f else 0.6f,
                animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                label = "FastScrollbarBadgeScale"
            )

            if (badgeAlpha > 0.01f) {
                val badgeSize = 46.dp
                val badgeSizePx = with(density) { badgeSize.toPx() }
                val badgeXOffsetPx = with(density) { (-badgeSize - 10.dp).roundToPx() }

                Box(
                    modifier = Modifier
                        .offset {
                            val badgeYPx = (currentThumbOffsetPx + (thumbHeightPx - badgeSizePx) / 2f)
                                .coerceIn(0f, (trackHeightPx - badgeSizePx).coerceAtLeast(0f))
                            IntOffset(badgeXOffsetPx, badgeYPx.roundToInt())
                        }
                        .size(badgeSize)
                        .graphicsLayer {
                            this.alpha = badgeAlpha
                            this.scaleX = badgeScale
                            this.scaleY = badgeScale
                        }
                        .shadow(elevation = 6.dp, shape = CircleShape)
                        .background(
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape
                        )
                        .border(
                            width = 1.5.dp,
                            color = LocalMusicVioletNeon.copy(alpha = 0.85f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = currentLetter ?: "",
                        transitionSpec = {
                            fadeIn(animationSpec = tween(100)) togetherWith fadeOut(animationSpec = tween(100))
                        },
                        label = "FastScrollbarLetterAnim"
                    ) { letter ->
                        Text(
                            text = letter,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp
                            ),
                            color = MaterialTheme.colorScheme.onPrimary,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
