// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.components

import ai.zyraxon.assistant.ui.theme.Glass
import ai.zyraxon.assistant.ui.theme.ZyThemeMode
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * THE AURA.
 *
 * One orb, three moods. The same shape is recoloured by the active look and the
 * colours glide from one look to the next, so changing the theme is a change of
 * mood, not a different picture:
 *
 *  - LIGHT   — a soft white pearl with a blush-pink and pale-blue edge.
 *  - DARK    — deep indigo with a violet body and a teal rim.
 *  - HORROR  — charcoal smoke with a faint blood-dark rim.
 *
 * The body is a sphere of fine dots that turns slowly, with light moving across
 * it. When the microphone is open — or the assistant is speaking — rings of
 * swell move out from the orb like waves on the sea, taller the louder the
 * voice is.
 */
private class OrbLook(
    val glow: Color,
    val core: Color,
    val mid: Color,
    val rim: Color,
    val dot: Color,
    val wave: Color,
    val wave2: Color,
    val shade: Color
)

private fun lookFor(mode: ZyThemeMode): OrbLook = when (mode) {
    ZyThemeMode.LIGHT -> OrbLook(
        glow = Color(0xFFFFD3E8), core = Color(0xFFFFFFFF), mid = Color(0xFFFFF2F9), rim = Color(0xFFCFE2FF),
        dot = Color(0xFFB2A4F2), wave = Color(0xFFFFFFFF), wave2 = Color(0xFFB9D2FF), shade = Color(0xFF9CA8E6)
    )
    ZyThemeMode.DARK -> OrbLook(
        glow = Color(0xFF6D5BF0), core = Color(0xFF241F5E), mid = Color(0xFF5848D6), rim = Color(0xFF37D6C5),
        dot = Color(0xFFD3CCFF), wave = Color(0xFF8B7BFF), wave2 = Color(0xFF37D6C5), shade = Color(0xFF000000)
    )
    ZyThemeMode.HORROR -> OrbLook(
        glow = Color(0xFF5E5659), core = Color(0xFF0B0809), mid = Color(0xFF3A3335), rim = Color(0xFF8A2430),
        dot = Color(0xFFB9B0B2), wave = Color(0xFF9A8F92), wave2 = Color(0xFF7A1B24), shade = Color(0xFF000000)
    )
}

@Composable
private fun rememberOrbLook(mode: ZyThemeMode): OrbLook {
    val t = lookFor(mode)
    val spec = tween<Color>(durationMillis = 700)
    val glow by animateColorAsState(t.glow, spec, label = "orb_glow")
    val core by animateColorAsState(t.core, spec, label = "orb_core")
    val mid by animateColorAsState(t.mid, spec, label = "orb_mid")
    val rim by animateColorAsState(t.rim, spec, label = "orb_rim")
    val dot by animateColorAsState(t.dot, spec, label = "orb_dot")
    val wave by animateColorAsState(t.wave, spec, label = "orb_wave")
    val wave2 by animateColorAsState(t.wave2, spec, label = "orb_wave2")
    val shade by animateColorAsState(t.shade, spec, label = "orb_shade")
    return OrbLook(glow, core, mid, rim, dot, wave, wave2, shade)
}

/** Points spread evenly over a sphere (the golden-angle spiral): x, y, z in -1..1. */
private val DotX = FloatArray(DOT_COUNT)
private val DotY = FloatArray(DOT_COUNT)
private val DotZ = FloatArray(DOT_COUNT)

private const val DOT_COUNT = 1100

private val dotsReady: Boolean = run {
    val golden = PI * (3.0 - sqrt(5.0))
    for (i in 0 until DOT_COUNT) {
        val y = 1.0 - 2.0 * (i + 0.5) / DOT_COUNT
        val r = sqrt(1.0 - y * y)
        val phi = golden * i
        DotX[i] = (cos(phi) * r).toFloat()
        DotY[i] = y.toFloat()
        DotZ[i] = (sin(phi) * r).toFloat()
    }
    true
}

