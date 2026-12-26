package com.lumi.strip

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ConnectScreen(
    ui: UiState,
    vm: LumiViewModel,
    accent: Color,
    canClose: Boolean,
    onSetup: () -> Unit,
    onDone: () -> Unit,
    onClose: () -> Unit,
) {
    var manual by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeBad by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.startDiscovery() }
    DisposableEffect(Unit) { onDispose { vm.stopDiscovery() } }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        TopBar(
            title = "Підключення",
            subtitle = "Телефон і стрічка мають бути в одній Wi-Fi мережі",
            onBack = if (canClose) onClose else null,
        )

        SectionTitle(if (ui.scanning) "Шукаю стрічку…" else "Знайдені пристрої")
        if (ui.found.isEmpty()) {
            LumiCard {
                Text(
                    when {
                        ui.scanning -> "Зачекай кілька секунд"
                        ui.noWifi -> "Телефон не під'єднаний до Wi-Fi. Увімкни Wi-Fi і спробуй ще раз."
                        else -> "Нічого не знайдено. Якщо стрічка в новому місці, спершу під'єднай її до Wi-Fi кнопкою нижче."
                    },
                    color = LMuted,
                    fontSize = 14.sp,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.found.forEach { f ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(LCard)
                            .clickable(enabled = !ui.connecting) { vm.connect(f.host, onDone) }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name.ifBlank { "WLED" }, color = LInk, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                            Text(f.host, color = LMuted, fontSize = 13.sp)
                        }
                        Text("›", color = LMuted, fontSize = 22.sp)
                    }
                }
            }
        }

        val scan = ui.scan
        if (ui.scanning && scan != null && scan.total > 0) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { scan.done.toFloat() / scan.total },
                modifier = Modifier.fillMaxWidth(),
                color = accent,
                trackColor = LCard2,
            )
            Text(
                "Перевірено ${scan.done} із ${scan.total} адрес",
                color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            )
        }
        if (!ui.scanning && scan?.partial == true && ui.found.isEmpty()) {
            Text(
                "Ця мережа більша за звичайну домашню, тому перевірено лише сусідні адреси. Якщо стрічки немає у списку, введи її адресу вручну.",
                color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 8.dp),
            )
        }

        Spacer(Modifier.height(12.dp))
        Row {
            if (ui.scanning) GhostButton("Зупинити пошук") { vm.stopDiscovery() }
            else GhostButton("Шукати ще раз") { vm.startDiscovery() }
        }

        SectionTitle("Стрічка в новому місці")
        LumiCard {
            Text(
                "Якщо стрічка ще не знає цього Wi-Fi, Lumi під'єднає її до мережі за хвилину.",
                color = LMuted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Під'єднати стрічку до Wi-Fi", accent) { onSetup() }
        }

        SectionTitle("Код доступу")
        LumiCard {
            Text(
                "Якщо на іншому телефоні Lumi вже налаштована, встав код звідти (Налаштування → Поділитися доступом).",
                color = LMuted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(8.dp))
            LumiTextField(code, { code = it; codeBad = false }, accent, "lumi1.…", Modifier.fillMaxWidth())
            if (codeBad) {
                Text("Код не розпізнано. Скопіюй його повністю.", color = LBad, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Застосувати код", accent, enabled = code.isNotBlank()) {
                if (vm.acceptShareCode(code)) onDone() else codeBad = true
            }
        }

        SectionTitle("Вручну")
        LumiCard {
            Text("IP-адреса стрічки, наприклад 192.168.1.50", color = LMuted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            LumiTextField(
                value = manual,
                onValueChange = { manual = it },
                accent = accent,
                placeholder = "192.168.1.50",
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Spacer(Modifier.height(12.dp))
            PrimaryButton(
                text = if (ui.connecting) "Підключаюсь…" else "Підключитись",
                accent = accent,
                enabled = manual.isNotBlank() && !ui.connecting,
            ) { vm.connect(manual, onDone) }
        }

        val err = ui.error
        if (err != null) {
            Text(err, color = LBad, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp, start = 4.dp))
        }

        Spacer(Modifier.height(32.dp).navigationBarsPadding())
    }
}
