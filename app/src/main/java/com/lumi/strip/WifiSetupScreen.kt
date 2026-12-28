package com.lumi.strip

import android.content.Intent
import android.os.Build
import android.provider.Settings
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun WifiSetupScreen(ui: UiState, vm: LumiViewModel, accent: Color, onClose: () -> Unit) {
    val s by vm.setup.collectAsStateWithLifecycle()

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        TopBar("Wi-Fi стрічки", onBack = onClose)

        when (s.step) {
            SetupStep.INTRO -> Intro(ui, vm, accent, s)
            SetupStep.JOINING -> Busy(accent, "Шукаю точку стрічки", "Підтвердь під'єднання у вікні Android. Точка то з'являється, то зникає, тому це може тривати до хвилини.")
            SetupStep.LOADING -> Busy(accent, "Читаю налаштування стрічки", "Кілька секунд")
            SetupStep.PICK -> Pick(vm, accent, s)
            SetupStep.SAVING -> Busy(accent, "Записую мережу на стрічку", "«${s.target}»")
            SetupStep.WAITING -> Busy(accent, "Стрічка перезавантажується", "Чекаю, поки вона з'явиться в мережі «${s.target}». Це до півтори хвилини.")
            SetupStep.DONE -> {
                Spacer(Modifier.height(20.dp))
                LumiCard {
                    Title("Готово, стрічка на зв'язку")
                    Hint(
                        if (s.viaInternet) "Вона в мережі «${s.target}», керування працює через інтернет."
                        else "Вона в мережі «${s.target}». Попередні мережі вона теж пам'ятає."
                    )
                    Spacer(Modifier.height(14.dp))
                    PrimaryButton("До керування", accent) { onClose() }
                }
            }
            SetupStep.FAILED -> {
                Spacer(Modifier.height(20.dp))
                LumiCard {
                    Title("Стрічка не вийшла в мережу")
                    Hint(s.error.orEmpty())
                    Spacer(Modifier.height(14.dp))
                    if (Build.VERSION.SDK_INT >= 29) {
                        PrimaryButton("Виправити через точку стрічки", accent) { vm.setupDiagnose() }
                        Hint("Стань поруч зі стрічкою: Lumi спитає в неї, що сталося, і дасть ввести пароль ще раз.")
                        Spacer(Modifier.height(14.dp))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("Перевірити ще раз") { vm.setupCheckAgain() }
                        GhostButton("Назад") { vm.setupReset() }
                    }
                }
            }
        }

        Spacer(Modifier.navigationBarsPadding().height(32.dp))
    }
}

@Composable
private fun Title(t: String) = Text(t, color = LInk, fontSize = 17.sp, fontWeight = FontWeight.Medium)

@Composable
private fun Hint(t: String) = Text(t, color = LMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))

@Composable
private fun ErrorText(t: String?) {
    if (t != null) Text(t, color = LBad, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 12.dp))
}

@Composable
private fun Busy(accent: Color, title: String, hint: String) {
    Spacer(Modifier.height(20.dp))
    LumiCard {
        Title(title)
        Hint(hint)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent, trackColor = LCard2)
    }
}

