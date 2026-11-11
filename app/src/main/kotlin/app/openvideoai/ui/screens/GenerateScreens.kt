package app.openvideoai.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openvideoai.data.api.Job
import app.openvideoai.data.api.ModelInfo
import app.openvideoai.domain.*
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel

@Composable
fun ModelPicker(vm: AppViewModel, type: String, label: String) {
    val models by vm.models.collectAsState(); val sel by vm.selectedModel.collectAsState()
    val usable = models.filter { it.taskType == type && it.installed && it.compatibility.status == "compatible" }
    MonoLabel(label); Spacer(Modifier.height(4.dp))
    if (usable.isEmpty()) Text("No usable $type model on the server (see Models).", style = Type.small, color = reel.warn)
    else Chips(usable.map { it.name + if (it.mock) " (MOCK)" else "" }, usable.firstOrNull { it.id == sel[type] }?.let { it.name + if (it.mock) " (MOCK)" else "" } ?: "", { n -> usable.firstOrNull { it.name + (if (it.mock) " (MOCK)" else "") == n }?.let { vm.selectModel(type, it.id) } })
}

@Composable
fun SceneSelector(scenes: List<Scene>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(scenes.size) { i ->
            val on = i == selected
            Box(Modifier.heightIn(min = 44.dp).border(1.dp, if (on) reel.ember else reel.line).clickable { onSelect(i) }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                Text("${i + 1}. ${scenes[i].title}", style = Type.small, color = if (on) reel.ember else reel.ink, maxLines = 1)
            }
        }
    }
}

// ---------------------------------------------------------------- Assets (images)
@Composable
fun AssetsStage(vm: AppViewModel, p: Project, jobs: List<Job>) {
    var sel by rememberSaveable { mutableStateOf(0) }
    var steps by rememberSaveable { mutableStateOf("30") }
    var count by rememberSaveable { mutableStateOf("2") }
    var negative by rememberSaveable { mutableStateOf("") }
    var seed by rememberSaveable { mutableStateOf("") }
    val scenes = p.scenes
    StageScroll {
        Section("Scene artwork") {
            Text("Storyboard images, backgrounds and thumbnail options. Generate variations, then pick the one you like — it becomes the start frame for image→video.", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(10.dp)); ModelPicker(vm, "image", "Image model")
        }
        if (scenes.isEmpty()) EmptyState("No scenes yet", "Create a storyboard first.")
        else {
            if (sel > scenes.lastIndex) sel = 0
            SceneSelector(scenes, sel) { sel = it }
            val s = scenes[sel]
            Section("Scene ${sel + 1}: ${s.title}") {
                Text(Params.scenePrompt(s, p.brief, p.references), style = Type.small, color = reel.muted)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LabeledField("Variations (1-4)", count, { count = it.filter(Char::isDigit).take(1) }, Modifier.weight(1f), number = true)
                    LabeledField("Steps", steps, { steps = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), number = true)
                    LabeledField("Seed (blank = random)", seed, { seed = it.filter(Char::isDigit).take(9) }, Modifier.weight(1.4f), number = true)
                }
                Spacer(Modifier.height(10.dp)); LabeledField("Negative prompt", negative, { negative = it })
                Spacer(Modifier.height(10.dp))
                val busy = jobs.any { it.task == "t2i" && it.sceneId == s.sceneId && !it.state.terminal }
                EmberButton(if (s.imagePaths.isEmpty()) "Generate images" else "Generate more variations", { vm.generateImages(s.sceneId, Params.scenePrompt(s, p.brief, p.references), (count.toIntOrNull() ?: 1).coerceIn(1, 4), (steps.toIntOrNull() ?: 30).coerceIn(5, 80), negative, seed.toLongOrNull()) }, Modifier.fillMaxWidth(), enabled = !busy)
                JobHint(jobs.filter { it.sceneId == s.sceneId }, "t2i")
                if (s.imagePaths.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp)); MonoLabel("Variations — tap to select")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) { items(s.imagePaths.size) { i -> ImageThumb(vm, s.imagePaths[i], 120.dp, i == s.imageSelected) { vm.mutate { cur -> cur.copy(scenes = cur.scenes.mapIndexed { k, sc -> if (k == sel) sc.copy(imageSelected = i) else sc }) } } } }
                }
            }
        }
        Hairline()
        Section("Thumbnails") {
            val busy = jobs.any { it.task == "t2i" && it.sceneId == null && !it.state.terminal }
            GhostButton("Generate thumbnail options", { vm.generateThumbnails() }, enabled = !busy && p.brief.idea.isNotBlank())
            JobHint(jobs.filter { it.sceneId == null }, "t2i")
            if (p.thumbnails.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) { items(p.thumbnails) { ImageThumb(vm, it, 120.dp) } }
        }
    }
}

