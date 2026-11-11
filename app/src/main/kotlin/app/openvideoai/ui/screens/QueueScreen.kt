package app.openvideoai.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openvideoai.data.api.Job
import app.openvideoai.domain.JobStatus
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

@Composable
fun QueueScreen(vm: AppViewModel) {
    val jobs by vm.jobs.collectAsState()
    val ws by vm.wsConnected.collectAsState()
    val conn by vm.conn.collectAsState()
    val downloads by vm.downloads.collectAsState()
    val list = jobs.values.sortedWith(compareBy<Job> { it.state.terminal }.thenByDescending { it.created })
    val projectNames = vm.projects.collectAsState().value.associate { it.id to it.name }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            Column(Modifier.padding(16.dp)) {
                MonoLabel("Generation queue"); Text("Jobs", style = Type.display, color = reel.ink)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (ws) reel.ok else reel.warn, pulse = !ws)
                    Spacer(Modifier.width(8.dp))
                    Text(when { conn !is Conn.Online -> "Not connected to a server"; ws -> "Live updates connected"; else -> "Reconnecting… showing last known state" }, style = Type.small, color = reel.muted)
                }
            }
        }
        if (list.isEmpty()) item { EmptyState("Nothing queued", "Generation jobs (script, images, video, voice, renders) appear here with live status.") }
        items(list, key = { it.id }) { j -> JobRow(vm, j, projectNames[j.projectId], j.id in downloads); Hairline() }
    }
}

@Composable
fun JobRow(vm: AppViewModel, j: Job, project: String?, downloading: Boolean) {
    val color = when (j.state) { JobStatus.COMPLETED -> reel.ok; JobStatus.FAILED -> reel.err; JobStatus.CANCELLED -> reel.muted; JobStatus.WAITING -> reel.warn; else -> reel.ember }
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color, pulse = j.state.active)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("${taskLabel(j.task)}${j.sceneId?.let { " · $it" } ?: ""}", style = Type.body, color = reel.ink)
                MonoLabel("${project ?: j.projectId} · ${j.modelId} · ${j.id}")
            }
            MonoLabel(if (j.state == JobStatus.WAITING && j.queuePosition != null) "queued #${j.queuePosition}" else j.status, color = color)
        }
        if (j.state.active) { Spacer(Modifier.height(8.dp)); HonestProgress(j.progress?.toFloat()); Spacer(Modifier.height(4.dp)); Text(j.message, style = Type.small, color = reel.muted) }
        if (downloading) { Spacer(Modifier.height(8.dp)); HonestProgress(null); Text("Downloading result…", style = Type.small, color = reel.muted) }
        if (j.state == JobStatus.FAILED && j.error != null) { Spacer(Modifier.height(6.dp)); Text(j.error, style = Type.small, color = reel.err) }
        if (j.state == JobStatus.COMPLETED) j.info["seconds"]?.jsonPrimitive?.doubleOrNull?.let { Spacer(Modifier.height(4.dp)); MonoLabel("took ${"%.1f".format(it)}s${j.info["peak_vram_gb"]?.jsonPrimitive?.doubleOrNull?.let { v -> " · peak VRAM $v GB" } ?: ""}") }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (j.state.canCancel) GhostButton("Cancel", { vm.cancelJob(j.id) })
            if (j.state.canRetry) GhostButton("Retry", { vm.retryJob(j.id) })
            if (j.state.terminal) GhostButton("Remove", { vm.deleteJob(j.id) })
        }
    }
}

fun taskLabel(t: String) = when (t) { "script" -> "Script"; "storyboard" -> "Storyboard"; "enhance_prompt" -> "Prompt enhance"; "t2i" -> "Image"; "t2v" -> "Text → video"; "i2v" -> "Image → video"; "tts" -> "Narration"; "compose" -> "Server render"; else -> t }
