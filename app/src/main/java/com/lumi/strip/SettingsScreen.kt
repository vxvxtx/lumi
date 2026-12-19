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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(
    ui: UiState,
    vm: LumiViewModel,
    accent: Color,
    onBack: () -> Unit,
    onConnect: () -> Unit,
    onWeb: (path: String, title: String) -> Unit,
) {
    val ctx = LocalContext.current
    var confirmReboot by remember { mutableStateOf(false) }
    var repoText by remember(ui.repo) { mutableStateOf(ui.repo) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        TopBar("Налаштування", onBack = onBack)

        SectionTitle("Стрічка")
        LumiCard {
            SettingRow("Назва", ui.info?.name ?: ui.deviceName.ifBlank { "—" })
            SettingRow("Адреса", ui.host.ifBlank { "—" })
            SettingRow("Прошивка WLED", ui.info?.version ?: "—")
            SettingRow("Світлодіодів", ui.info?.ledCount?.toString() ?: "—")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Змінити пристрій") { onConnect() }
                GhostButton("Перезавантажити") { confirmReboot = true }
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

        SectionTitle("Оновлення додатка")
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
                if (ui.update != null) {
                    PrimaryButton("Оновити до ${ui.update.version}", accent, enabled = ui.downloadProgress < 0f) {
                        vm.downloadAndInstall()
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Репозиторій GitHub", color = LMuted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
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

        Spacer(Modifier.height(32.dp).navigationBarsPadding())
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
}
