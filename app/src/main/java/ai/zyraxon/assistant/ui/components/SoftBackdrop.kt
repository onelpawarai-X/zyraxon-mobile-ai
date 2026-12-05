// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.components

import ai.zyraxon.assistant.ui.theme.Glass
import ai.zyraxon.assistant.ui.theme.ZyThemeMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The soft atmosphere behind everything: slow, large, blurred clouds of colour.
 *
 *  - LIGHT  — blush-pink and pale-blue clouds on cream.
 *  - DARK   — indigo and violet fog.
 *  - HORROR — dense dark-ash smoke (drawn over the existing scene; it adds no fire).
 */
@Composable
fun SoftBackdrop(modifier: Modifier = Modifier) {
    val clock = rememberLiveTransition(label = "soft_backdrop")
    val t by clock.animateFloat(
        initialValue = 0f, targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(42000, easing = LinearEasing), RepeatMode.Restart),
        label = "soft_t"
    )
    val mode = Glass.mode
    val clouds: List<Color> = when (mode) {
        ZyThemeMode.LIGHT -> listOf(Color(0x66FFB8DC), Color(0x66B9D4FF), Color(0x55E6C9FF), Color(0x55FFE3F1))
        ZyThemeMode.DARK -> listOf(Color(0x556D5BF0), Color(0x4437D6C5), Color(0x449B5BFF), Color(0x442C3A9E))
        ZyThemeMode.HORROR -> listOf(Color(0x66544C4F), Color(0x55302A2C), Color(0x66463F42), Color(0x55201B1D))
    }
    Canvas(modifier = modifier.fillMaxSize()) {
        if (mode == ZyThemeMode.HORROR) {
            // Heavy ash: a dark veil, so the smoke below reads as a thick haze.
            drawRect(Brush.verticalGradient(listOf(Color(0x990C0A0B), Color(0x55181314), Color(0xB30C0A0B))))
        }
        val w = size.width
        val h = size.height
        val big = maxOf(w, h)
        for (i in clouds.indices) {
            val a = t + i * 1.7f
            val cx = w * (0.5f + 0.38f * sin(a * (1f + 0.15f * i)) * (if (i % 2 == 0) 1f else -1f))
            val cy = h * (0.5f + 0.34f * cos(a * 0.8f + i))
            val r = big * (0.42f + 0.07f * sin(a * 1.3f))
            drawCircle(
                brush = Brush.radialGradient(listOf(clouds[i], Color.Transparent), center = Offset(cx, cy), radius = r),
                radius = r, center = Offset(cx, cy)
            )
        }
    }
}
