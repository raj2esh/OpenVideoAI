package app.openvideoai.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openvideoai.domain.Brief
import app.openvideoai.domain.Workflow
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel
import java.text.DateFormat
import java.util.Date

@Composable
fun CreateScreen(vm: AppViewModel, goSettings: () -> Unit) {
    val conn by vm.conn.collectAsState()
    val projects by vm.projects.collectAsState()
    var brief by remember { mutableStateOf(Brief()) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Column(Modifier.padding(16.dp)) {
                MonoLabel("OpenVideo AI")
                Text("What are we\nmaking today?", style = Type.display, color = reel.ink, modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(8.dp)); ConnectionLine(conn, goSettings)
            }
        }
        item {
            Section("New video") {
                LabeledField("Your idea", brief.idea, { brief = brief.copy(idea = it) }, lines = 3, hint = "A 30 second explainer about how tides work…")
                Spacer(Modifier.height(12.dp)); MonoLabel("Workflow"); Spacer(Modifier.height(4.dp))
                Chips(Workflow.all, brief.workflow, { brief = brief.copy(workflow = it) })
                Spacer(Modifier.height(12.dp)); MonoLabel("Length"); Spacer(Modifier.height(4.dp))
                Chips(listOf("10", "15", "30", "60", "90").map { "${it}s" }, "${brief.durationS}s", { brief = brief.copy(durationS = it.dropLast(1).toInt()) })
                Spacer(Modifier.height(12.dp)); MonoLabel("Frame"); Spacer(Modifier.height(4.dp))
                Chips(listOf("16:9", "9:16", "1:1", "4:5"), brief.aspectRatio, { brief = brief.copy(aspectRatio = it) })
                Spacer(Modifier.height(12.dp))
                GhostButton(if (advanced) "Hide advanced" else "Advanced controls", { advanced = !advanced })
                if (advanced) Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LabeledField("Topic", brief.topic, { brief = brief.copy(topic = it) })
                    LabeledField("Target audience", brief.audience, { brief = brief.copy(audience = it) }, hint = "e.g. high-school students")
                    LabeledField("Language", brief.language, { brief = brief.copy(language = it) })
                    LabeledField("Visual style", brief.style, { brief = brief.copy(style = it) }, hint = "Cinematic, anime, documentary…")
                    LabeledField("Platform", brief.platform, { brief = brief.copy(platform = it) }, hint = "YouTube, Instagram Reels…")
                    LabeledField("Extra instructions", brief.instructions, { brief = brief.copy(instructions = it) }, lines = 3)
                }
                Spacer(Modifier.height(16.dp))
                EmberButton("Start project", { if (brief.idea.isBlank()) vm.toast("Describe your idea first") else vm.createProject(brief.topic.ifBlank { brief.idea.split(' ').take(5).joinToString(" ").trimEnd('.', ',') }, brief) }, Modifier.fillMaxWidth())
            }
        }
        item { Hairline(Modifier.padding(top = 8.dp)); Section("Projects") { if (projects.isEmpty()) EmptyState("No projects yet", "Describe a video above. Projects are saved on this phone.") } }
        items(projects, key = { it.id }) { p ->
            Row(Modifier.fillMaxWidth().clickable { vm.open(p.id) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = Type.title, color = reel.ink, maxLines = 1)
                    Spacer(Modifier.height(2.dp))
                    Text("${p.scenes.size} scenes · ${p.timeline.clips.size} clips · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.updatedAt))} · ${fmtBytes(vm.projectBytes(p.id))}", style = Type.mono, color = reel.muted)
                }
                GhostButton("Delete", { confirmDelete = p.id }, danger = true)
            }
            Hairline()
        }
    }
    confirmDelete?.let { id ->
        androidx.compose.material3.AlertDialog(onDismissRequest = { confirmDelete = null }, containerColor = reel.raised,
            title = { Text("Delete project?", style = Type.title, color = reel.ink) }, text = { Text("This permanently removes the project and its generated files from this phone.", style = Type.small, color = reel.muted) },
            confirmButton = { GhostButton("Delete", { vm.deleteProject(id); confirmDelete = null }, danger = true) }, dismissButton = { GhostButton("Cancel", { confirmDelete = null }) })
    }
}

@Composable
fun ConnectionLine(conn: Conn, goSettings: () -> Unit) {
    Row(Modifier.clickable(onClick = goSettings).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        when (conn) {
            Conn.Unconfigured -> { StatusDot(reel.warn); Spacer(Modifier.width(8.dp)); Text("No inference server configured — tap to set up", style = Type.small, color = reel.warn) }
            Conn.Checking -> { StatusDot(reel.ember, pulse = true); Spacer(Modifier.width(8.dp)); Text("Connecting…", style = Type.small, color = reel.muted) }
            is Conn.Online -> { StatusDot(reel.ok); Spacer(Modifier.width(8.dp)); Text("Server online · ${conn.caps.gpus.firstOrNull()?.name ?: "no GPU reported"}${if (conn.health.mockMode) " · MOCK MODE" else ""}", style = Type.small, color = reel.muted) }
            is Conn.Error -> { StatusDot(reel.err); Spacer(Modifier.width(8.dp)); Text(conn.message, style = Type.small, color = reel.err) }
        }
    }
}