@Composable
private fun Intro(ui: UiState, vm: LumiViewModel, accent: Color, s: SetupState) {
    val ctx = LocalContext.current
    var pass by remember { mutableStateOf("wled1234") }
    val near = ui.connected && !ui.remote

    if (near) {
        SectionTitle("Стрічка вже поруч")
        LumiCard {
            Hint("Вона на зв'язку, тож мережі можна додавати й видаляти одразу. Так зручно підготувати її до переїзду: назву й пароль введи вручну.")
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Мережі стрічки", accent) { vm.setupDirect() }
        }
    }

    SectionTitle(if (near) "Або через точку стрічки" else "Що зробити")
    LumiCard {
        Hint("1. Увімкни стрічку в розетку й зачекай 20 секунд.\n2. Стань поруч і натисни кнопку нижче.\n3. У вікні Android вибери мережу WLED.\n4. Вибери домашній Wi-Fi і введи його пароль.")
        Spacer(Modifier.height(14.dp))
        if (Build.VERSION.SDK_INT >= 29) {
            Text("Пароль точки стрічки", color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            LumiTextField(pass, { pass = it }, accent, "wled1234", Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Знайти стрічку", accent) { vm.setupViaAp(pass) }
        } else {
            Hint("На цьому телефоні під'єднайся до мережі WLED-AP сам: пароль wled1234. Потім повернись сюди.")
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Відкрити Wi-Fi", accent) { ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        }
        TextButton(onClick = { vm.setupManualAp() }) { Text("Я вже під'єднаний до WLED-AP", color = accent) }
    }
    ErrorText(s.error)
}

@Composable
private fun Pick(vm: LumiViewModel, accent: Color, s: SetupState) {
    var ssid by remember { mutableStateOf(s.target) }
    var pass by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }

    var forget by remember { mutableStateOf<String?>(null) }

    if (s.reason != null) {
        Spacer(Modifier.height(20.dp))
        LumiCard {
            Title("Чому не вийшло")
            Hint(s.reason)
        }
    }

    if (s.saved.isNotEmpty()) {
        SectionTitle("Стрічка пам'ятає")
        LumiCard {
            s.saved.forEach { n ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(n, color = LInk, fontSize = 16.sp)
                        if (n == s.current) Text("зараз у цій мережі", color = LMuted, fontSize = 13.sp)
                    }
                    // Поки пошук не закінчився, ще не знаємо, в якій мережі стрічка зараз
                    if (s.saved.size > 1 && n != s.current && !s.searching && !s.deleting) {
                        TextButton(onClick = { forget = n }) { Text("Видалити", color = LBad) }
                    }
                }
            }
            when {
                s.deleting -> Hint("Видаляю…")
                s.saved.size == 1 -> Hint("Єдину мережу видалити не можна: спершу додай іншу.")
            }
        }
    }
    forget?.let { n ->
        AlertDialog(
            onDismissRequest = { forget = null },
            containerColor = LCard,
            title = { Text("Видалити «$n»?", color = LInk) },
            text = {
                Text(
                    "Стрічка забуде цю мережу та її пароль." +
                        if (s.current == null) " Якщо вона зараз саме в ній, після перезапуску зв'язок зникне." else "",
                    color = LMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = { forget = null; vm.setupDelete(n) }) { Text("Так, видалити", color = LBad) }
            },
            dismissButton = { TextButton(onClick = { forget = null }) { Text("Скасувати", color = LMuted) } },
        )
    }

    SectionTitle(if (s.searching) "Шукаю мережі…" else "Мережі, які чує стрічка")
    if (s.networks.isEmpty()) {
        LumiCard {
            Hint(if (s.searching) "Кілька секунд" else "Стрічка нічого не почула. Можна ввести назву вручну.")
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.networks.take(12).forEach { n ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (n.ssid == ssid) LCard2 else LCard)
                        .clickable { ssid = n.ssid }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(n.ssid, color = if (n.ssid == ssid) accent else LInk, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        val known = if (n.ssid in s.saved) " · стрічка вже знає" else ""
                        Text(signal(n.rssi) + known, color = LMuted, fontSize = 13.sp)
                    }
                    Text("›", color = LMuted, fontSize = 22.sp)
                }
            }
        }
    }
    Text(
        "Тут лише мережі 2.4 ГГц: 5 ГГц контролер не підтримує.",
        color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 10.dp),
    )
    if (!s.searching) TextButton(onClick = { vm.setupRescan() }) { Text("Шукати ще раз", color = accent) }

    SectionTitle("Мережа і пароль")
    LumiCard {
        LumiTextField(ssid, { ssid = it }, accent, "Назва мережі", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        LumiTextField(
            pass, { pass = it }, accent, "Пароль", Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        )
        TextButton(onClick = { show = !show }) { Text(if (show) "Сховати пароль" else "Показати пароль", color = accent) }
        PrimaryButton("Під'єднати", accent, enabled = ssid.isNotEmpty()) { vm.setupSave(ssid, pass) }
    }
    ErrorText(s.error)
}

private fun signal(rssi: Int) = when {
    rssi >= -60 -> "сильний сигнал"
    rssi >= -72 -> "добрий сигнал"
    rssi >= -82 -> "слабкий сигнал"
    else -> "дуже слабкий сигнал"
}
