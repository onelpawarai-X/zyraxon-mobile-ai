// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A cotton-soft, raised pane. In the light and dark looks it gets a wide soft
 * shadow, a fill that is lighter on top (so it looks plumped up), and a thin
 * bright edge along the top where the light lands. In the horror look it stays
 * the flat glass it was, so that look keeps its weight.
 *
 * Put it before `clickable`, so the touch area is the whole raised shape.
 */
fun Modifier.puffy(shape: Shape, fill: Color, elevation: Dp = 6.dp): Modifier {
    if (Glass.isHorror) {
        return this.clip(shape).background(fill).border(1.dp, Glass.borderSoft, shape)
    }
    val light = Glass.isLight
    val top = if (light) lerp(fill, Color.White, 0.65f) else lerp(fill, Color.White, 0.12f)
    val shadow = if (light) Color(0x559F7BF5) else Color(0xAA05061A)
    val edge = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (light) 0.95f else 0.30f),
            Glass.borderSoft
        )
    )
    return this
        .shadow(elevation, shape, clip = false, ambientColor = shadow, spotColor = shadow)
        .clip(shape)
        .background(Brush.verticalGradient(listOf(top, fill)))
        .border(1.dp, edge, shape)
}

/** The same raised look for a pane that carries a lot of content (the composer, bars). */
fun Modifier.puffyPane(shape: Shape, fill: Color): Modifier = puffy(shape, fill, 10.dp)
