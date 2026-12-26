package com.lumi.strip

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(
    ui: UiState,
    vm: LumiViewModel,
    accent: Color,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onSetup: () -> Unit,
    onWeb: (path: String, title: String) -> Unit,
) {
    val ctx = LocalContext.current
    var confirmReboot by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    var pinDialog by remember { mutableStateOf(false) }
    var tokenDialog by remember { mutableStateOf(false) }
    var repoText by remember(ui.repo) { mutableStateOf(ui.repo) }
    val initCfg = remember { vm.mqttCfg() }
    var mHost by remember { mutableStateOf(initCfg.host) }
    var mPort by remember { mutableStateOf(initCfg.port.toString()) }
    var mUser by remember { mutableStateOf(initCfg.user) }
    var mPass by remember { mutableStateOf(initCfg.pass) }
    var mTopic by remember { mutableStateOf(initCfg.topic) }
    var mTls by remember { mutableStateOf(initCfg.tls) }
    var shareDialog by remember { mutableStateOf(false) }
    // Неправильний порт лишається неправильним, а не тихо стає 1883
    fun currentCfg() = MqttCfg(mHost.trim(), mPort.toIntOrNull() ?: 0, mUser.trim(), mPass, mTopic.trim().trim('/'), mTls)

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        TopBar("Налаштування", onBack = onBack)

        SectionTitle("Стрічка")
        LumiCard {
            SettingRow("Назва кімнати", ui.info?.name ?: ui.deviceName.ifBlank { "—" }, onClick = { renameDialog = true })
            SettingRow("Адреса", ui.host.ifBlank { "—" })
            SettingRow("Прошивка WLED", ui.info?.version ?: "—")
            SettingRow("Світлодіодів", ui.info?.ledCount?.toString() ?: "—")
            SettingRow("Wi-Fi стрічки", "Під'єднати до нової мережі, попередню вона пам'ятатиме", onClick = onSetup)
            SwitchRow(
                title = "Не світити після подачі живлення",
                subtitle = when {
                    ui.bootBusy -> "Записую на стрічку…"
                    ui.bootOff == null -> "Видно, коли телефон і стрічка в одній Wi-Fi мережі"
                    ui.bootOff -> "Стрічка чекає, поки її увімкнуть у додатку"
                    else -> "Зараз вмикається сама, щойно з'являється живлення"
                },
                checked = ui.bootOff == true,
                enabled = ui.bootOff != null && !ui.bootBusy && !ui.remote,
                accent = accent,
            ) { vm.setBootOff(it) }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Змінити пристрій") { onConnect() }
                GhostButton("Перезавантажити") { confirmReboot = true }
            }
        }

        SectionTitle("Захист")
        LumiCard {
            SwitchRow("PIN-код на вхід", "Запитує код після виходу з додатка", ui.hasPin, true, accent) { on ->
                if (on) pinDialog = true else vm.setPin(null)
            }
            SettingRow(
                "Токен GitHub",
                if (ui.hasToken) "Збережено на цьому телефоні" else "Для оновлень із приватного репозиторію",
                onClick = { tokenDialog = true },
            )
        }

        SectionTitle("Віддалений доступ")
        LumiCard {
            Text(
                if (ui.remote) "Зараз: через інтернет (${ui.mqttStatus})" else "Зараз: напряму по Wi-Fi",
                color = LInk, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp),
            )
            Text(
                "Керуй стрічкою з мобільного інтернету через MQTT-брокер. Налаштування вводиш один раз, поки ти в домашній мережі. Порт вказуй звичайний (1883): він потрібен стрічці, бо шифрувати вона не вміє.",
                color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 10.dp),
            )
            LumiTextField(mHost, { mHost = it }, accent, "Брокер, наприклад mqtt.flespi.io", Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LumiTextField(
                    mPort, { mPort = it.filter { c -> c.isDigit() }.take(5) }, accent, "Порт", Modifier.weight(0.4f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                LumiTextField(mTopic, { mTopic = it }, accent, "Топік", Modifier.weight(0.6f))
            }
            Spacer(Modifier.height(8.dp))
            LumiTextField(mUser, { mUser = it }, accent, "Користувач або токен", Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            LumiTextField(
                mPass, { mPass = it }, accent, "Пароль (якщо є)", Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(),
            )
            SwitchRow(
                "Шифрувати з'єднання телефона", "TLS, порт $MQTT_TLS_PORT", mTls, true, accent,
            ) { mTls = it }
            val problem = if (mHost.isBlank()) null else currentCfg().problem()
            if (problem != null) {
                Text(problem, color = LBad, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Зберегти") { vm.saveMqtt(currentCfg()) }
                PrimaryButton(
                    if (ui.mqttBusy) "Записую…" else "Записати на стрічку", accent,
                    enabled = !ui.mqttBusy && currentCfg().problem() == null,
                ) { vm.pushMqttToStrip(currentCfg()) }
            }
            if (ui.mqttInfo.isNotBlank()) {
                Text(ui.mqttInfo, color = LMuted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, top = 10.dp))
            }
            if (ui.remoteReady) {
                Spacer(Modifier.height(4.dp))
                SettingRow("Поділитися доступом", "Код для Lumi на іншому телефоні", onClick = { shareDialog = true })
            }
        }

        SectionTitle("Оновлення")
        LumiCard {
            SettingRow("Версія", BuildConfig.VERSION_NAME)
            if (ui.updateStatus.isNotBlank()) {
                Text(ui.updateStatus, color = LMuted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
            }
            if (ui.downloadProgress >= 0f) {
                LinearProgressIndicator(
                    progress = { ui.downloadProgress },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    color = accent,
                    trackColor = LCard2,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton(if (ui.updateChecking) "Перевіряю…" else "Перевірити") { vm.checkUpdate(manual = true) }
                val upd = ui.update
                if (upd != null) {
                    PrimaryButton("Оновити до ${upd.version}", accent, enabled = ui.downloadProgress < 0f) {
                        vm.downloadAndInstall()
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Репозиторій GitHub", color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumiTextField(
                    value = repoText,
                    onValueChange = { repoText = it },
                    accent = accent,
                    placeholder = "користувач/репозиторій",
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.setRepo(repoText) }) { Text("OK", color = accent) }
            }
        }

        SectionTitle("Веб-панель WLED")
        LumiCard {
            SettingRow("Головна панель", "Усі можливості WLED", onClick = { onWeb("/", "Веб-панель") })
            SettingRow("Wi-Fi", "Мережа, пароль, точка доступу", onClick = { onWeb("/settings/wifi", "Wi-Fi") })
            SettingRow("Світлодіоди", "Кількість, GPIO, ліміт струму", onClick = { onWeb("/settings/leds", "Світлодіоди") })
            SettingRow("Час і таймери", "Годинник, розклад, будильники", onClick = { onWeb("/settings/time", "Час і таймери") })
            SettingRow("Відкрити у браузері", ui.host.ifBlank { "" }, onClick = {
                if (ui.host.isNotBlank()) {
                    val i = Intent(Intent.ACTION_VIEW, Uri.parse("http://${ui.host}"))
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(i)
                }
            })
        }

        Spacer(Modifier.height(32.dp).navigationBarsPadding())
    }

    if (shareDialog) {
        AlertDialog(
            onDismissRequest = { shareDialog = false },
            containerColor = LCard,
            title = { Text("Поділитися доступом", color = LInk) },
            text = {
                Text(
                    "Хто має цей код, той керує стрічкою. Надсилай його лише тій людині, якій довіряєш, і видали повідомлення після налаштування.",
                    color = LMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    shareDialog = false
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.shareCode())
                    ctx.startActivity(Intent.createChooser(i, "Код доступу Lumi"))
                }) { Text("Надіслати", color = accent) }
            },
            dismissButton = {
                TextButton(onClick = { shareDialog = false }) { Text("Скасувати", color = LMuted) }
            },
        )
    }

    if (confirmReboot) {
        AlertDialog(
            onDismissRequest = { confirmReboot = false },
            containerColor = LCard,
            title = { Text("Перезавантажити стрічку?", color = LInk) },
            text = { Text("Контролер перезапуститься, це займе кілька секунд.", color = LMuted) },
            confirmButton = {
                TextButton(onClick = { vm.reboot(); confirmReboot = false }) { Text("Так", color = accent) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReboot = false }) { Text("Скасувати", color = LMuted) }
            },
        )
    }

    if (renameDialog) {
        var name by remember { mutableStateOf(ui.deviceName) }
        AlertDialog(
            onDismissRequest = { renameDialog = false },
            containerColor = LCard,
            title = { Text("Назва кімнати", color = LInk) },
            text = {
                Column {
                    Text("Наприклад: Спальня. Назва зберігається на самій стрічці, тож її побачать усі телефони.", color = LMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    LumiTextField(name, { name = it }, accent, "Спальня", Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.rename(name); renameDialog = false }) { Text("Зберегти", color = accent) }
            },
            dismissButton = {
                TextButton(onClick = { renameDialog = false }) { Text("Скасувати", color = LMuted) }
            },
        )
    }

    if (pinDialog) {
        var pin by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pinDialog = false },
            containerColor = LCard,
            title = { Text("Новий PIN-код", color = LInk) },
            text = {
                Column {
                    Text("4–6 цифр.", color = LMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    LumiTextField(
                        value = pin,
                        onValueChange = { s -> pin = s.filter { it.isDigit() }.take(6) },
                        accent = accent,
                        placeholder = "••••",
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (pin.length >= 4) {
                        vm.setPin(pin)
                        pinDialog = false
                    }
                }) { Text("Зберегти", color = if (pin.length >= 4) accent else LMuted) }
            },
            dismissButton = {
                TextButton(onClick = { pinDialog = false }) { Text("Скасувати", color = LMuted) }
            },
        )
    }

    if (tokenDialog) {
        var token by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { tokenDialog = false },
            containerColor = LCard,
            title = { Text("Токен GitHub", color = LInk) },
            text = {
                Column {
                    Text(
                        "Fine-grained токен із доступом лише до цього репозиторію (Contents: read). Зберігається тільки на цьому телефоні.",
                        color = LMuted, fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    LumiTextField(
                        value = token,
                        onValueChange = { token = it.trim() },
                        accent = accent,
                        placeholder = if (ui.hasToken) "збережено, введи новий для заміни" else "github_pat_…",
                        modifier = Modifier.fillMaxWidth(),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (token.isNotBlank()) vm.setToken(token)
                    tokenDialog = false
                }) { Text("Зберегти", color = accent) }
            },
            dismissButton = {
                Row {
                    if (ui.hasToken) {
                        TextButton(onClick = { vm.setToken(""); tokenDialog = false }) { Text("Видалити", color = LBad) }
                    }
                    TextButton(onClick = { tokenDialog = false }) { Text("Скасувати", color = LMuted) }
                }
            },
        )
    }
}
