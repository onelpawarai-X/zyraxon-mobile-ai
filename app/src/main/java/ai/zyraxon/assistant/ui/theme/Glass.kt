// ZYRAXON AI — Copyright (c) 2026 onelpawarai. All rights reserved.
// Distributed under the ZYRAXON Sovereign License, X Edition (ZSL-X).
// See LICENSE in the repository root.

package ai.zyraxon.assistant.ui.theme

import ai.zyraxon.assistant.i18n.t
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** The three looks of the app. */
enum class ZyThemeMode(val title: String, val icon: String) {
    HORROR(t("ভয়ঙ্কর"), ""),
    DARK(t("ডার্ক"), ""),
    LIGHT(t("লাইট"), "")
}

private class Pal(
    val base: Color, val sheet: Color, val row: Color,
    val border: Color, val borderSoft: Color, val borderGlow: Color,
    val tp: Color, val ts: Color, val tm: Color, val td: Color,
    val accent: Color, val accent2: Color, val accent3: Color, val accentFill: Color,
    val screen: Color, val screen2: Color, val light: Boolean
)

private val HorrorPal = Pal(
    base = Color(0xFF141112), sheet = Color(0xFF171314), row = Color(0xFF241E20),
    border = Color(0x66C9B8BC), borderSoft = Color(0x33C9B8BC), borderGlow = Color(0x88B3263A),
    tp = Color(0xFFF4ECEE), ts = Color(0xFFCDBFC3), tm = Color(0xFF93868A), td = Color(0xFF605558),
    accent = Color(0xFFE0243F), accent2 = Color(0xFFD9654A), accent3 = Color(0xFFB45BC9), accentFill = Color(0xFFB81D32),
    screen = Color(0xFF0C0A0B), screen2 = Color(0xFF1C1719), light = false
)

private val DarkPal = Pal(
    base = Color(0xFF14172B), sheet = Color(0xFF191C34), row = Color(0xFF232748),
    border = Color(0x44D5D8FF), borderSoft = Color(0x26D5D8FF), borderGlow = Color(0x778B7BFF),
    tp = Color(0xFFF2F4FF), ts = Color(0xFFBDC3E6), tm = Color(0xFF8189B3), td = Color(0xFF555C85),
    accent = Color(0xFF9A8CFF), accent2 = Color(0xFF3FDCCB), accent3 = Color(0xFFEA86F8), accentFill = Color(0xFF6D5BF0),
    screen = Color(0xFF0B0D1E), screen2 = Color(0xFF1A1E3D), light = false
)

private val LightPal = Pal(
    base = Color(0xFFFFFBFE), sheet = Color(0xFFFFFAFD), row = Color(0xFFF6EEF8),
    border = Color(0x33A58BC9), borderSoft = Color(0x22A58BC9), borderGlow = Color(0x669F7BF5),
    tp = Color(0xFF1F1B2E), ts = Color(0xFF4A4562), tm = Color(0xFF766F92), td = Color(0xFFA7A1C0),
    accent = Color(0xFF7A5CF5), accent2 = Color(0xFF2BA3C9), accent3 = Color(0xFFE05AA8), accentFill = Color(0xFF7A5CF5),
    screen = Color(0xFFFDF2F8), screen2 = Color(0xFFE9EEFF), light = true
)

/**
 * The palette every screen reads. Each colour is a getter over the current
 * theme, and the theme is Compose state, so changing it repaints everything
 * that has already been drawn — no screen has to be told.
 */
object Glass {
    /** The user's brand colours, when a brand kit is applied; they replace the accents of every look. */
    var brandPrimary: Color? by mutableStateOf(null)
    var brandSecondary: Color? by mutableStateOf(null)

    /** Which of the three looks is on. */
    var mode: ZyThemeMode by mutableStateOf(ZyThemeMode.HORROR)

    private val p: Pal get() = when (mode) {
        ZyThemeMode.HORROR -> HorrorPal
        ZyThemeMode.DARK -> DarkPal
        ZyThemeMode.LIGHT -> LightPal
    }

    val isLight: Boolean get() = p.light
    val isHorror: Boolean get() = mode == ZyThemeMode.HORROR

    /** The screen behind everything. */
    val screen: Color get() = p.screen
    val screen2: Color get() = p.screen2

    /** A glass pane. */
    fun fill(alpha: Float): Color =
        if (p.light) p.base.copy(alpha = alpha.coerceIn(0.52f, 0.9f))
        else p.base.copy(alpha = alpha.coerceIn(0.30f, 0.94f))

    /** A richer pane for sheets that carry a lot of text. */
    fun sheetFill(alpha: Float): Color =
        if (p.light) p.sheet.copy(alpha = (alpha + 0.30f).coerceIn(0.85f, 0.99f))
        else p.sheet.copy(alpha = (alpha + 0.30f).coerceIn(0.55f, 0.98f))

    /** A subtler pane for chips and list rows. */
    fun rowFill(alpha: Float): Color =
        if (p.light) p.row.copy(alpha = (alpha + 0.45f).coerceIn(0.6f, 1f))
        else p.row.copy(alpha = (alpha * 0.95f).coerceIn(0.25f, 0.85f))

    val border: Color get() = p.border
    val borderSoft: Color get() = p.borderSoft
    val borderGlow: Color get() = p.borderGlow

    val textPrimary: Color get() = p.tp
    val textSecondary: Color get() = p.ts
    val textMuted: Color get() = p.tm
    val textDisabled: Color get() = p.td

    /** Text that sits on a saturated accent chip. */
    val textOnAccent: Color = Color(0xFFFFFFFF)

    // Accents
    val pink: Color get() = brandPrimary ?: p.accent
    val cyan: Color get() = brandSecondary ?: p.accent2
    val violet: Color get() = p.accent3
    val green: Color get() = Color(0xFF10B981)
    val red: Color get() = if (mode == ZyThemeMode.HORROR) Color(0xFFFF1744) else Color(0xFFEF4444)
    val amber: Color get() = Color(0xFFFF9F1C)

    /** Filled accents, for primary buttons and active pills. */
    val pinkFill: Color get() = brandPrimary ?: p.accentFill
    val cyanFill: Color get() = brandSecondary ?: if (mode == ZyThemeMode.HORROR) Color(0xFFD62828) else p.accent2
    val violetFill: Color get() = Color(0xFFC026D3)
    val greenFill: Color get() = Color(0xFF059669)

    val bloodRed: Color get() = p.accent
    val darkBlood: Color get() = if (mode == ZyThemeMode.HORROR) Color(0xFF8B0000) else p.row
    val deepObsidian: Color get() = p.screen

    /**
     * Tactile Haptic Vibration Feedback for buttons and transitions
     */
    fun vibrate(context: Context, milliseconds: Long = 18) {
        runCatching {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(
                            milliseconds,
                            VibrationEffect.DEFAULT_AMPLITUDE
                        )
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(milliseconds)
                }
            }
        }
    }

    /** Subtle haptic tick for list scrolling or light selections */
    fun subtleTick(context: Context) {
        runCatching {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vibrator != null && vibrator.hasVibrator()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(
                        VibrationEffect.createOneShot(8, 50)
                    )
                }
            }
        }
    }
}

