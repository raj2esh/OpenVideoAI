package app.openvideoai.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.openvideoai.domain.*
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel
import java.io.File

@Composable
fun ExportStage(vm: AppViewModel, p: Project) {
    val ui by vm.exportUi.collectAsState()
    val conn by vm.conn.collectAsState()
    val s = p.export
    val renderer = Renderer.valueOf(s.renderer)
    val caps = remember(renderer, conn) { vm.renderCaps(renderer) }
    val problems = ExportValidation.validate(s, caps)
    val tl = p.timeline
    val duration = tl.totalMs(renderer == Renderer.SERVER)
    val vbr = if (s.videoBitrateKbps > 0) s.videoBitrateKbps else ExportValidation.autoBitrateKbps(s.height, s.fps)
    val ctx = LocalContext.current

    StageScroll {
        Section("Renderer") {
            Chips(listOf("This device", "Server (FFmpeg)"), if (renderer == Renderer.DEVICE) "This device" else "Server (FFmpeg)", { n ->
                val r = if (n == "This device") Renderer.DEVICE else Renderer.SERVER
                vm.setPreferredRenderer(r.name)
                val c = vm.renderCaps(r)
                // snap settings to what the new renderer really supports
                vm.setExport { it.copy(renderer = r.name, height = if (it.height in c.heights) it.height else c.heights.firstOrNull() ?: it.height, fps = if (it.fps in c.fps) it.fps else c.fps.firstOrNull() ?: it.fps) }
                if (r == Renderer.SERVER) vm.editTimeline { t -> t }                  // no-op: keeps history intact
            }, enabled = { it == "This device" || conn is Conn.Online })
            Spacer(Modifier.height(6.dp))
            Text(if (renderer == Renderer.DEVICE) "Renders with MediaCodec on this phone. Nothing leaves the device. Transitions: ${caps.transitions.joinToString()} (fade = dip to black)." else "Uploads clips and audio to your server and renders with FFmpeg: all listed frame rates, cross-fade/wipe transitions, burned-in subtitles. Requires a media upload to the server.", style = Type.small, color = reel.muted)
            MonoLabel(caps.note.ifBlank { "—" }, Modifier.padding(top = 4.dp))
        }
        Hairline()
        Section("Format") {
            MonoLabel("Container / codecs"); Text("MP4 · H.264 video · AAC audio${if (renderer == Renderer.SERVER) "" else ""}", style = Type.small, color = reel.ink)
            Spacer(Modifier.height(10.dp)); MonoLabel("Frame"); Spacer(Modifier.height(4.dp))
            Chips(caps.aspects, s.aspect, { a -> vm.setExport { it.copy(aspect = a, height = if (caps.supports(a, it.height)) it.height else caps.heightsFor(a).lastOrNull { h -> h <= it.height } ?: caps.heightsFor(a).firstOrNull() ?: it.height) } })
            Spacer(Modifier.height(10.dp)); MonoLabel("Resolution"); Spacer(Modifier.height(4.dp))
            val hs = caps.heightsFor(s.aspect)
            if (hs.isEmpty()) Text("This renderer cannot produce ${s.aspect} output on this device.", style = Type.small, color = reel.err)
            else Chips(hs.map { "${it}p" }, "${s.height}p", { h -> vm.setExport { it.copy(height = h.dropLast(1).toInt()) } })
            val (w, h) = ExportValidation.frameSize(s.aspect, s.height); MonoLabel("${w}×${h}", Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp)); MonoLabel("Frame rate"); Spacer(Modifier.height(4.dp))
            Chips(caps.fps.map { "$it fps" }, "${s.fps} fps", { f -> vm.setExport { it.copy(fps = f.removeSuffix(" fps").toInt()) } })
            if (renderer == Renderer.DEVICE) Text("The on-device renderer keeps the clips' native frame rate. Use the server renderer for 25/30/50/60 fps.", style = Type.mono, color = reel.muted, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(10.dp)); MonoLabel("Video bitrate"); Spacer(Modifier.height(4.dp))
            if (renderer == Renderer.DEVICE) Chips(listOf("Auto", "2000", "4500", "8000", "16000"), if (s.videoBitrateKbps == 0) "Auto" else "${s.videoBitrateKbps}", { b -> vm.setExport { it.copy(videoBitrateKbps = if (b == "Auto") 0 else b.toInt()) } })
            else { Text("Server uses constant-quality encoding (CRF).", style = Type.small, color = reel.muted); Spacer(Modifier.height(4.dp)); Chips(listOf("Best (16)", "High (20)", "Balanced (24)", "Small (28)"), when { s.crf <= 16 -> "Best (16)"; s.crf <= 20 -> "High (20)"; s.crf <= 24 -> "Balanced (24)"; else -> "Small (28)" }, { q -> vm.setExport { it.copy(crf = q.substringAfter('(').dropLast(1).toInt()) } }) }
            Spacer(Modifier.height(10.dp)); MonoLabel("Audio quality (AAC)"); Spacer(Modifier.height(4.dp))
            Chips(listOf("96", "128", "192", "256").map { "$it kbps" }, "${s.audioBitrateKbps} kbps", { a -> vm.setExport { it.copy(audioBitrateKbps = a.removeSuffix(" kbps").toInt()) } })
        }
        Hairline()
        Section("Summary") {
            MonoLabel("${tl.clips.size} clips · ${tl.audio.size} audio · ${tl.subtitles.size} subtitles · ${fmtTime(duration)}")
            if (renderer == Renderer.DEVICE) MonoLabel("≈ ${"%.1f".format(ExportValidation.estimateSizeMb(duration, vbr, s.audioBitrateKbps))} MB (estimate)", Modifier.padding(top = 2.dp))
            problems.forEach { Text(it, style = Type.small, color = reel.err, modifier = Modifier.padding(top = 4.dp)) }
            Spacer(Modifier.height(12.dp))
            if (ui.running) {
                HonestProgress(ui.fraction); Spacer(Modifier.height(4.dp)); Text(ui.message + (ui.fraction?.let { " · ${(it * 100).toInt()}%" } ?: ""), style = Type.small, color = reel.muted)
                Spacer(Modifier.height(8.dp)); GhostButton("Cancel export", { vm.cancelExport() })
            } else EmberButton("Export MP4", { vm.startExport() }, Modifier.fillMaxWidth(), enabled = problems.isEmpty() && tl.clips.isNotEmpty())
            ui.error?.let { Spacer(Modifier.height(8.dp)); Text(it, style = Type.small, color = reel.err) }
            if (tl.clips.isEmpty()) Text("Nothing to export yet — build a timeline in Edit.", style = Type.small, color = reel.muted, modifier = Modifier.padding(top = 6.dp))
        }
        ui.result?.let { f -> Hairline(); Section("Finished") { ExportedFile(vm, f) } }
        if (p.exportedFiles.isNotEmpty()) { Hairline(); Section("Previous exports") { p.exportedFiles.reversed().forEach { rel -> val f = vm.assetFile(rel); if (f.exists()) { Row(Modifier.padding(vertical = 4.dp)) { MonoLabel("${f.name} · ${fmtBytes(f.length())}", Modifier.weight(1f)); GhostButton("Share", { share(ctx, f) }); Spacer(Modifier.width(6.dp)); GhostButton("Delete", { vm.deleteExport(rel) }, danger = true) } } } } }
    }
}

@Composable
private fun ExportedFile(vm: AppViewModel, f: File) {
    val ctx = LocalContext.current
    MonoLabel("${f.name} · ${fmtBytes(f.length())}", color = reel.ok)
    Text("Saved in the app's private storage:\n${f.absolutePath}", style = Type.mono, color = reel.muted, modifier = Modifier.padding(vertical = 6.dp))
    Monitor { VideoPlayer(android.net.Uri.fromFile(f), Modifier.fillMaxSize()) }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { EmberButton("Share / Save", { share(ctx, f) }) }
}

fun share(ctx: android.content.Context, f: File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "video/mp4"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }, "Share video"))
}
