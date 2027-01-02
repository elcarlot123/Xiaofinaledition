package com.multiai.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws a soft, animated rainbow glow behind the content.
 *
 * Apply this to a container larger than its foreground content so the light
 * remains visible around the edges.
 */
fun Modifier.rainbowShimmerGlow(
    intensity: Float = 0.32f,
    durationMillis: Int = 5200,
    radius: Dp = 52.dp,
): Modifier = composed {
    val transition = rememberInfiniteTransition(label = "rainbow_glow_transition")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis.coerceAtLeast(1000), easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "rainbow_glow_phase",
    ).value

    val safeIntensity = intensity.coerceIn(0f, 0.7f)

    drawBehind {
        val center = Offset(
            x = size.width * (0.5f + cos(phase * 2f * Math.PI.toFloat()) * 0.08f),
            y = size.height * (0.5f + sin(phase * 2f * Math.PI.toFloat()) * 0.08f),
        )
        val pulse = 0.82f + phase * 0.18f
        val glowRadius = radius.toPx().coerceAtMost(size.minDimension * 0.8f) * pulse

        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0f to Color(0xFF8B5CF6).copy(alpha = safeIntensity),
                    0.34f to Color(0xFF38BDF8).copy(alpha = safeIntensity * 0.72f),
                    0.68f to Color(0xFFEC4899).copy(alpha = safeIntensity * 0.32f),
                    1f to Color.Transparent,
                ),
                center = center,
                radius = glowRadius.coerceAtLeast(1f),
            ),
            radius = glowRadius.coerceAtLeast(1f),
            center = center,
        )
    }
}