// ---------------------------------------------------------------- Clips (video)
@Composable
fun ClipsStage(vm: AppViewModel, p: Project, jobs: List<Job>) {
    var sel by rememberSaveable { mutableStateOf(0) }
    var mode by rememberSaveable { mutableStateOf("t2v") }
    var steps by rememberSaveable { mutableStateOf("30") }
    var seed by rememberSaveable { mutableStateOf("") }
    var negative by rememberSaveable { mutableStateOf("") }
    var res by rememberSaveable { mutableStateOf("") }
    val scenes = p.scenes
    val model = vm.model("video")
    val clipPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> if (u != null) vm.importVideoAsClip(u) }
    StageScroll {
        Section("Video generation") {
            Text("Real video diffusion runs on your GPU server and can take minutes per clip. Progress below is reported by the server; when it can't tell, the bar stays indeterminate.", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(10.dp)); ModelPicker(vm, "video", "Video model")
            model?.let { m -> Spacer(Modifier.height(6.dp)); MonoLabel("${m.license} · ${licenseClassLabel(m.licenseClass)}") }
        }
        if (scenes.isEmpty()) EmptyState("No scenes yet", "Create a storyboard first — or import a clip from your gallery in the editor.")
        else {
            if (sel > scenes.lastIndex) sel = 0
            SceneSelector(scenes, sel) { sel = it }
            val s = scenes[sel]
            val resolutions = model?.supportedResolutions.orEmpty()
            val effRes = res.takeIf { it in resolutions } ?: Params.pickResolution(model, p.brief.aspectRatio, preferSmall = true) ?: ""
            val frames = Params.framesFor(s.durationS)
            Section("Scene ${sel + 1}: ${s.title}") {
                MonoLabel("Mode"); Spacer(Modifier.height(4.dp))
                Chips(listOf("t2v", "i2v"), mode, { mode = it }, enabled = { m -> model?.modes?.contains(m) == true })
                Text(if (mode == "i2v") "Animates the selected scene image${if (s.selectedImage() == null) " — generate an image first (Assets)." else "."}" else "Generates video from the prompt alone.", style = Type.small, color = reel.muted, modifier = Modifier.padding(top = 4.dp))
                if (mode == "i2v" && s.selectedImage() != null) Box(Modifier.padding(top = 8.dp)) { ImageThumb(vm, s.selectedImage()!!, 96.dp) }
                Spacer(Modifier.height(10.dp)); MonoLabel("Resolution"); Spacer(Modifier.height(4.dp))
                if (resolutions.isEmpty()) Text("Model reports no resolutions.", style = Type.small, color = reel.warn) else Chips(resolutions, effRes, { res = it })
                Spacer(Modifier.height(4.dp)); MonoLabel("${frames} frames · ${Params.WAN_FPS} fps · ${"%.1f".format(frames / 24.0)}s (model fixed frame rate)")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LabeledField("Steps (10-60)", steps, { steps = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), number = true)
                    LabeledField("Seed (blank = random)", seed, { seed = it.filter(Char::isDigit).take(9) }, Modifier.weight(1.4f), number = true)
                }
                Spacer(Modifier.height(10.dp)); LabeledField("Negative prompt", negative, { negative = it })
                Spacer(Modifier.height(12.dp))
                val busy = jobs.any { (it.task == "t2v" || it.task == "i2v") && it.sceneId == s.sceneId && !it.state.terminal }
                EmberButton(if (s.clipPaths.isEmpty()) "Generate clip" else "Regenerate clip", { vm.generateClip(s, mode, effRes, frames, (steps.toIntOrNull() ?: 30).coerceIn(10, 60), seed.toLongOrNull(), negative) }, Modifier.fillMaxWidth(), enabled = !busy)
                JobHint(jobs.filter { it.sceneId == s.sceneId }, "t2v", "i2v")
                if (s.clipPaths.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp)); MonoLabel("Takes — tap to choose (${s.clipSelected + 1}/${s.clipPaths.size})"); Spacer(Modifier.height(4.dp))
                    Chips(s.clipPaths.indices.map { "Take ${it + 1}" }, "Take ${s.clipSelected + 1}", { n -> vm.mutate { cur -> cur.copy(scenes = cur.scenes.mapIndexed { k, sc -> if (k == sel) sc.copy(clipSelected = n.removePrefix("Take ").toInt() - 1) else sc }) } })
                    Spacer(Modifier.height(8.dp))
                    key(s.selectedClip()) { Monitor(aspect = (res.ifBlank { effRes }).split("x").let { (it.getOrNull(0)?.toFloatOrNull() ?: 16f) / (it.getOrNull(1)?.toFloatOrNull() ?: 9f) }) { VideoPlayer(vm.fileUri(s.selectedClip()!!), Modifier.fillMaxSize()) } }
                }
            }
        }
        Hairline()
        Section("Import your own clip") {
            GhostButton("Pick a video from gallery", { clipPicker.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) })
            Text("Imported clips go straight onto the editor timeline. They stay on this phone unless you render on a server.", style = Type.small, color = reel.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// ---------------------------------------------------------------- Audio
@Composable
fun AudioStage(vm: AppViewModel, p: Project, jobs: List<Job>) {
    val voices by vm.voices.collectAsState()
    var speed by rememberSaveable { mutableStateOf("1.0") }
    var kind by remember { mutableStateOf("music") }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importAudio(u, kind) }
    val usable = voices.filter { it.supported }
    StageScroll {
        Section("Narration") {
            ModelPicker(vm, "tts", "Speech model"); Spacer(Modifier.height(10.dp))
            MonoLabel("Voice"); Spacer(Modifier.height(4.dp))
            if (usable.isEmpty()) Text("No voices reported by the server.", style = Type.small, color = reel.warn)
            else { Chips(usable.map { it.id }, p.brief.voice, { v -> vm.mutate { it.copy(brief = it.brief.copy(voice = v)) } }); usable.firstOrNull { it.id == p.brief.voice }?.let { MonoLabel("${it.language} · ${it.gender}", Modifier.padding(top = 4.dp)) } }
            Spacer(Modifier.height(10.dp)); LabeledField("Speed (0.5 – 2.0)", speed, { speed = it.filter { c -> c.isDigit() || c == '.' }.take(4) }, number = true)
            Spacer(Modifier.height(10.dp))
            val sp = (speed.toDoubleOrNull() ?: 1.0).coerceIn(0.5, 2.0)
            GhostButton("Narrate all scenes", { p.scenes.filter { it.narration.isNotBlank() }.forEach { vm.generateNarration(it, p.brief.voice, sp) } }, enabled = p.scenes.any { it.narration.isNotBlank() })
        }
        if (p.scenes.isEmpty()) EmptyState("No scenes", "Narration is generated per scene from the storyboard text.")
        p.scenes.forEachIndexed { i, s ->
            Hairline()
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("${i + 1}. ${s.title}", style = Type.body, color = reel.ink); Text(s.narration.ifBlank { "(no narration text)" }, style = Type.small, color = reel.muted, maxLines = 2) }
                    GhostButton(if (s.narrationPath == null) "Narrate" else "Redo", { vm.generateNarration(s, p.brief.voice, (speed.toDoubleOrNull() ?: 1.0).coerceIn(0.5, 2.0)) }, enabled = s.narration.isNotBlank() && jobs.none { it.task == "tts" && it.sceneId == s.sceneId && !it.state.terminal })
                }
                JobHint(jobs.filter { it.sceneId == s.sceneId }, "tts")
                if (s.narrationPath != null) MonoLabel("narration ready · ${fmtTime(s.narrationDurationMs)}", color = reel.ok)
            }
        }
        Hairline()
        Section("Import audio") {
            Text("Bring your own narration, music or sound effects (from Files). This app does not download or generate copyrighted music; open music-generation models with usable licences are not included.", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("narration", "music", "sfx").forEach { k -> GhostButton("+ $k", { kind = k; audioPicker.launch(arrayOf("audio/*")) }) }
            }
            p.timeline.audio.forEach { a -> MonoLabel("${a.kind} · ${a.label} · ${fmtTime(a.sourceDurationMs)}", Modifier.padding(top = 6.dp)) }
        }
    }
}