/** A wavy closed ring: the radius swells and falls around the circle, like a sea swell. */
private fun wavePath(cx: Float, cy: Float, radius: Float, amp: Float, lobes: Int, phase: Float): Path {
    val path = Path()
    val steps = 96
    for (i in 0..steps) {
        val th = (i.toDouble() / steps * 2.0 * PI).toFloat()
        val swell = sin(lobes * th + phase) + 0.5f * sin((lobes + 2) * th - phase * 1.3f)
        val r = radius * (1f + amp * swell)
        val x = cx + cos(th) * r
        val y = cy + sin(th) * r
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

@Composable
fun LivingAuraSphere(
    isListening: Boolean,
    isSpeaking: Boolean,
    audioLevel: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    check(dotsReady)
    val context = LocalContext.current
    val look = rememberOrbLook(Glass.mode)
    val transition = rememberLiveTransition(label = "living_aura_anim")

    // Slow turn of the dotted sphere, and the phase the waves travel on.
    val spin by transition.animateFloat(
        initialValue = 0f, targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(26000, easing = LinearEasing), RepeatMode.Restart),
        label = "aura_spin"
    )
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing), RepeatMode.Restart),
        label = "aura_phase"
    )
    val breath by transition.animateFloat(
        initialValue = 0.965f, targetValue = 1.035f,
        animationSpec = infiniteRepeatable(tween(3200, easing = LinearEasing), RepeatMode.Reverse),
        label = "aura_breath"
    )

    val active = isListening || isSpeaking
    // How strongly the swell shows: faint at rest, full when a voice is on.
    val activity by animateFloatAsState(if (active) 1f else 0.22f, tween(450), label = "aura_activity")
    val heard by animateFloatAsState(audioLevel.coerceIn(0f, 1f), tween(90), label = "aura_heard")
    // A speaking voice has no meter of its own, so it gets a natural rise and fall.
    val voice = if (isSpeaking && !isListening) max(heard, 0.38f + 0.26f * sin(phase * 2.3f)) else heard
    val level = voice.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .size(300.dp)
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {
                Glass.vibrate(context, 22)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(300.dp)) {
            val c = Offset(size.width / 2f, size.height / 2f)
            val orbR = (size.width / 2f) * 0.54f * breath * (1f + level * 0.07f)
            val isLight = Glass.mode == ZyThemeMode.LIGHT

            // 1. Ambient glow, wide and soft.
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(look.glow.copy(alpha = 0.42f + 0.22f * level), look.glow.copy(alpha = 0.14f), Color.Transparent),
                    center = c, radius = orbR * 2.15f
                ),
                radius = orbR * 2.15f, center = c
            )

            // 2. Waves: four rings of swell, each with its own pace and number of crests.
            for (k in 0 until 4) {
                val ringR = orbR * (1.13f + 0.15f * k)
                val amp = (0.008f + level * 0.050f) * (1f + 0.32f * k) * (0.35f + 0.65f * activity)
                val dir = if (k % 2 == 0) 1f else -1f
                val path = wavePath(c.x, c.y, ringR, amp, 3 + k, phase * (1f + 0.35f * k) * dir)
                val colour = if (k % 2 == 0) look.wave else look.wave2
                val a = (0.62f - 0.13f * k) * activity
                drawPath(path, colour.copy(alpha = a * 0.16f))
                drawPath(path, colour.copy(alpha = a), style = Stroke(width = (2.6f - 0.4f * k).dp.toPx(), cap = StrokeCap.Round))
            }

            // 3. A soft shadow under the orb so a white orb still stands on a light screen.
            if (isLight) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(look.shade.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(c.x, c.y + orbR * 0.18f), radius = orbR * 1.25f
                    ),
                    radius = orbR * 1.25f, center = Offset(c.x, c.y + orbR * 0.18f)
                )
            }

            // 4. The body: light falls from the upper left.
            val hi = Offset(c.x - orbR * 0.32f, c.y - orbR * 0.36f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(look.core, look.mid, look.rim),
                    center = hi, radius = orbR * 1.55f
                ),
                radius = orbR, center = c
            )

            // 5. The dotted sphere, turning slowly. Dots on the near side only; the
            //    ones facing us are larger and brighter, so it reads as depth.
            val ca = cos(spin); val sa = sin(spin)
            val tilt = 0.38f
            val ct = cos(tilt); val st = sin(tilt)
            val sphereR = orbR * 0.97f
            for (i in 0 until DOT_COUNT) {
                val x = DotX[i]; val y = DotY[i]; val z = DotZ[i]
                val x1 = x * ca + z * sa
                val z1 = -x * sa + z * ca
                val y2 = y * ct - z1 * st
                val z2 = y * st + z1 * ct
                if (z2 < -0.04f) continue
                val depth = (z2 + 1f) / 2f
                val rad = (0.50f + 1.45f * depth).dp.toPx()
                drawCircle(
                    color = look.dot.copy(alpha = (0.16f + 0.74f * depth) * (if (isLight) 0.90f else 1f)),
                    radius = rad,
                    center = Offset(c.x + x1 * sphereR, c.y + y2 * sphereR)
                )
            }

            // 6. A band of light drifting across the orb, brighter with the voice.
            val bandX = c.x + sin(phase * 0.5f) * orbR * 0.35f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.White.copy(alpha = (if (isLight) 0.55f else 0.20f) + 0.18f * level), Color.Transparent),
                    center = Offset(bandX, c.y - orbR * 0.28f), radius = orbR * 0.62f
                ),
                radius = orbR * 0.62f, center = Offset(bandX, c.y - orbR * 0.28f)
            )

            // 7. Rim light: a fine edge so the orb is crisp in every look.
            drawCircle(
                brush = Brush.sweepGradient(
                    listOf(
                        look.rim.copy(alpha = 0.90f), Color.White.copy(alpha = if (isLight) 0.95f else 0.45f),
                        look.rim.copy(alpha = 0.30f), look.rim.copy(alpha = 0.90f)
                    ),
                    center = c
                ),
                radius = orbR, center = c,
                style = Stroke(width = 1.6f.dp.toPx())
            )
        }
    }
}
