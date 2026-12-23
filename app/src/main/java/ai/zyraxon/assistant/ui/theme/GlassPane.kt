// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A sheet of glass on the matte surface.
 *
 * Three things make it read as glass and none of them is a gradient: the fill is
 * translucent, so the grain and colour of the screen show through; a one-pixel
 * hairline traces the edge; and a neutral shadow lifts it off the board. The pane
 * carries its own micro-grain at a reduced strength, so a button has the same
 * material as the screen behind it.
 *
 * Put it before `clickable`, so the touch area is the whole pane.
 */
@androidx.compose.runtime.Composable
fun Modifier.glassPane(shape: Shape, fill: Color, elevation: Dp = 6.dp): Modifier {
    val grain = rememberGrain()
    return this
        .shadow(elevation, shape, clip = false, ambientColor = Glass.shadow, spotColor = Glass.shadow)
        .clip(shape)
        .background(fill)
        .drawBehind { drawGrain(grain, 0.5f) }
        .border(1.dp, Glass.border, shape)
}

/** The same glass for a pane that carries a lot of content (the composer, bars). */
@androidx.compose.runtime.Composable
fun Modifier.glassPanel(shape: Shape, fill: Color): Modifier = glassPane(shape, fill, 12.dp)
