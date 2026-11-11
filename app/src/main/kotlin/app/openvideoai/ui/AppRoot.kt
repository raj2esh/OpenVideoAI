package app.openvideoai.ui

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.openvideoai.ui.components.*
import app.openvideoai.ui.screens.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel
import app.openvideoai.domain.JobStatus

enum class Tab(val label: String) { CREATE("Create"), QUEUE("Queue"), MODELS("Models"), SETTINGS("Settings") }

@Composable
fun AppRoot(vm: AppViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.CREATE) }
    val project by vm.project.collectAsState()
    val msg by vm.message.collectAsState()
    val consent by vm.consent.collectAsState()
    val jobs by vm.jobs.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.toast(null) } }
    BackHandler(enabled = project != null && tab == Tab.CREATE) { vm.close() }

    Box(Modifier.fillMaxSize().background(reel.bg)) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    Tab.CREATE -> if (project != null) ProjectScreen(vm) else CreateScreen(vm, goSettings = { tab = Tab.SETTINGS })
                    Tab.QUEUE -> QueueScreen(vm)
                    Tab.MODELS -> ModelsScreen(vm, goSettings = { tab = Tab.SETTINGS })
                    Tab.SETTINGS -> SettingsScreen(vm)
                }
            }
            Hairline()
            Row(Modifier.fillMaxWidth().background(reel.surface)) {
                Tab.entries.forEach { t ->
                    val on = t == tab
                    val active = if (t == Tab.QUEUE) jobs.values.count { it.state.active || it.state == JobStatus.WAITING } else 0
                    Column(Modifier.weight(1f).heightIn(min = 56.dp).clickable(role = Role.Tab) { tab = t }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box(Modifier.height(2.dp).width(24.dp).background(if (on) reel.ember else androidx.compose.ui.graphics.Color.Transparent))
                        Spacer(Modifier.height(6.dp))
                        Text(t.label.uppercase() + if (active > 0) " $active" else "", style = Type.monoBig, color = if (on) reel.ember else reel.muted)
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.systemBars).padding(bottom = 64.dp))
    }

    consent?.let { c ->
        AlertDialog(
            onDismissRequest = { vm.consent.value = null }, containerColor = reel.raised,
            title = { Text("Send media to a remote server?", style = Type.title, color = reel.ink) },
            text = { Text("${c.what} will be uploaded to ${vm.config.value.url}. That server is not on your local network, so the operator can see this media. Only continue if you trust it.", style = Type.small, color = reel.muted) },
            confirmButton = { GhostButton("Upload", { vm.consent.value = null; c.onAccept() }) },
            dismissButton = { GhostButton("Cancel", { vm.consent.value = null }) },
        )
    }
}
