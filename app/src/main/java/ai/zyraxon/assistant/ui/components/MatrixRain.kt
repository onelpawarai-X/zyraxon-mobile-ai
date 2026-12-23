// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.random.Random

private data class MatrixColumn(val xRatio: Float, val speed: Float, val offset: Float, val length: Int)

/**
 * The Terminal's backdrop: a dark matrix of falling green glyphs, drawn behind
 * the scrollback. It is decorative only — a Canvas with no input — so the shell
 * underneath stays fully usable while it runs.
 */
@Composable
fun MatrixRainBackground(modifier: Modifier = Modifier) {
    val transition = rememberLiveTransition(label = "matrix")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )
    val columns = remember {
        val rnd = Random(7)
        List(22) {
            MatrixColumn(
                xRatio = (it + 0.5f) / 22f,
                speed = 0.6f + rnd.nextFloat() * 0.9f,
                offset = rnd.nextFloat(),
                length = 6 + rnd.nextInt(10)
            )
        }
    }
    Canvas(modifier = modifier) {
        val colWidth = size.width / 22f
        val glyph = 14f
        columns.forEach { column ->
            val headY = ((column.offset + phase * column.speed) % 1.2f) * size.height - size.height * 0.2f
            for (k in 0 until column.length) {
                val y = headY - k * glyph
                if (y < -glyph || y > size.height) continue
                val fade = 1f - k.toFloat() / column.length
                val rainColor = if (k == 0) Color(0xFFFF8599) else Color(0xFFFF1E44)
                drawRect(
                    color = rainColor.copy(alpha = 0.22f * fade * fade),
                    topLeft = Offset(column.xRatio * size.width, y),
                    size = androidx.compose.ui.geometry.Size(colWidth * 0.5f, glyph * 0.7f)
                )
            }
        }
    }
}
