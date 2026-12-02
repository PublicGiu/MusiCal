package com.example.musicplayer.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Equalizzatore grafico a barre verticali animate a basso consumo computazionale (Draw phase GPU).
 *
 * - Quando [isPlaying] è true, 4 barre verticali oscillano asincronamente con curve morbide.
 * - Quando [isPlaying] è false, le barre si adagiano fluidamente a un'altezza di riposo minima.
 * - Disegnato interamente su Canvas GPU tramite [drawRoundRect], senza allocazioni o ricomposizioni superflue.
 */
@Composable
fun AnimatedEqualizerBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    barCount: Int = 4,
    color: Color = MaterialTheme.colorScheme.primary
) {
    // Attiva l'InfiniteTransition solo quando isPlaying == true: in pausa 0 wake-up e 0 frame GPU.
    // Tutti gli State<Float> vengono letti esclusivamente dentro Canvas (Draw phase, 0 ricomposizioni).
    val bar1State: androidx.compose.runtime.State<Float>
    val bar2State: androidx.compose.runtime.State<Float>
    val bar3State: androidx.compose.runtime.State<Float>
    val bar4State: androidx.compose.runtime.State<Float>

    if (isPlaying) {
        val infiniteTransition = rememberInfiniteTransition(label = "EqualizerInfiniteTransition")
        bar1State = infiniteTransition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.90f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 440, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqualizerBar1"
        )
        bar2State = infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.00f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 310, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqualizerBar2"
        )
        bar3State = infiniteTransition.animateFloat(
            initialValue = 0.20f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 510, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqualizerBar3"
        )
        bar4State = infiniteTransition.animateFloat(
            initialValue = 0.30f,
            targetValue = 0.95f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 370, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "EqualizerBar4"
        )
    } else {
        bar1State = animateFloatAsState(
            targetValue = 0.28f,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "EqualizerBar1Rest"
        )
        bar2State = animateFloatAsState(
            targetValue = 0.45f,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "EqualizerBar2Rest"
        )
        bar3State = animateFloatAsState(
            targetValue = 0.32f,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "EqualizerBar3Rest"
        )
        bar4State = animateFloatAsState(
            targetValue = 0.22f,
            animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
            label = "EqualizerBar4Rest"
        )
    }

    val effectiveCount = if (barCount == 3) 3 else 4

    Canvas(
        modifier = modifier.size(24.dp)
    ) {
        val totalWidth = size.width
        val maxHeight = size.height
        val spacing = (totalWidth * 0.12f).coerceAtLeast(1.5f)
        val availableWidth = totalWidth - (spacing * (effectiveCount - 1))
        val barWidth = (availableWidth / effectiveCount).coerceAtLeast(2f)
        val cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)

        for (i in 0 until effectiveCount) {
            val rawFraction = when (i) {
                0 -> bar1State.value
                1 -> bar2State.value
                2 -> bar3State.value
                else -> bar4State.value
            }
            val fraction = rawFraction.coerceIn(0.12f, 1f)
            val barHeight = maxHeight * fraction
            val left = i * (barWidth + spacing)
            val top = maxHeight - barHeight

            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = cornerRadius
            )
        }
    }
}
