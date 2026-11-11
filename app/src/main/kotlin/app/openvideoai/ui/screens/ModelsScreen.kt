package app.openvideoai.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.openvideoai.data.api.ModelInfo
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel

@Composable
fun ModelsScreen(vm: AppViewModel, goSettings: () -> Unit) {
    val conn by vm.conn.collectAsState()
    val models by vm.models.collectAsState()
    val selected by vm.selectedModel.collectAsState()
    var expanded by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf("all") }
    val shown = models.filter { filter == "all" || it.taskType == filter }.sortedWith(compareBy({ !it.installed }, { it.mock }, { !it.recommended }, { it.taskType }))

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(16.dp)) {
                MonoLabel("Model manager"); Text("Models", style = Type.display, color = reel.ink); Spacer(Modifier.height(8.dp))
                if (conn is Conn.Online) {
                    val c = (conn as Conn.Online).caps
                    if (c.gpus.isEmpty()) MonoLabel("No NVIDIA GPU reported by server", color = reel.warn)
                    c.gpus.forEach { g -> MonoLabel("GPU ${g.index} · ${g.name} · ${g.vramFreeMb / 1024} / ${g.vramTotalMb / 1024} GB free") }
                    c.ram.totalMb?.let { MonoLabel("RAM ${(c.ram.availableMb ?: 0) / 1024} / ${it / 1024} GB available · disk ${"%.0f".format(c.disk.freeGb)} GB free") }
                    c.loadedModel?.let { key -> MonoLabel("Loaded on GPU: ${models.filter { it.adapter == key && it.installed }.joinToString(" / ") { it.name }.ifBlank { key }}", color = reel.ember) }
                    Spacer(Modifier.height(10.dp))
                    Chips(listOf("all", "llm", "image", "video", "tts", "music"), filter, { filter = it })
                }
            }
        }
        if (conn !is Conn.Online) item { EmptyState("Server not connected", "The model list comes from your inference server.", action = { GhostButton("Open settings", goSettings) }) }
        items(shown, key = { it.id }) { m -> ModelRow(vm, m, selected[m.taskType] == m.id, expanded == m.id, { expanded = if (expanded == m.id) null else m.id }); Hairline() }
    }
}

@Composable
private fun ModelRow(vm: AppViewModel, m: ModelInfo, isSelected: Boolean, expanded: Boolean, toggle: () -> Unit) {
    val usable = m.installed && m.compatibility.status == "compatible"
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.name, style = Type.title, color = if (usable) reel.ink else reel.muted)
                MonoLabel("${m.taskType} · ${m.license} · ${"%.1f".format(m.downloadSizeGb)} GB")
            }
            Column(horizontalAlignment = Alignment.End) {
                MonoLabel(if (m.mock) "MOCK" else if (m.installed) "installed" else "not installed", color = if (m.mock) reel.warn else if (m.installed) reel.ok else reel.muted)
                if (isSelected) MonoLabel("in use", color = reel.ember)
            }
        }
        Spacer(Modifier.height(4.dp))
        MonoLabel(licenseClassLabel(m.licenseClass), color = if (m.licenseClass == "open_source") reel.ok else reel.warn)
        if (expanded) Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (m.notes.isNotBlank()) Text(m.notes, style = Type.small, color = reel.muted)
            Spec("Family", "${m.family} ${m.version}"); Spec("Repository", m.repo); Spec("Runtime", m.runtime)
            Spec("VRAM", m.requiredVramGb?.let { "~${it.toInt()} GB (declared, not guaranteed)" } ?: "unknown")
            if (m.modes.isNotEmpty()) Spec("Modes", m.modes.joinToString(", "))
            if (m.supportedResolutions.isNotEmpty()) Spec("Resolutions", m.supportedResolutions.joinToString(", "))
            Spec("Compatibility", "${m.compatibility.status} — ${m.compatibility.reason}")
            Text("Use of this model is subject to its licence. You are responsible for complying with it.", style = Type.small, color = reel.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (usable && !isSelected) EmberButton("Use this model", { vm.selectModel(m.taskType, m.id) })
                if (m.modelCardUrl.isNotBlank()) GhostButton("Model card", { uri.openUri(m.modelCardUrl) })
                if (usable && !m.mock && m.adapter != null) GhostButton("Unload from GPU", { vm.unloadModel(m.id) })
            }
        }
    }
}

@Composable private fun Spec(k: String, v: String) = Row { MonoLabel(k, Modifier.width(96.dp)); Text(v, style = Type.small, color = reel.ink) }

fun licenseClassLabel(c: String) = when (c) {
    "open_source" -> "open source licence"
    "open_weights" -> "open weights · use restrictions apply"
    "community" -> "community licence · read the terms"
    "restricted" -> "non-commercial · not used by this app"
    "api_only" -> "API only"
    else -> c
}
