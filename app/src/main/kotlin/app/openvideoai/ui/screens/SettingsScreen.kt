package app.openvideoai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openvideoai.data.api.Discovery
import app.openvideoai.data.api.FoundServer
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val cfg by vm.config.collectAsState()
    val conn by vm.conn.collectAsState()
    val theme by vm.themeMode.collectAsState()
    var url by remember(cfg.url) { mutableStateOf(cfg.url) }
    var token by remember(cfg.token) { mutableStateOf(cfg.token) }
    var err by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<FoundServer>?>(null) }
    var scanning by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var confirmWipe by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Column(Modifier.padding(16.dp)) { MonoLabel("Settings"); Text("Server", style = Type.display, color = reel.ink) }
        Section("Inference server") {
            Text("Video generation needs a GPU server you control (your PC on the local network, or your own remote server). Nothing is sent anywhere else.", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(10.dp))
            LabeledField("Address", url, { url = it; err = null }, hint = "192.168.1.20:8765  or  https://my.server")
            Spacer(Modifier.height(10.dp))
            LabeledField("Access token (optional on LAN, required for remote)", token, { token = it }, hint = "stored encrypted on this phone", secret = true)
            err?.let { Spacer(Modifier.height(6.dp)); Text(it, style = Type.small, color = reel.err) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton("Save & test", { vm.saveConfig(url, token) { err = it } })
                GhostButton(if (scanning) "Scanning…" else "Find on LAN", { scanning = true; scope.launch { found = Discovery.scan(); scanning = false } }, enabled = !scanning)
            }
            found?.let { l -> Spacer(Modifier.height(10.dp)); if (l.isEmpty()) Text("No servers answered. Enter the address manually.", style = Type.small, color = reel.muted)
                l.forEach { s -> Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Text("${s.name}  ${s.host}:${s.port}${if (s.authRequired) "  🔒" else ""}", style = Type.small, color = reel.ink, modifier = Modifier.weight(1f)); GhostButton("Use", { url = s.url }) } } }
            Spacer(Modifier.height(14.dp)); ConnectionLine(conn, {})
            if (conn is Conn.Online) { val c = (conn as Conn.Online); MonoLabel("server ${c.health.version} · API v${c.health.apiVersion} · auth ${if (c.health.authRequired) "on" else "off"}"); if (!c.health.authRequired && !vm.isLocalServer()) Text("This remote server has no access token configured.", style = Type.small, color = reel.warn) }
        }
        Hairline()
        Section("Appearance") { Chips(listOf("system", "dark", "light"), theme, { vm.setTheme(it) }) }
        Hairline()
        Section("Privacy & data flow") {
            Text("• Projects, scripts and generated media are stored in this app's private storage on your phone.\n• When you generate, your prompts (and, for image→video or server rendering, your images/clips/audio) are sent to the server address above — and only there.\n• No analytics, no accounts, no ads. Nothing is uploaded automatically.\n• Remote (non-LAN) servers require https and ask before media is uploaded.\n• Exports go only where you choose to share them.", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(10.dp))
            if (cfg.mediaUploadAcknowledged) GhostButton("Forget remote-upload consent", { vm.forgetConsent() }, danger = false)
            Spacer(Modifier.height(8.dp))
            GhostButton("Delete server settings & token", { confirmWipe = true }, danger = true)
        }
        Hairline()
        Section("About") { Text("OpenVideo AI 0.1.0 — free, open, no watermark. Generated videos are synthetic: never present them as authentic footage, and respect likeness, privacy and copyright. Model licences apply (see Models).", style = Type.small, color = reel.muted) }
    }
    if (confirmWipe) androidx.compose.material3.AlertDialog(onDismissRequest = { confirmWipe = false }, containerColor = reel.raised, title = { Text("Delete server settings?", style = Type.title, color = reel.ink) },
        text = { Text("The server address and token are removed from this phone. Projects are kept.", style = Type.small, color = reel.muted) },
        confirmButton = { GhostButton("Delete", { vm.clearServer(); confirmWipe = false }, danger = true) }, dismissButton = { GhostButton("Cancel", { confirmWipe = false }) })
}
