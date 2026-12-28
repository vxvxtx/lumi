package com.lumi.strip

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val MIN_V = 0.2f

/**
 * Вікно з колірним колом. Відтінок = кут, насиченість = відстань від центру,
 * окремий повзунок задає яскравість самого кольору. Колір одразу йде на стрічку.
 */
@Composable
fun ColorWheelSheet(
    initial: Rgb,
    accent: Color,
    onLive: (Rgb, Boolean) -> Unit,
    onDone: (Rgb) -> Unit,
    onCancel: () -> Unit,
) {
    val hsv0 = remember { rgbToHsv(initial) }
    var hue by remember { mutableFloatStateOf(hsv0[0]) }
    var sat by remember { mutableFloatStateOf(hsv0[1]) }
    var v by remember { mutableFloatStateOf(hsv0[2].coerceAtLeast(MIN_V)) }
    val rgb = hsvToRgb(hue, sat, v)

    // Діалог, а не нижня панель: панель з'їжджала вниз разом із пальцем
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(24.dp))
                .background(LCard)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Обери колір", color = LInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Box(Modifier.size(24.dp).clip(CircleShape).background(rgbToColor(rgb)))
                Text(
                    "  #%02X%02X%02X".format(rgb.r, rgb.g, rgb.b),
                    color = LMuted,
                    fontSize = 13.sp,
                )
            }
            Spacer(Modifier.height(16.dp))

            val hueColors = remember {
                listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f).map { rgbToColor(hsvToRgb(it, 1f, 1f)) }
            }
            Canvas(
                Modifier
                    .size(260.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val radius = size.width / 2f
                            val c = Offset(radius, radius)
                            fun upd(p: Offset) {
                                val dx = p.x - c.x
                                val dy = p.y - c.y
                                hue = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 360.0) % 360.0).toFloat()
                                sat = min(1f, sqrt(dx * dx + dy * dy) / radius)
                                onLive(hsvToRgb(hue, sat, v), false)
                            }
                            val down = awaitFirstDown()
                            upd(down.position)
                            down.consume()
                            do {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach {
                                    if (it.pressed) {
                                        upd(it.position)
                                        it.consume()
                                    }
                                }
                            } while (ev.changes.any { it.pressed })
                            onLive(hsvToRgb(hue, sat, v), true)
                        }
                    },
            ) {
                val r = size.minDimension / 2f
                val center = Offset(r, r)
                drawCircle(brush = Brush.sweepGradient(hueColors, center), radius = r, center = center)
                drawCircle(
                    brush = Brush.radialGradient(listOf(Color.White, Color.Transparent), center = center, radius = r),
                    radius = r,
                    center = center,
                )
                drawCircle(color = Color.Black.copy(alpha = 1f - v), radius = r, center = center)
                val a = Math.toRadians(hue.toDouble())
                val p = Offset(center.x + (cos(a) * sat * r).toFloat(), center.y + (sin(a) * sat * r).toFloat())
                drawCircle(color = Color.Black.copy(alpha = 0.45f), radius = 15.dp.toPx(), center = p, style = Stroke(1.dp.toPx()))
                drawCircle(color = Color.White, radius = 13.dp.toPx(), center = p, style = Stroke(3.dp.toPx()))
            }

            Spacer(Modifier.height(18.dp))
            Text("Яскравість кольору", color = LMuted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
            GradientSlider(
                value = (v - MIN_V) / (1f - MIN_V),
                brush = Brush.horizontalGradient(listOf(Color(0xFF1A1A1E), rgbToColor(hsvToRgb(hue, sat, 1f)))),
                thumbColor = rgbToColor(rgb),
                onChange = {
                    v = MIN_V + it * (1f - MIN_V)
                    onLive(hsvToRgb(hue, sat, v), false)
                },
                onDone = { onLive(hsvToRgb(hue, sat, v), true) },
            )

            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text("Скасувати", color = LInk)
                }
                Box(Modifier.weight(1f)) {
                    PrimaryButton("Готово", accent) { onDone(rgb) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
