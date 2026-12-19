package com.lumi.strip

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val LBg = Color(0xFF0E0E10)
val LCard = Color(0xFF17171B)
val LCard2 = Color(0xFF222228)
val LInk = Color(0xFFF2F2F4)
val LMuted = Color(0xFF8E8E98)
val LLine = Color(0xFF2E2E35)
val LWarm = Color(0xFFFFC98A)
val LOk = Color(0xFF6FD08C)
val LBad = Color(0xFFE5645C)
val LOnAccent = Color(0xFF111111)

fun rgbToHsv(c: Rgb): FloatArray {
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV(c.r, c.g, c.b, hsv)
    return hsv
}

/** h: 0..360, s и v: 0..1 */
fun hsvToRgb(h: Float, s: Float, v: Float): Rgb {
    val argb = android.graphics.Color.HSVToColor(floatArrayOf(h.coerceIn(0f, 360f), s.coerceIn(0f, 1f), v.coerceIn(0f, 1f)))
    return Rgb(
        android.graphics.Color.red(argb),
        android.graphics.Color.green(argb),
        android.graphics.Color.blue(argb),
    )
}

fun rgbToColor(c: Rgb): Color = Color(c.r, c.g, c.b)

/** Акцентний колір інтерфейсу залежить від поточного кольору стрічки. */
fun accentOf(c: Rgb): Color {
    val hsv = rgbToHsv(c)
    if (hsv[1] < 0.2f) return LWarm
    val rgb = hsvToRgb(hsv[0], hsv[1].coerceIn(0.35f, 0.7f), 1f)
    return Color(rgb.r, rgb.g, rgb.b)
}

@Composable
fun LumiTheme(accent: Color, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent,
            onPrimary = LOnAccent,
            background = LBg,
            onBackground = LInk,
            surface = LCard,
            onSurface = LInk,
        ),
        content = content,
    )
}
