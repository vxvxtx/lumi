package com.lumi.strip

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

sealed interface Screen {
    data object Main : Screen
    data object Settings : Screen
    data object Connect : Screen
    data class Web(val path: String, val title: String) : Screen
}

@Composable
fun LumiApp(vm: LumiViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var screen by remember { mutableStateOf<Screen>(if (ui.host.isEmpty()) Screen.Connect else Screen.Main) }
    val accent by animateColorAsState(accentOf(ui.state.color), tween(400), label = "accent")

    BackHandler(enabled = screen is Screen.Settings || (screen is Screen.Connect && ui.host.isNotEmpty())) {
        screen = Screen.Main
    }

    LumiTheme(accent) {
        Surface(color = LBg, contentColor = LInk) {
            if (ui.locked) {
                LockScreen(accent) { vm.tryUnlock(it) }
                return@Surface
            }
            when (val s = screen) {
                Screen.Main -> MainScreen(
                    ui = ui,
                    vm = vm,
                    accent = accent,
                    onSettings = { screen = Screen.Settings },
                    onConnect = { screen = Screen.Connect },
                )

                Screen.Settings -> SettingsScreen(
                    ui = ui,
                    vm = vm,
                    accent = accent,
                    onBack = { screen = Screen.Main },
                    onConnect = { screen = Screen.Connect },
                    onWeb = { path, title -> screen = Screen.Web(path, title) },
                )

                Screen.Connect -> ConnectScreen(
                    ui = ui,
                    vm = vm,
                    accent = accent,
                    canClose = ui.host.isNotEmpty(),
                    onDone = { screen = Screen.Main },
                    onClose = { screen = Screen.Main },
                )

                is Screen.Web -> WebPanel(
                    host = ui.host,
                    path = s.path,
                    title = s.title,
                    accent = accent,
                    onBack = { screen = Screen.Settings },
                )
            }
        }
    }
}
