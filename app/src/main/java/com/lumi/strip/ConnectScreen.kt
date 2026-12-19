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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
    onDone: () -> Unit,
    onClose: () -> Unit,
) {
    var manual by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { vm.startDiscovery() }
    DisposableEffect(Unit) { onDispose { vm.stopDiscovery() } }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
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
                    if (ui.scanning) "Зачекай кілька секунд" else "Нічого не знайдено. Спробуй ще раз або введи адресу вручну.",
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

        Spacer(Modifier.height(12.dp))
        Row {
            GhostButton("Шукати ще раз") { vm.startDiscovery() }
        }

        SectionTitle("Вручну")
        LumiCard {
            Text("IP-адреса стрічки, наприклад 192.168.1.113", color = LMuted, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            LumiTextField(
                value = manual,
                onValueChange = { manual = it },
                accent = accent,
                placeholder = "192.168.1.113",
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
