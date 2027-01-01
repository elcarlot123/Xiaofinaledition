package com.multiai.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val SparkleColors = listOf(
    Color(0xFFFF5F6D),
    Color(0xFFFFC371),
    Color(0xFF4ADE80),
    Color(0xFF38BDF8),
    Color(0xFFA855F7),
    Color(0xFFF472B6),
)

private data class SparkleParticle(
    val origin: Offset,
    val angleRad: Float,
    val speedPxPerSec: Float,
    val baseRadiusPx: Float,
    val color: Color,
    val createdAtMs: Long,
    val lifeMs: Long,
    val isFourPoint: Boolean,
)

/**
 * Overlay efek bintang-bintang interaktif saat layar disentuh/diklik.
 * Menggunakan PointerEventPass.Initial agar tidak memblokir klik tombol atau scroll.
 */
@Composable
fun TapSparkleOverlay(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    burstCount: Int = 7,
    lifeMs: Long = 520L,
    content: @Composable BoxScope.() -> Unit,
) {
    val particles = remember { mutableStateListOf<SparkleParticle>() }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var burstSeq by remember { mutableLongStateOf(0L) }

    LaunchedEffect(particles.size) {
        while (particles.isNotEmpty()) {
            val current = System.currentTimeMillis()
            nowMs = current
            particles.removeAll { current - it.createdAtMs >= it.lifeMs }
            delay(16L)
        }
    }

    Box(
        modifier = modifier.pointerInput(enabled, burstCount, lifeMs) {
            if (!enabled) return@pointerInput
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                    val downChange = event.changes.firstOrNull { it.pressed && !it.previousPressed }
                    if (downChange != null) {
                        val origin = downChange.position
                        val createdAt = System.currentTimeMillis()
                        val safeCount = burstCount.coerceIn(3, 14)
                        val seq = burstSeq++

                        for (i in 0 until safeCount) {
                            val seed = ((seq * 31L + i * 17L) % 97L).toFloat() / 97f
                            val spreadAngle = (2f * PI.toFloat() * i / safeCount) + (seed - 0.5f) * 0.45f
                            particles.add(
                                SparkleParticle(
                                    origin = origin,
                                    angleRad = spreadAngle,
                                    speedPxPerSec = 70f + seed * 95f,
                                    baseRadiusPx = 6f + seed * 8f,
                                    color = SparkleColors[(i + seq.toInt()) % SparkleColors.size],
                                    createdAtMs = createdAt,
                                    lifeMs = lifeMs,
                                    isFourPoint = i % 2 == 0,
                                ),
                            )
                        }
                        nowMs = createdAt
                    }
                }
            }
        },
    ) {
        content()

        if (enabled && particles.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val activeTime = nowMs
                for (p in particles) {
                    val progress = ((activeTime - p.createdAtMs).toFloat() / p.lifeMs.toFloat())
                        .coerceIn(0f, 1f)
                    val alpha = (1f - progress) * (1f - progress)
                    if (alpha <= 0.01f) continue

                    val travel = p.speedPxPerSec * (progress * p.lifeMs / 1000f)
                    val center = Offset(
                        x = p.origin.x + cos(p.angleRad) * travel,
                        y = p.origin.y + sin(p.angleRad) * travel,
                    )
                    val radius = p.baseRadiusPx * (1f - 0.35f * progress)

                    if (p.isFourPoint) {
                        drawFourPointStar(
                            center = center,
                            outerRadius = radius,
                            color = p.color.copy(alpha = alpha),
                        )
                    } else {
                        drawCircle(
                            color = p.color.copy(alpha = alpha * 0.85f),
                            radius = radius * 0.45f,
                            center = center,
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawFourPointStar(
    center: Offset,
    outerRadius: Float,
    color: Color,
) {
    val innerRadius = outerRadius * 0.28f
    val path = Path().apply {
        moveTo(center.x, center.y - outerRadius)
        quadraticTo(center.x, center.y, center.x + outerRadius, center.y)
        quadraticTo(center.x, center.y, center.x, center.y + outerRadius)
        quadraticTo(center.x, center.y, center.x - outerRadius, center.y)
        quadraticTo(center.x, center.y, center.x, center.y - outerRadius)
        close()
    }
    drawPath(path = path, color = color)
    drawCircle(color = color.copy(alpha = (color.alpha * 0.6f).coerceIn(0f, 1f)), radius = innerRadius, center = center)
}
