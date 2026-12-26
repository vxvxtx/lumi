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
    data object Setup : Screen
    data class Web(val path: String, val title: String) : Screen
}

@Composable
fun LumiApp(vm: LumiViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var screen by remember { mutableStateOf<Screen>(if (ui.host.isEmpty() && !ui.remoteReady) Screen.Connect else Screen.Main) }
    val accent by animateColorAsState(accentOf(ui.state.color), tween(400), label = "accent")

    val configured = ui.host.isNotEmpty() || ui.remoteReady
    fun leaveSetup() {
        vm.setupReset()
        screen = if (configured) Screen.Main else Screen.Connect
    }

    BackHandler(enabled = screen is Screen.Settings || screen is Screen.Setup || (screen is Screen.Connect && configured)) {
        if (screen is Screen.Setup) leaveSetup() else screen = Screen.Main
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
                    onSetup = { screen = Screen.Setup },
                )

                Screen.Settings -> SettingsScreen(
                    ui = ui,
                    vm = vm,
                    accent = accent,
                    onBack = { screen = Screen.Main },
                    onConnect = { screen = Screen.Connect },
                    onSetup = { screen = Screen.Setup },
                    onWeb = { path, title -> screen = Screen.Web(path, title) },
                )

                Screen.Connect -> ConnectScreen(
                    ui = ui,
                    vm = vm,
                    accent = accent,
                    canClose = configured,
                    onSetup = { screen = Screen.Setup },
                    onDone = { screen = Screen.Main },
                    onClose = { screen = Screen.Main },
                )

                Screen.Setup -> WifiSetupScreen(ui = ui, vm = vm, accent = accent, onClose = { leaveSetup() })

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
