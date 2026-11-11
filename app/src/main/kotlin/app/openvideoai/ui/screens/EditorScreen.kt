package app.openvideoai.ui.screens

import android.media.MediaMetadataRetriever
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.openvideoai.domain.*
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Composable
fun ClipThumb(vm: AppViewModel, rel: String, atMs: Long, modifier: Modifier) {
    val bmp by produceState<android.graphics.Bitmap?>(null, rel, atMs) {
        value = withContext(Dispatchers.IO) { runCatching { MediaMetadataRetriever().use { r -> r.setDataSource(vm.assetFile(rel).path); r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { android.graphics.Bitmap.createScaledBitmap(it, 160, (160f * it.height / it.width).toInt().coerceAtLeast(1), true) } } }.getOrNull() }
    }
    bmp?.let { Image(it.asImageBitmap(), null, modifier, contentScale = ContentScale.Crop, alpha = .75f) }
}

@Composable
fun EditorStage(vm: AppViewModel, p: Project) {
    val tl = p.timeline
    val hist by vm.history.collectAsState()
    val ctx = LocalContext.current
    val device = p.export.renderer == Renderer.DEVICE.name
    var playhead by remember { mutableStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var selClip by remember { mutableStateOf<String?>(null) }
    var selAudio by remember { mutableStateOf<String?>(null) }
    var zoom by remember { mutableStateOf(60f) }                 // dp per second
    val total = tl.totalMs(false)
    val clipPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) vm.importVideoAsClip(u) }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importAudio(u, "music") }

    // ---- preview players (native Media3) ----
    val player = remember { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    val sig = tl.clips.map { Triple(it.path, it.trimStartMs, it.trimEndMs) }
    fun seekTo(t: Long) {
        val time = t.coerceIn(0, total.coerceAtLeast(0)); playhead = time
        val idx = tl.clipAt(time, false).coerceAtLeast(0); val c = tl.clips.getOrNull(idx) ?: return
        player.seekTo(idx, ((time - tl.clipStartMs(idx, false)) * c.speed).toLong().coerceAtLeast(0))
    }
    LaunchedEffect(sig) {
        player.setMediaItems(tl.clips.map { c -> MediaItem.Builder().setUri(vm.fileUri(c.path)).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.trimStartMs).setEndPositionMs(c.trimEndMs).build()).build() })
        if (tl.clips.isNotEmpty()) { player.prepare(); seekTo(playhead) }
    }
    DisposableEffect(player, tl) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onMediaItemTransition(m: MediaItem?, reason: Int) { player.setPlaybackSpeed(tl.clips.getOrNull(player.currentMediaItemIndex)?.speed ?: 1f) }
        }
        player.addListener(l); onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player, tl) {
        while (true) { delay(50); if (player.isPlaying) { val i = player.currentMediaItemIndex; tl.clips.getOrNull(i)?.let { c -> playhead = tl.clipStartMs(i, false) + (player.currentPosition / c.speed).toLong() } } }
    }
    val audioKey = tl.audio.map { it.id to it.path }
    val audioPlayers = remember(audioKey) { tl.audio.map { a -> ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(vm.fileUri(a.path))); prepare() } } }
    DisposableEffect(audioPlayers) { onDispose { audioPlayers.forEach { it.release() } } }
    LaunchedEffect(audioPlayers, tl.audio, playing) {
        while (true) {
            delay(100)
            tl.audio.forEachIndexed { i, a ->
                val pl = audioPlayers.getOrNull(i) ?: return@forEachIndexed
                val want = playhead - a.startMs
                if (playing && want in 0 until a.sourceDurationMs) {
                    pl.volume = fadeGain(want.toDouble(), a.volume, a.fadeInMs, a.fadeOutMs, a.sourceDurationMs).coerceIn(0f, 1f)
                    if (!pl.isPlaying) { pl.seekTo(want); pl.play() } else if (abs(pl.currentPosition - want) > 400) pl.seekTo(want)
                } else if (pl.isPlaying) pl.pause()
            }
        }
    }

    val selectedClip = tl.clips.firstOrNull { it.id == selClip }
    val selectedAudio = tl.audio.firstOrNull { it.id == selAudio }

    StageScroll {
        // ---- monitor ----
        Box(Modifier.fillMaxWidth().padding(12.dp)) {
            if (tl.clips.isEmpty()) Monitor { MonoLabel("No clips on the timeline") }
            else Monitor { AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = false; setShutterBackgroundColor(android.graphics.Color.BLACK) } }, Modifier.fillMaxSize()) }
        }
        // ---- transport ----
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("⏮", { player.pause(); seekTo(0) }, Modifier.semantics { contentDescription = "Go to start" })
            EmberButton(if (playing) "Pause" else "Play", { if (playing) player.pause() else { if (playhead >= total - 50) seekTo(0); player.play() } }, enabled = tl.clips.isNotEmpty())
            Spacer(Modifier.weight(1f)); MonoLabel("${fmtTime(playhead)} / ${fmtTime(total)}", color = reel.ink)
        }
        Text("Preview plays clips, trims, speed and narration. Transitions, rotation, crop and overlays are applied at export.", style = Type.mono, color = reel.muted, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        // ---- toolbar ----
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val ops: List<Triple<String, Boolean, () -> Unit>> = listOf(
                Triple("Undo", hist.canUndo, { vm.undo() }), Triple("Redo", hist.canRedo, { vm.redo() }),
                Triple("Split", tl.clipAt(playhead, false) >= 0, { tl.clips.getOrNull(tl.clipAt(playhead, false))?.let { c -> vm.editTimeline { t -> TimelineOps.split(t, c.id, playhead, vm.newId(), overlapping = false) } } }),
                Triple("Delete", selectedClip != null || selectedAudio != null, { selectedClip?.let { c -> vm.editTimeline { TimelineOps.delete(it, c.id) }; selClip = null }; selectedAudio?.let { a -> vm.editTimeline { TimelineOps.removeAudio(it, a.id) }; selAudio = null } }),
                Triple("Rotate", selectedClip != null, { selectedClip?.let { c -> vm.editTimeline { TimelineOps.rotate(it, c.id) } } }),
                Triple("◀ Move", selectedClip != null && tl.clips.indexOf(selectedClip) > 0, { selectedClip?.let { c -> val i = tl.clips.indexOf(c); vm.editTimeline { TimelineOps.move(it, i, i - 1) } } }),
                Triple("Move ▶", selectedClip != null && tl.clips.indexOf(selectedClip) < tl.clips.lastIndex, { selectedClip?.let { c -> val i = tl.clips.indexOf(c); vm.editTimeline { TimelineOps.move(it, i, i + 1) } } }),
                Triple("+ Clip", true, { clipPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }),
                Triple("+ Audio", true, { audioPicker.launch(arrayOf("audio/*")) }),
            )
            items(ops.size) { i -> val (label, en, act) = ops[i]; GhostButton(label, act, enabled = en) }
        }
        // ---- timeline ----
        Spacer(Modifier.height(10.dp)); Hairline()
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { MonoLabel("Zoom"); Slider(zoom, { zoom = it }, valueRange = 20f..200f, modifier = Modifier.weight(1f).padding(start = 8.dp), colors = sliderColors()) }
        if (tl.clips.isEmpty()) {
            EmptyState("Empty timeline", "Assemble the clips you generated, or import a clip from your gallery.", action = { EmberButton("Assemble from scenes", { vm.assembleTimeline() }) })
        } else {
            val widthDp = (total / 1000f * zoom).coerceAtLeast(120f) + 40f
            Box(Modifier.horizontalScroll(rememberScrollState()).fillMaxWidth()) {
                Box(Modifier.width(widthDp.dp).pointerInput(zoom, tl) { detectTapGestures { off -> player.pause(); seekTo((off.x / density / zoom * 1000).toLong()) } }.semantics { contentDescription = "Timeline" }) {
                    Column {
                        // ruler
                        Box(Modifier.fillMaxWidth().height(18.dp)) { for (s in 0..(total / 1000).toInt()) Box(Modifier.offset(x = (s * zoom).dp).width(1.dp).height(if (s % 5 == 0) 12.dp else 6.dp).background(reel.line)); }
                        // video track
                        Row(Modifier.height(60.dp)) {
                            tl.clips.forEach { c ->
                                val on = c.id == selClip
                                Box(Modifier.width((c.durationMs / 1000f * zoom).dp).fillMaxHeight().padding(end = 1.dp).background(reel.raised).border(if (on) 2.dp else 1.dp, if (on) reel.ember else reel.line).clickable { selClip = c.id; selAudio = null }) {
                                    ClipThumb(vm, c.path, c.trimStartMs, Modifier.fillMaxSize())
                                    Text(c.label.take(18) + if (c.speed != 1f) "  ${c.speed}x" else "", style = Type.mono, color = reel.ink, modifier = Modifier.align(Alignment.BottomStart).background(reel.bg.copy(alpha = .7f)).padding(horizontal = 4.dp))
                                    if (c.transition != "cut") Text(c.transition, style = Type.mono, color = reel.ember, modifier = Modifier.align(Alignment.TopStart).background(reel.bg.copy(alpha = .7f)).padding(horizontal = 3.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        // audio lanes
                        tl.audio.forEach { a ->
                            val on = a.id == selAudio
                            Box(Modifier.fillMaxWidth().height(30.dp).padding(vertical = 2.dp)) {
                                Box(Modifier.offset(x = (a.startMs / 1000f * zoom).dp).width((a.sourceDurationMs / 1000f * zoom).dp).fillMaxHeight().background(reel.ok.copy(alpha = .22f)).border(if (on) 2.dp else 1.dp, if (on) reel.ember else reel.ok).clickable { selAudio = a.id; selClip = null }) {
                                    Text("${a.kind} · ${a.label}", style = Type.mono, color = reel.ink, maxLines = 1, modifier = Modifier.padding(horizontal = 4.dp))
                                }
                            }
                        }
                        // subtitle lane
                        if (tl.subtitles.isNotEmpty()) Box(Modifier.fillMaxWidth().height(22.dp).padding(vertical = 2.dp)) { tl.subtitles.forEach { s -> Box(Modifier.offset(x = (s.startMs / 1000f * zoom).dp).width(((s.endMs - s.startMs) / 1000f * zoom).dp).fillMaxHeight().background(reel.ember.copy(alpha = .25f)).border(1.dp, reel.ember.copy(alpha = .6f))) } }
                    }
                    Box(Modifier.matchParentSize()) { Box(Modifier.offset(x = (playhead / 1000f * zoom).dp).width(2.dp).fillMaxHeight().background(reel.ember)) }
                }
            }
        }
        Hairline()
        // ---- inspector ----
        Section("Inspector") {
            when {
                selectedClip != null -> ClipInspector(vm, p, selectedClip)
                selectedAudio != null -> AudioInspector(vm, selectedAudio)
                else -> Text("Select a clip or audio track on the timeline.", style = Type.small, color = reel.muted)
            }
        }
        Hairline()
        Section("Subtitles & text") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Rebuild subs", { vm.assembleTimelineSubtitlesOnly() }, enabled = p.scenes.any { it.narration.isNotBlank() } && tl.clips.isNotEmpty())
                GhostButton("Add text", { vm.editTimeline { it.copy(texts = it.texts + TlText(vm.newId(), "Title", playhead, playhead + 3000)) } }, enabled = tl.clips.isNotEmpty())
                if (tl.subtitles.isNotEmpty()) GhostButton("Clear subs", { vm.editTimeline { it.copy(subtitles = emptyList()) } }, danger = true)
            }
            tl.texts.forEach { t -> Spacer(Modifier.height(8.dp)); Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabeledField("Text ${fmtTime(t.startMs)}–${fmtTime(t.endMs)}", t.text, { v -> vm.editTimeline { tt -> tt.copy(texts = tt.texts.map { if (it.id == t.id) it.copy(text = v) else it }) } }, Modifier.weight(1f))
                GhostButton("✕", { vm.editTimeline { tt -> tt.copy(texts = tt.texts.filterNot { it.id == t.id }) } }, danger = true) } }
            tl.subtitles.forEachIndexed { i, s -> Spacer(Modifier.height(8.dp)); Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LabeledField("Subtitle ${fmtTime(s.startMs)}–${fmtTime(s.endMs)}", s.text, { v -> vm.editTimeline { tt -> tt.copy(subtitles = tt.subtitles.mapIndexed { k, x -> if (k == i) x.copy(text = v) else x }) } }, Modifier.weight(1f))
                GhostButton("✕", { vm.editTimeline { tt -> tt.copy(subtitles = tt.subtitles.filterIndexed { k, _ -> k != i }) } }, danger = true) } }
        }
        if (tl.clips.isNotEmpty()) Box(Modifier.padding(16.dp)) { GhostButton("Re-assemble from scenes (replaces timeline)", { vm.assembleTimeline() }, Modifier.fillMaxWidth()) }
    }
}

