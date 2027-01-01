package com.multiai.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val RainbowPalette = listOf(
    Color(0xFFFF5F6D),
    Color(0xFFFFC371),
    Color(0xFF4ADE80),
    Color(0xFF38BDF8),
    Color(0xFFA855F7),
    Color(0xFFF472B6),
)

@Composable
fun rememberRainbowShimmerBrush(
    durationMillis: Int = 7200,
    alpha: Float = 0.85f,
    label: String = "rainbow_shimmer",
): Brush {
    val shimmerTransition = rememberInfiniteTransition(label = "${label}_transition")
    val phase by shimmerTransition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "${label}_phase",
    )

    val safeAlpha = alpha.coerceIn(0f, 1f)
    val peakAlpha = (safeAlpha + 0.05f).coerceAtMost(1f)

    return Brush.linearGradient(
        colors = listOf(
            RainbowPalette[0].copy(alpha = safeAlpha),
            RainbowPalette[1].copy(alpha = safeAlpha),
            RainbowPalette[2].copy(alpha = safeAlpha),
            RainbowPalette[3].copy(alpha = peakAlpha),
            RainbowPalette[4].copy(alpha = peakAlpha),
            RainbowPalette[5].copy(alpha = safeAlpha),
            RainbowPalette[0].copy(alpha = safeAlpha),
        ),
        start = Offset(x = phase * 520f, y = 0f),
        end = Offset(x = (phase + 1.4f) * 520f, y = 240f),
    )
}

/**
 * Border shimmering glow pelangi + semburan asap/uap pelangi acak di sepanjang tepi.
 * Pasang pada komponen yang punya ruang padding luar agar uapnya tidak terpotong.
 */
fun Modifier.rainbowShimmerBorder(
    shape: Shape,
    width: Dp = 1.25.dp,
    alpha: Float = 0.85f,
    durationMillis: Int = 7200,
    smokeEnabled: Boolean = true,
    smokeIntensity: Float = 0.26f,
    puffCount: Int = 7,
): Modifier = composed {
    val shimmerTransition = rememberInfiniteTransition(label = "rainbow_fumarole_transition")
    val clock by shimmerTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "rainbow_fumarole_clock",
    )

    val brush = rememberRainbowShimmerBrush(
        durationMillis = durationMillis,
        alpha = alpha,
        label = "rainbow_border",
    )

    val baseModifier = this.border(
        width = width,
        brush = brush,
        shape = shape,
    )

    if (!smokeEnabled || smokeIntensity <= 0f) {
        return@composed baseModifier
    }

    val safeIntensity = smokeIntensity.coerceIn(0f, 0.6f)
    val safePuffs = puffCount.coerceIn(3, 14)

    baseModifier.drawBehind {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = when (outline) {
            is Outline.Rounded -> androidx.compose.ui.graphics.Path().apply {
                addRoundRect(outline.roundRect)
            }
            is Outline.Rectangle -> androidx.compose.ui.graphics.Path().apply {
                addRect(outline.rect)
            }
            is Outline.Generic -> outline.path
        }

        val measure = PathMeasure()
        measure.setPath(path, false)
        val totalLength = measure.length.coerceAtLeast(1f)
        val center = Offset(size.width / 2f, size.height / 2f)

        for (i in 0 until safePuffs) {
            // Fase acak deterministik per titik semburan agar tidak seragam
            val seedA = ((i * 73 + 19) % 97) / 97f
            val seedB = ((i * 137 + 41) % 101) / 101f
            val life = (clock * (1.25f + seedA * 0.85f) + seedB) % 1f

            // Muncul-hilang halus (fade-in cepat, fade-out panjang)
            val envelope = when {
                life < 0.2f -> life / 0.2f
                else -> (1f - ((life - 0.2f) / 0.8f)).coerceAtLeast(0f)
            }
            val puffAlpha = envelope * envelope * safeIntensity
            if (puffAlpha <= 0.01f) continue

            val anchorDist = ((seedA + (i / safePuffs.toFloat()) * 0.17f) % 1f) * totalLength
            val pos = measure.getPosition(anchorDist)
            if (pos == Offset.Unspecified) continue

            // Arah semburan keluar menjauhi pusat + sedikit goyangan acak
            val radialAngle = kotlin.math.atan2(pos.y - center.y, pos.x - center.x)
            val driftAngle = radialAngle + sin((life * 2f * PI + i).toDouble()).toFloat() * 0.45f
            val travelPx = (4.dp.toPx() + seedB * 14.dp.toPx()) * life

            val puffCenter = Offset(
                x = pos.x + cos(driftAngle.toDouble()).toFloat() * travelPx,
                y = pos.y + sin(driftAngle.toDouble()).toFloat() * travelPx,
            )
            val radiusPx = (6.dp.toPx() + seedA * 10.dp.toPx()) * (0.55f + life * 1.15f)
            val color = RainbowPalette[(i + (clock * 6f).toInt()) % RainbowPalette.size]

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        color.copy(alpha = puffAlpha),
                        color.copy(alpha = puffAlpha * 0.42f),
                        Color.Transparent,
                    ),
                    center = puffCenter,
                    radius = radiusPx,
                ),
                radius = radiusPx,
                center = puffCenter,
            )
        }
    }
}
