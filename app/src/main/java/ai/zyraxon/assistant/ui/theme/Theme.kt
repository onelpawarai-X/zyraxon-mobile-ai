// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val VoidBlack = Color(0xFF080607)
val DarkBlood = Color(0xFF1B1517)
val BloodRed = Color(0xFFB81D32)
val BloodPink = Color(0xFFE0243F)
val DeepBlood = Color(0xFF271E21)
val GlassSurface = Color(0xCC1B1517)
val GlassSurfaceLight = Color(0x992E0000)

val TextPrimary = Color(0xFFF6EDEF)
val TextSecondary = Color(0xFFD2C3C7)
val TextMuted = Color(0xFF94868A)
val BorderGlow = Color(0x66B3263A)

private val DarkColorScheme = darkColorScheme(
    primary = BloodPink,
    onPrimary = Color.White,
    primaryContainer = BloodRed,
    onPrimaryContainer = Color.White,
    secondary = BloodRed,
    onSecondary = Color.White,
    secondaryContainer = DeepBlood,
    onSecondaryContainer = TextPrimary,
    tertiary = BloodPink,
    background = VoidBlack,
    onBackground = TextPrimary,
    surface = DarkBlood,
    onSurface = TextPrimary,
    surfaceVariant = GlassSurface,
    onSurfaceVariant = TextSecondary
)

private val NeutralDarkScheme = darkColorScheme(
    primary = Color(0xFF8B7BFF), onPrimary = Color.White,
    background = Color(0xFF0A0B0E), onBackground = Color(0xFFF2F3F7),
    surface = Color(0xFF16181D), onSurface = Color(0xFFF2F3F7),
    surfaceVariant = Color(0xFF21252D), onSurfaceVariant = Color(0xFFB7BCC9)
)

private val LightScheme = androidx.compose.material3.lightColorScheme(
    primary = Color(0xFF5B4BE8), onPrimary = Color.White,
    background = Color(0xFFF4F4F6), onBackground = Color(0xFF14161C),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF14161C),
    surfaceVariant = Color(0xFFEFEFF3), onSurfaceVariant = Color(0xFF4A4F5C)
)

@Composable
fun ZyraxonTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = when (Glass.mode) {
            ZyThemeMode.HORROR -> DarkColorScheme
            ZyThemeMode.DARK -> NeutralDarkScheme
            ZyThemeMode.LIGHT -> LightScheme
        },
        content = content
    )
}
