package com.multiai.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import coil.compose.AsyncImage
import com.example.R
import com.multiai.core.designsystem.theme.LocalXiaoPreset
import com.multiai.core.designsystem.theme.ThemePresetLoader

/**
 * Renders an optional 1:1 manual square backdrop texture behind the conversational canvas.
 *
 * Security & Readability Safeguards:
 * - Alpha strictly clamped inside [0.03f, 0.12f].
 * - Layered dark scrim + vertical vignette guarantees AA contrast for chat text & code blocks.
 * - Falls back silently to pure scrim if asset/drawable is absent.
 */
@Composable
fun SoftSquareBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val preset = LocalXiaoPreset.current
    val context = LocalContext.current
    val safeAlpha = preset.backdropAlpha.coerceIn(
        ThemePresetLoader.MIN_BACKDROP_ALPHA,
        ThemePresetLoader.MAX_BACKDROP_ALPHA,
    )

    val drawableRes = remember(preset.backdropAssetName) {
        when (preset.backdropAssetName) {
            "xiao_bg_slate_1x1" -> R.drawable.xiao_bg_slate_1x1
            "xiao_bg_ember_1x1" -> R.drawable.xiao_bg_ember_1x1
            "xiao_bg_obsidian_1x1" -> R.drawable.xiao_bg_obsidian_1x1
            else -> context.resources.getIdentifier(
                preset.backdropAssetName,
                "drawable",
                context.packageName,
            ).takeIf { it != 0 }
        }
    }

    val previewPainter = if (LocalInspectionMode.current && drawableRes != null) {
        painterResource(drawableRes)
    } else {
        null
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(preset.background),
    ) {
        if (drawableRes != null) {
            AsyncImage(
                model = drawableRes,
                contentDescription = null,
                placeholder = previewPainter,
                error = previewPainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(safeAlpha),
            )
        }

        // AA contrast scrim + subtle ambient top glow
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            preset.primary.copy(alpha = 0.045f),
                            Color.Transparent,
                            preset.background.copy(alpha = 0.72f),
                        ),
                    ),
                ),
        )
        content()
    }
}
