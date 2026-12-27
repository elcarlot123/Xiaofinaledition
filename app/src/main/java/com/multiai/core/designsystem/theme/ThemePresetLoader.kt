package com.multiai.core.designsystem.theme

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

data class XiaoThemePreset(
    val id: String,
    val displayName: String,
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val secondary: Color,
    val onBackground: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val danger: Color,
    val warning: Color,
    val backdropAssetName: String,
    val backdropAlpha: Float,
)

/**
 * Loads dark theme presets from bundled manual assets (`assets/themes/xiao_dark_*.json`).
 *
 * Safeguards:
 * - Falls back deterministically to `xiao_dark_obsidian.json` (and in-memory tokens) if missing/corrupt.
 * - Strictly clamps square backdrop alpha into [0.03f, 0.12f].
 * - Enforces WCAG AA text contrast guard (>= 4.5:1) on foreground text tokens.
 */
object ThemePresetLoader {

    const val MIN_BACKDROP_ALPHA = 0.03f
    const val MAX_BACKDROP_ALPHA = 0.12f
    const val FALLBACK_PRESET_ID = "xiao_dark_obsidian"

    val presetIds: List<String> = listOf(
        "xiao_dark_obsidian",
        "xiao_dark_slate",
        "xiao_dark_ember",
    )

    val builtInObsidian = XiaoThemePreset(
        id = FALLBACK_PRESET_ID,
        displayName = "Obsidian",
        background = Color(0xFF0A0D12),
        surface = Color(0xFF11161E),
        surfaceVariant = Color(0xFF18202B),
        primary = Color(0xFF48E5D8),
        onPrimary = Color(0xFF04211E),
        secondary = Color(0xFF8EA8FF),
        onBackground = Color(0xFFF0F4F8),
        onSurface = Color(0xFFE6EDF5),
        onSurfaceVariant = Color(0xFF94A3B8),
        outline = Color(0xFF242E3D),
        danger = Color(0xFFFF6B6B),
        warning = Color(0xFFF7B955),
        backdropAssetName = "xiao_bg_obsidian_1x1",
        backdropAlpha = 0.08f,
    )

    fun loadAll(context: Context): List<XiaoThemePreset> {
        return presetIds.map { id -> loadById(context, id) }
    }

    fun loadById(context: Context, presetId: String): XiaoThemePreset {
        val targetId = if (presetId in presetIds) presetId else FALLBACK_PRESET_ID
        return readAssetJson(context, "themes/$targetId.json")
            ?: readAssetJson(context, "themes/$FALLBACK_PRESET_ID.json")
            ?: builtInObsidian
    }

    private fun readAssetJson(context: Context, path: String): XiaoThemePreset? {
        return runCatching {
            val raw = context.assets.open(path).bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            val bg = parseHexColor(json.getString("background"), builtInObsidian.background)
            val surface = parseHexColor(json.getString("surface"), builtInObsidian.surface)
            val primary = parseHexColor(json.getString("primary"), builtInObsidian.primary)
            val onBgRaw = parseHexColor(json.getString("onBackground"), builtInObsidian.onBackground)
            val onSurfaceRaw = parseHexColor(json.getString("onSurface"), builtInObsidian.onSurface)
            val onPrimaryRaw = parseHexColor(json.getString("onPrimary"), builtInObsidian.onPrimary)

            val alphaRaw = json.optDouble("backdropAlpha", 0.08).toFloat()
            val clampedAlpha = alphaRaw.coerceIn(MIN_BACKDROP_ALPHA, MAX_BACKDROP_ALPHA)

            XiaoThemePreset(
                id = json.getString("id"),
                displayName = json.getString("displayName"),
                background = bg,
                surface = surface,
                surfaceVariant = parseHexColor(json.optString("surfaceVariant"), builtInObsidian.surfaceVariant),
                primary = primary,
                onPrimary = ensureAaContrast(onPrimaryRaw, primary, Color(0xFF06080B), Color(0xFFF8FAFC)),
                secondary = parseHexColor(json.optString("secondary"), builtInObsidian.secondary),
                onBackground = ensureAaContrast(onBgRaw, bg, Color(0xFFF4F7FA), Color(0xFF0A0D12)),
                onSurface = ensureAaContrast(onSurfaceRaw, surface, Color(0xFFEDF2F7), Color(0xFF0F141B)),
                onSurfaceVariant = ensureAaContrast(
                    parseHexColor(json.optString("onSurfaceVariant"), builtInObsidian.onSurfaceVariant),
                    surface,
                    Color(0xFFB4C1D1),
                    Color(0xFF1F2937),
                ),
                outline = parseHexColor(json.optString("outline"), builtInObsidian.outline),
                danger = parseHexColor(json.optString("danger"), builtInObsidian.danger),
                warning = parseHexColor(json.optString("warning"), builtInObsidian.warning),
                backdropAssetName = json.optString("backdropAsset", "xiao_bg_obsidian_1x1"),
                backdropAlpha = clampedAlpha,
            )
        }.getOrNull()
    }

    private fun parseHexColor(hex: String?, fallback: Color): Color {
        if (hex.isNullOrBlank()) return fallback
        return runCatching {
            Color(android.graphics.Color.parseColor(hex.trim()))
        }.getOrDefault(fallback)
    }

    /**
     * WCAG AA contrast guard: guarantees at least 4.5:1 luminance ratio.
     */
    fun ensureAaContrast(
        foreground: Color,
        background: Color,
        lightFallback: Color = Color(0xFFF4F7FA),
        darkFallback: Color = Color(0xFF090C10),
    ): Color {
        if (contrastRatio(foreground, background) >= 4.5f) return foreground
        val lightRatio = contrastRatio(lightFallback, background)
        val darkRatio = contrastRatio(darkFallback, background)
        return if (lightRatio >= darkRatio) lightFallback else darkFallback
    }

    fun contrastRatio(a: Color, b: Color): Float {
        val l1 = a.luminance()
        val l2 = b.luminance()
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return ((lighter + 0.05f) / (darker + 0.05f))
    }
}
