package com.lumi.strip

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
fun LumiCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(LCard)
            .padding(18.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text = text.uppercase(),
        color = LMuted,
        fontSize = 11.sp,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp, top = 20.dp),
    )
}

@Composable
fun TopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад", tint = LInk)
            }
        }
        Column(Modifier.weight(1f).padding(start = if (onBack == null) 20.dp else 4.dp)) {
            Text(title, color = LInk, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, color = LMuted, fontSize = 13.sp)
        }
        trailing()
    }
}

@Composable
fun Chip(text: String, selected: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accent else LCard2)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text, color = if (selected) LOnAccent else LInk, fontSize = 14.sp)
    }
}

@Composable
fun PrimaryButton(text: String, accent: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = accent,
            contentColor = LOnAccent,
            disabledContainerColor = LCard2,
            disabledContentColor = LMuted,
        ),
    ) { Text(text, fontWeight = FontWeight.Medium) }
}

@Composable
fun GhostButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = LCard2, contentColor = LInk),
    ) { Text(text) }
}

@Composable
fun lumiFieldColors(accent: Color) = TextFieldDefaults.colors(
    focusedContainerColor = LCard2,
    unfocusedContainerColor = LCard2,
    focusedIndicatorColor = Color.Transparent,
    unfocusedIndicatorColor = Color.Transparent,
    cursorColor = accent,
    focusedTextColor = LInk,
    unfocusedTextColor = LInk,
    focusedPlaceholderColor = LMuted,
    unfocusedPlaceholderColor = LMuted,
)

@Composable
fun LumiTextField(
    value: String,
    onValueChange: (String) -> Unit,
    accent: Color,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = lumiFieldColors(accent),
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        modifier = modifier,
    )
}

@Composable
fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = LMuted, fontSize = 13.sp)
            Text(valueText, color = LInk, fontSize = 13.sp)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onDone,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = LCard2,
            ),
        )
    }
}

/** Слайдер із градієнтною доріжкою, значення 0..1. */
@Composable
fun GradientSlider(
    value: Float,
    brush: Brush,
    thumbColor: Color,
    modifier: Modifier = Modifier,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
) {
    val thumb = 28.dp
    val density = LocalDensity.current
    val thumbPx = with(density) { thumb.toPx() }
    var widthPx by remember { mutableFloatStateOf(1f) }
    val change by rememberUpdatedState(onChange)
    val done by rememberUpdatedState(onDone)
    val usable = (widthPx - thumbPx).coerceAtLeast(1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(36.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { o ->
                    change(((o.x - thumbPx / 2) / (size.width - thumbPx).coerceAtLeast(1f)).coerceIn(0f, 1f))
                    done()
                })
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        change(((o.x - thumbPx / 2) / (size.width - thumbPx).coerceAtLeast(1f)).coerceIn(0f, 1f))
                    },
                    onDragEnd = { done() },
                    onDragCancel = { done() },
                ) { pointerChange, _ ->
                    pointerChange.consume()
                    change(((pointerChange.position.x - thumbPx / 2) / (size.width - thumbPx).coerceAtLeast(1f)).coerceIn(0f, 1f))
                }
            },
    ) {
        Box(
            Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(brush)
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset((value.coerceIn(0f, 1f) * usable).roundToInt(), 0) }
                .size(thumb)
                .clip(CircleShape)
                .background(thumbColor)
                .border(3.dp, LBg, CircleShape)
        )
    }
}

@Composable
fun PowerButton(on: Boolean, accent: Color, onClick: () -> Unit) {
    val boxSize = 210.dp
    val btn = 116.dp
    Box(
        modifier = Modifier.size(boxSize),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(boxSize)) {
            val c = Offset(size.width / 2, size.height / 2)
            if (on) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.38f), Color.Transparent),
                        center = c,
                        radius = size.minDimension / 2,
                    ),
                    radius = size.minDimension / 2,
                    center = c,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(btn)
                .clip(CircleShape)
                .background(if (on) accent else LCard2)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            val iconColor = if (on) LOnAccent else LMuted
            Canvas(Modifier.size(44.dp)) {
                val stroke = 4.dp.toPx()
                val pad = stroke / 2
                drawArc(
                    color = iconColor,
                    startAngle = -55f,
                    sweepAngle = 290f,
                    useCenter = false,
                    topLeft = Offset(pad, pad + 3.dp.toPx()),
                    size = Size(size.width - stroke, size.height - stroke - 3.dp.toPx()),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                drawLine(
                    color = iconColor,
                    start = Offset(size.width / 2, pad),
                    end = Offset(size.width / 2, size.height * 0.5f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

fun fmtDuration(totalSec: Long): String {
    val s = totalSec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@Composable
fun SettingRow(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = LInk, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = LMuted, fontSize = 12.sp)
        }
        if (onClick != null) Text("›", color = LMuted, fontSize = 22.sp)
    }
}

@Composable
fun HSpace(w: Int) = Spacer(Modifier.width(w.dp))

@Composable
fun SwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean, accent: Color, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = LInk, fontSize = 15.sp)
            Text(subtitle, color = LMuted, fontSize = 12.sp)
        }
        androidx.compose.material3.Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                checkedTrackColor = accent,
                checkedThumbColor = LBg,
                uncheckedTrackColor = LCard2,
                uncheckedThumbColor = LMuted,
                uncheckedBorderColor = LLine,
            ),
        )
    }
}
