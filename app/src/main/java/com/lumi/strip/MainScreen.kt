package com.lumi.strip

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val DOUBLE_TAP_MS = 400L

private val defaultSwatches = listOf(
    Rgb(255, 147, 41),   // тепле світло
    Rgb(255, 197, 143),  // м'яке
    Rgb(255, 255, 255),  // біле
    Rgb(255, 105, 180),  // рожевий
    Rgb(255, 40, 40),    // червоний
    Rgb(255, 120, 0),    // оранжевий
    Rgb(60, 220, 90),    // зелений
    Rgb(0, 220, 220),    // бірюзовий
    Rgb(40, 90, 255),    // синій
    Rgb(150, 70, 255),   // фіолетовий
)

@Composable
fun MainScreen(
    ui: UiState,
    vm: LumiViewModel,
    accent: Color,
    onSettings: () -> Unit,
    onConnect: () -> Unit,
    onSetup: () -> Unit,
) {
    val st = ui.state
    var showFx by remember { mutableStateOf(false) }
    var showPal by remember { mutableStateOf(false) }
    var swatches by remember { mutableStateOf(vm.loadSwatches(defaultSwatches)) }
    var editSwatch by remember { mutableStateOf(-1) }
    var lastTap by remember { mutableStateOf(-1 to 0L) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        // Шапка
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lumi", color = LInk, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (ui.connected) LOk else if (ui.offline) LBad else LMuted)
                    )
                    Text(
                        text = "  " + when {
                            ui.deviceName.isNotBlank() -> ui.deviceName
                            ui.host.isNotBlank() -> ui.host
                            else -> "не підключено"
                        } + when {
                            ui.remote && ui.connected -> " · віддалено"
                            ui.remote && ui.stripOnline == false -> " · стрічка офлайн"
                            ui.offline -> " · немає зв'язку"
                            !ui.connected -> " · з'єднуюсь…"
                            else -> ""
                        },
                        color = LMuted,
                        fontSize = 13.sp,
                    )
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Налаштування", tint = LMuted)
            }
        }

        // Банер оновлення
        val upd = ui.update
        if (upd != null) {
            Spacer(Modifier.height(16.dp))
            LumiCard {
                Text("Доступне оновлення ${upd.version}", color = LInk, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                if (upd.notes.isNotBlank()) {
                    Text(upd.notes.take(160), color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
                Spacer(Modifier.height(12.dp))
                if (ui.downloadProgress >= 0f) {
                    LinearProgressIndicator(
                        progress = { ui.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = accent,
                        trackColor = LCard2,
                    )
                } else {
                    PrimaryButton("Оновити", accent) { vm.downloadAndInstall() }
                }
            }
        }

        // Немає зв'язку
        if (ui.offline) {
            val stripGone = ui.remote && ui.stripOnline == false
            Spacer(Modifier.height(16.dp))
            LumiCard {
                Text(
                    if (stripGone) "Стрічка офлайн" else "Немає зв'язку зі стрічкою",
                    color = LInk, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                )
                Text(
                    when {
                        stripGone -> "Інтернет на телефоні є, а стрічка не на зв'язку. Перевір, чи вона увімкнена і чи працює Wi-Fi там, де вона стоїть."
                        ui.remote -> "Керування через інтернет зараз недоступне: ${ui.mqttStatus}."
                        else -> "Перевір, що стрічка увімкнена, а телефон у тій самій Wi-Fi мережі."
                    },
                    color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Повторити", accent) { vm.reconnect() }
                    GhostButton(if (stripGone) "Wi-Fi стрічки" else "Знайти стрічку") { if (stripGone) onSetup() else onConnect() }
                }
            }
        }

        // Живлення
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
            PowerButton(on = st.on && !ui.offline, accent = accent) { vm.togglePower() }
        }
        Text(
            text = if (ui.offline) "Немає зв'язку" else if (st.on) "Увімкнено" else "Вимкнено",
            color = LMuted,
            fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )

        val note = ui.notice
        if (note != null) {
            Text(
                note,
                color = LInk,
                fontSize = 13.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LCard2)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }

        // Яскравість
        SectionTitle("Яскравість")
        LumiCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Рівень", color = LMuted, fontSize = 13.sp)
                Text("${st.bri * 100 / 255}%", color = LInk, fontSize = 13.sp)
            }
            Spacer(Modifier.height(6.dp))
            GradientSlider(
                value = st.bri / 255f,
                brush = Brush.horizontalGradient(listOf(Color(0xFF2A2A30), accent)),
                thumbColor = accent,
                onChange = { vm.setBrightness((it * 255).toInt().coerceAtLeast(1)) },
                onDone = { vm.commitBrightness() },
            )
        }

        // Кольори
        SectionTitle("Колір")
        LumiCard {
            val hsv0 = remember(st.color) { rgbToHsv(st.color) }
            var hue by remember { mutableFloatStateOf(hsv0[0] / 360f) }
            var sat by remember { mutableFloatStateOf(hsv0[1]) }
            LaunchedEffect(st.color) {
                if (hsvToRgb(hue * 360f, sat, 1f) != st.color) {
                    val h = rgbToHsv(st.color)
                    if (h[1] > 0.02f) hue = h[0] / 360f
                    sat = h[1]
                }
            }

            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                swatches.forEachIndexed { i, c ->
                    val selected = st.fx == 0 && c == st.color
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(rgbToColor(c))
                            .border(if (selected) 3.dp else 1.dp, if (selected) LInk else LLine, CircleShape)
                            .semantics { contentDescription = "Колір #%02X%02X%02X".format(c.r, c.g, c.b) }
                            .clickable {
                                // Колір вмикаємо одразу, а не чекаємо, чи буде другий дотик
                                val now = SystemClock.uptimeMillis()
                                if (lastTap.first == i && now - lastTap.second < DOUBLE_TAP_MS) {
                                    lastTap = -1 to 0L
                                    editSwatch = i
                                } else {
                                    lastTap = i to now
                                    vm.setColor(c)
                                }
                            }
                    )
                }
            }
            Text(
                "Торкнись двічі, щоб змінити колір у колі",
                color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
            )
            Spacer(Modifier.height(14.dp))
            Text("Відтінок", color = LMuted, fontSize = 13.sp)
            GradientSlider(
                value = hue,
                brush = Brush.horizontalGradient(
                    listOf(
                        Color(0xFFFF0000), Color(0xFFFFFF00), Color(0xFF00FF00),
                        Color(0xFF00FFFF), Color(0xFF0000FF), Color(0xFFFF00FF), Color(0xFFFF0000),
                    )
                ),
                thumbColor = rgbToColor(hsvToRgb(hue * 360f, sat.coerceAtLeast(0.5f), 1f)),
                onChange = {
                    hue = it
                    if (sat < 0.05f) sat = 1f
                    vm.setColor(hsvToRgb(hue * 360f, sat, 1f), final = false)
                },
                onDone = { vm.setColor(hsvToRgb(hue * 360f, sat, 1f), final = true) },
            )
            Spacer(Modifier.height(4.dp))
            Text("Насиченість", color = LMuted, fontSize = 13.sp)
            GradientSlider(
                value = sat,
                brush = Brush.horizontalGradient(
                    listOf(Color.White, rgbToColor(hsvToRgb(hue * 360f, 1f, 1f)))
                ),
                thumbColor = rgbToColor(hsvToRgb(hue * 360f, sat, 1f)),
                onChange = {
                    sat = it
                    vm.setColor(hsvToRgb(hue * 360f, sat, 1f), final = false)
                },
                onDone = { vm.setColor(hsvToRgb(hue * 360f, sat, 1f), final = true) },
            )
        }

        // Ефекти
        SectionTitle("Ефекти")
        LumiCard {
            val fxName = ui.effects.firstOrNull { it.id == st.fx }?.name ?: if (st.fx == 0) "Solid" else "Ефект ${st.fx}"
            val palName = ui.palettes.firstOrNull { it.id == st.pal }?.name ?: "Default"
            SettingRow("Ефект", fxName, onClick = { if (ui.effects.isNotEmpty()) showFx = true })
            SettingRow("Палітра", palName, onClick = { if (ui.palettes.isNotEmpty()) showPal = true })
            if (st.fx != 0) {
                Spacer(Modifier.height(8.dp))
                LabeledSlider(
                    label = "Швидкість",
                    valueText = "${st.speed * 100 / 255}%",
                    value = st.speed.toFloat(),
                    range = 0f..255f,
                    accent = accent,
                    onChange = { vm.setSpeed(it.toInt()) },
                    onDone = { vm.commitSpeed() },
                )
                LabeledSlider(
                    label = "Інтенсивність",
                    valueText = "${st.intensity * 100 / 255}%",
                    value = st.intensity.toFloat(),
                    range = 0f..255f,
                    accent = accent,
                    onChange = { vm.setIntensity(it.toInt()) },
                    onDone = { vm.commitIntensity() },
                )
            }
        }

        // Пресети
        if (ui.presets.isNotEmpty()) {
            SectionTitle("Пресети")
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ui.presets.forEach { p ->
                    Chip(p.name, selected = false, accent = accent) { vm.applyPreset(p.id) }
                }
            }
        }

        // Таймер
        SectionTitle("Таймер сну")
        LumiCard {
            if (ui.timerEndsAt > 0L && st.nlOn) {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(ui.timerEndsAt) {
                    while (true) {
                        now = System.currentTimeMillis()
                        delay(1000)
                    }
                }
                val left = (ui.timerEndsAt - now) / 1000
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(fmtDuration(left), color = LInk, fontSize = 34.sp, fontWeight = FontWeight.Light)
                        Text("до вимкнення", color = LMuted, fontSize = 12.sp)
                    }
                    TextButton(onClick = { vm.cancelTimer() }) {
                        Text("Скасувати", color = accent)
                    }
                }
            } else {
                Text("Стрічка плавно згасне й вимкнеться", color = LMuted, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60, 120).forEach { m ->
                        Chip(if (m < 60) "$m хв" else "${m / 60} год", selected = false, accent = accent) {
                            vm.startTimer(m)
                        }
                    }
                }
            }
        }

        Spacer(Modifier.navigationBarsPadding().height(32.dp))
    }

    if (editSwatch in swatches.indices) {
        val idx = editSwatch
        ColorWheelSheet(
            initial = swatches[idx],
            accent = accent,
            onLive = { c, final -> vm.setColor(c, final) },
            onDone = { c ->
                swatches = swatches.toMutableList().also { it[idx] = c }
                vm.saveSwatches(swatches)
                editSwatch = -1
            },
            onCancel = {
                vm.setColor(swatches[idx])
                editSwatch = -1
            },
        )
    }

    if (showFx) {
        PickerSheet("Ефекти", ui.effects, st.fx, accent, onPick = { vm.setEffect(it); showFx = false }) { showFx = false }
    }
    if (showPal) {
        PickerSheet("Палітри", ui.palettes, st.pal, accent, onPick = { vm.setPalette(it); showPal = false }) { showPal = false }
    }
}

@Composable
fun PickerSheet(
    title: String,
    items: List<Named>,
    selected: Int,
    accent: Color,
    onPick: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(items, query) {
        if (query.isBlank()) items else items.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    // Діалог замість нижньої панелі: панель перехоплювала жести прокручування списку
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(24.dp))
                .background(LCard)
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Text(title, color = LInk, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            LumiTextField(
                value = query,
                onValueChange = { query = it },
                accent = accent,
                placeholder = "Пошук",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f)) {
                items(filtered, key = { it.id }) { n ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPick(n.id) }
                            .padding(vertical = 13.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            n.name,
                            color = if (n.id == selected) accent else LInk,
                            fontSize = 15.sp,
                            fontWeight = if (n.id == selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}