@Composable private fun sliderColors() = SliderDefaults.colors(thumbColor = reel.ember, activeTrackColor = reel.ember, inactiveTrackColor = reel.line)

/** Slim hairline slider with a small round thumb (the default M3 slider is too chunky for a dense editor). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun Slider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, valueRange: ClosedFloatingPointRange<Float> = 0f..1f, colors: androidx.compose.material3.SliderColors = sliderColors()) {
    androidx.compose.material3.Slider(value, onValueChange, modifier.heightIn(min = 40.dp), valueRange = valueRange, colors = colors,
        thumb = { Box(Modifier.size(20.dp).clip(androidx.compose.foundation.shape.CircleShape).background(reel.ember)) },
        track = { st -> SliderDefaults.Track(st, Modifier.height(3.dp), colors = colors, thumbTrackGapSize = 0.dp, trackInsideCornerSize = 0.dp, drawStopIndicator = null) })
}

@Composable
private fun ClipInspector(vm: AppViewModel, p: Project, c: TlClip) {
    val idx = p.timeline.clips.indexOfFirst { it.id == c.id }
    val caps = vm.renderCaps(Renderer.valueOf(p.export.renderer))
    MonoLabel("${c.label} · ${fmtTime(c.durationMs)}")
    Spacer(Modifier.height(8.dp))
    MonoLabel("Trim in  ${fmtTime(c.trimStartMs)}"); Slider(c.trimStartMs.toFloat(), { v -> vm.editTimeline { TimelineOps.trim(it, c.id, v.toLong(), c.trimEndMs) } }, valueRange = 0f..(c.sourceDurationMs - TimelineOps.MIN_CLIP_MS).toFloat(), colors = sliderColors())
    MonoLabel("Trim out  ${fmtTime(c.trimEndMs)}"); Slider(c.trimEndMs.toFloat(), { v -> vm.editTimeline { TimelineOps.trim(it, c.id, c.trimStartMs, v.toLong()) } }, valueRange = TimelineOps.MIN_CLIP_MS.toFloat()..c.sourceDurationMs.toFloat(), colors = sliderColors())
    MonoLabel("Speed"); Spacer(Modifier.height(4.dp)); Chips(listOf("0.5x", "1x", "1.5x", "2x"), "${c.speed.toString().removeSuffix(".0")}x", { v -> vm.editTimeline { TimelineOps.setSpeed(it, c.id, v.removeSuffix("x").toFloat()) } })
    Spacer(Modifier.height(8.dp)); MonoLabel("Transition into this clip"); Spacer(Modifier.height(4.dp))
    if (idx <= 0) Text("First clip has no incoming transition.", style = Type.small, color = reel.muted)
    else { Chips(caps.transitions.ifEmpty { listOf("cut") }, c.transition, { v -> vm.editTimeline { TimelineOps.setTransition(it, c.id, v, c.transitionMs) } })
        if (c.transition != "cut") { MonoLabel("Duration ${c.transitionMs} ms"); Slider(c.transitionMs.toFloat(), { v -> vm.editTimeline { TimelineOps.setTransition(it, c.id, c.transition, v.toLong()) } }, valueRange = 200f..2000f, colors = sliderColors()) }
        Text("Options shown are those the ${p.export.renderer.lowercase()} renderer can really produce.", style = Type.mono, color = reel.muted) }
    Spacer(Modifier.height(8.dp)); MonoLabel("Crop"); Spacer(Modifier.height(4.dp))
    val presets = mapOf("Off" to null, "Centre 80%" to Crop(.1f, .1f, .8f, .8f), "Left half" to Crop(0f, 0f, .5f, 1f), "Right half" to Crop(.5f, 0f, .5f, 1f), "Top half" to Crop(0f, 0f, 1f, .5f))
    Chips(presets.keys.toList(), presets.entries.firstOrNull { it.value == c.crop }?.key ?: "Custom", { k -> vm.editTimeline { TimelineOps.crop(it, c.id, presets[k]) } })
    Spacer(Modifier.height(6.dp)); MonoLabel("Rotation ${c.rotate}°")
}

@Composable
private fun AudioInspector(vm: AppViewModel, a: TlAudio) {
    MonoLabel("${a.kind} · ${a.label}"); Spacer(Modifier.height(8.dp))
    MonoLabel("Volume ${(a.volume * 100).toInt()}%"); Slider(a.volume, { v -> vm.editTimeline { TimelineOps.updateAudio(it, a.id) { x -> x.copy(volume = v) } } }, valueRange = 0f..2f, colors = sliderColors())
    MonoLabel("Fade in ${a.fadeInMs} ms"); Slider(a.fadeInMs.toFloat(), { v -> vm.editTimeline { TimelineOps.updateAudio(it, a.id) { x -> x.copy(fadeInMs = v.toLong()) } } }, valueRange = 0f..3000f, colors = sliderColors())
    MonoLabel("Fade out ${a.fadeOutMs} ms"); Slider(a.fadeOutMs.toFloat(), { v -> vm.editTimeline { TimelineOps.updateAudio(it, a.id) { x -> x.copy(fadeOutMs = v.toLong()) } } }, valueRange = 0f..3000f, colors = sliderColors())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MonoLabel("Start ${fmtTime(a.startMs)}", Modifier.weight(1f))
        GhostButton("−0.5s", { vm.editTimeline { TimelineOps.updateAudio(it, a.id) { x -> x.copy(startMs = (x.startMs - 500).coerceAtLeast(0)) } } })
        GhostButton("+0.5s", { vm.editTimeline { TimelineOps.updateAudio(it, a.id) { x -> x.copy(startMs = x.startMs + 500) } } })
    }
}
