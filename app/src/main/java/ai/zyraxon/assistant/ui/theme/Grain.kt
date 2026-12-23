// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.theme

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import java.util.Random

/**
 * The matte micro-grain surface: one flat colour and a tile of single-pixel
 * luminance noise repeated across it.
 *
 * The tile is random at every pixel, so it carries no low-frequency structure —
 * that is what makes the repeat invisible no matter where the tile boundary
 * falls. Grain is 1:1 with device pixels, which keeps it finer than any density
 * scaled drawable could be.
 */
private const val TILE = 128

/** One noise tile, drawn over the base colour at a per-theme alpha. */
class GrainPaint internal constructor(
    val dark: ShaderBrush,
    val light: ShaderBrush,
    val darkAlpha: Float,
    val lightAlpha: Float
)

private fun speckTile(argb: Int, coverage: Float, seed: Long): ShaderBrush {
    val rnd = Random(seed)
    val px = IntArray(TILE * TILE)
    val rgb = argb and 0x00FFFFFF
    for (i in px.indices) {
        // Only a minority of pixels carry a speck; the rest are fully
        // transparent so the surface stays smooth rather than sandy.
        val a = if (rnd.nextFloat() < coverage) (rnd.nextFloat() * 255f).toInt() else 0
        px[i] = (a shl 24) or rgb
    }
    val bitmap = Bitmap.createBitmap(px, TILE, TILE, Bitmap.Config.ARGB_8888)
    val shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    return ShaderBrush(shader)
}

private val GRANULAR = mapOf(
    ZyThemeMode.LIGHT to GrainPaint(
        dark = speckTile(0xFF14161C.toInt(), 0.16f, 0x1A7),
        light = speckTile(0xFFFFFFFF.toInt(), 0.09f, 0x2B9),
        darkAlpha = 0.085f, lightAlpha = 0.055f
    ),
    ZyThemeMode.DARK to GrainPaint(
        dark = speckTile(0xFF05060A.toInt(), 0.10f, 0x3C1),
        light = speckTile(0xFFEDF0FF.toInt(), 0.14f, 0x4D3),
        darkAlpha = 0.065f, lightAlpha = 0.065f
    ),
    ZyThemeMode.HORROR to GrainPaint(
        dark = speckTile(0xFF0A0305.toInt(), 0.10f, 0x5E5),
        light = speckTile(0xFFF3E7EA.toInt(), 0.14f, 0x6F7),
        darkAlpha = 0.075f, lightAlpha = 0.070f
    )
)

/** The grain of one look, for the tests and for any non-composable painter. */
internal fun grainFor(mode: ZyThemeMode): GrainPaint = GRANULAR.getValue(mode)

/** The grain of the look that is on right now. Generated once per theme. */
@Composable
fun rememberGrain(): GrainPaint = remember(Glass.mode) { GRANULAR.getValue(Glass.mode) }

/** Lays the noise over whatever is already drawn in this draw pass. */
fun DrawScope.drawGrain(grain: GrainPaint, scale: Float = 1f) {
    drawRect(brush = grain.dark, alpha = (grain.darkAlpha * scale).coerceIn(0f, 1f))
    drawRect(brush = grain.light, alpha = (grain.lightAlpha * scale).coerceIn(0f, 1f))
}

/**
 * The whole screen behind the app: a flat matte colour with the micro-grain on
 * top. No light source, no gradient — the material is the same at every pixel.
 */
@Composable
fun MatteBackground(
    modifier: Modifier = Modifier,
    base: Color = Glass.screen,
    grainScale: Float = 1f
) {
    val grain = rememberGrain()
    Canvas(modifier.fillMaxSize()) {
        drawRect(color = base)
        drawGrain(grain, grainScale)
    }
}
