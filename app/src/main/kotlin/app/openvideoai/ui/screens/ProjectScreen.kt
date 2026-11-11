package app.openvideoai.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.openvideoai.data.api.Job
import app.openvideoai.domain.*
import app.openvideoai.ui.*
import app.openvideoai.ui.components.*
import app.openvideoai.ui.theme.Type
import app.openvideoai.ui.theme.reel

@Composable
fun ProjectScreen(vm: AppViewModel) {
    val p by vm.project.collectAsState()
    val project = p ?: return
    val jobs by vm.jobs.collectAsState()
    var stage by rememberSaveable { mutableStateOf("brief") }
    val mine = jobs.values.filter { it.projectId == project.id }
    val activeCount = mine.count { !it.state.terminal }
    val stages = listOf(
        Stage("brief", "Brief", project.brief.idea.isNotBlank()), Stage("script", "Script", project.script != null),
        Stage("storyboard", "Storyboard", project.scenes.isNotEmpty()), Stage("assets", "Assets", project.scenes.any { it.imagePaths.isNotEmpty() }),
        Stage("clips", "Clips", project.scenes.any { it.clipPaths.isNotEmpty() }), Stage("audio", "Audio", project.scenes.any { it.narrationPath != null } || project.timeline.audio.isNotEmpty()),
        Stage("edit", "Edit", project.timeline.clips.isNotEmpty()), Stage("export", "Export", project.exportedFiles.isNotEmpty()),
    )
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable(onClickLabel = "Back to projects") { vm.close() }, contentAlignment = Alignment.Center) { Text("‹", style = Type.display, color = reel.ink) }
            Text(project.name, style = Type.title, color = reel.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (activeCount > 0) { StatusDot(reel.ember, pulse = true); Spacer(Modifier.width(6.dp)); MonoLabel("$activeCount running", color = reel.ember) }
        }
        StageRail(stages, stage, { stage = it })
        Hairline()
        val last = mine.filter { it.state.active }.maxByOrNull { it.created }
        if (last != null) Column { HonestProgress(last.progress?.toFloat()); Text("${taskLabel(last.task)}: ${last.message}", style = Type.mono, color = reel.muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        Box(Modifier.weight(1f)) {
            when (stage) {
                "brief" -> BriefStage(vm, project, next = { stage = "script" })
                "script" -> ScriptStage(vm, project, mine, next = { stage = "storyboard" })
                "storyboard" -> StoryboardStage(vm, project, mine, next = { stage = "assets" })
                "assets" -> AssetsStage(vm, project, mine)
                "clips" -> ClipsStage(vm, project, mine)
                "audio" -> AudioStage(vm, project, mine)
                "edit" -> EditorStage(vm, project)
                "export" -> ExportStage(vm, project)
            }
        }
    }
}

@Composable
fun StageScroll(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), content = content)

@Composable
fun JobHint(jobs: List<Job>, vararg tasks: String) {
    val j = jobs.filter { it.task in tasks }.maxByOrNull { it.created } ?: return
    if (j.state == JobStatus.FAILED) Text("Last attempt failed: ${j.error ?: "unknown error"}", style = Type.small, color = reel.err, modifier = Modifier.padding(vertical = 4.dp))
    else if (!j.state.terminal) Text(if (j.state == JobStatus.WAITING) "Waiting in queue${j.queuePosition?.let { " (#$it)" } ?: ""}…" else j.message, style = Type.small, color = reel.ember, modifier = Modifier.padding(vertical = 4.dp))
}

// ---------------------------------------------------------------- Brief + references
@Composable
fun BriefStage(vm: AppViewModel, p: Project, next: () -> Unit) {
    val b = p.brief
    fun set(n: Brief) = vm.mutate { it.copy(brief = n) }
    val voices by vm.voices.collectAsState()
    val pick = { kind: String -> kind }
    var refKind by remember { mutableStateOf("character") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.importReference(uri, refKind) }
    StageScroll {
        Section("Your video") {
            LabeledField("Idea", b.idea, { set(b.copy(idea = it)) }, lines = 3)
            Spacer(Modifier.height(10.dp)); LabeledField("Topic", b.topic, { set(b.copy(topic = it)) })
            Spacer(Modifier.height(10.dp)); LabeledField("Audience", b.audience, { set(b.copy(audience = it)) })
            Spacer(Modifier.height(10.dp)); LabeledField("Language", b.language, { set(b.copy(language = it)) })
            Spacer(Modifier.height(10.dp)); LabeledField("Visual style", b.style, { set(b.copy(style = it)) })
            Spacer(Modifier.height(10.dp)); LabeledField("Platform", b.platform, { set(b.copy(platform = it)) })
            Spacer(Modifier.height(10.dp)); LabeledField("Extra instructions", b.instructions, { set(b.copy(instructions = it)) }, lines = 2)
            Spacer(Modifier.height(12.dp)); MonoLabel("Workflow"); Spacer(Modifier.height(4.dp)); Chips(Workflow.all, b.workflow, { set(b.copy(workflow = it)) })
            Spacer(Modifier.height(12.dp)); MonoLabel("Length (seconds)"); Spacer(Modifier.height(4.dp)); Chips(listOf("10", "15", "30", "60", "90", "120"), "${b.durationS}", { set(b.copy(durationS = it.toInt())) })
            Spacer(Modifier.height(12.dp)); MonoLabel("Frame"); Spacer(Modifier.height(4.dp)); Chips(listOf("16:9", "9:16", "1:1", "4:5"), b.aspectRatio, { set(b.copy(aspectRatio = it)) })
        }
        Hairline()
        Section("Voice") {
            val usable = voices.filter { it.supported }
            if (usable.isEmpty()) Text("Voices appear once a server with a speech model is connected.", style = Type.small, color = reel.muted)
            else { Chips(usable.map { it.id }, b.voice, { set(b.copy(voice = it)) }); Spacer(Modifier.height(4.dp)); usable.firstOrNull { it.id == b.voice }?.let { MonoLabel("${it.language} · ${it.gender}") } }
        }
        Hairline()
        Section("Consistency references") {
            Text("Character / style / environment images and a palette are stored with the project and folded into prompts. They do not guarantee a consistent character: the video model only conditions on a single start image (image→video).", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(8.dp))
            listOf("character" to p.references.characterImages, "style" to p.references.styleImages, "environment" to p.references.environmentImages).forEach { (k, l) ->
                Row(verticalAlignment = Alignment.CenterVertically) { MonoLabel("$k references (${l.size})", Modifier.weight(1f)); GhostButton("Add image", { refKind = k; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) }
                if (l.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) { items(l) { ImageThumb(vm, it, 72.dp) } }
            }
            Spacer(Modifier.height(10.dp))
            LabeledField("Visual identity", p.references.visualIdentity, { v -> vm.mutate { it.copy(references = it.references.copy(visualIdentity = v)) } }, hint = "e.g. soft watercolour, teal and amber, 35mm grain")
            Spacer(Modifier.height(10.dp))
            LabeledField("Colour palette (hex, comma separated)", p.references.palette.joinToString(", "), { v -> vm.mutate { it.copy(references = it.references.copy(palette = v.split(",").map { s -> s.trim() }.filter { s -> s.matches(Regex("#[0-9A-Fa-f]{6}")) })) } }, hint = "#0D0C0B, #FFB347")
        }
        Box(Modifier.padding(16.dp)) { EmberButton("Continue to script", next, Modifier.fillMaxWidth()) }
    }
}

@Composable
fun ImageThumb(vm: AppViewModel, rel: String, size: androidx.compose.ui.unit.Dp, selected: Boolean = false, onClick: (() -> Unit)? = null) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, rel) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }; android.graphics.BitmapFactory.decodeFile(vm.assetFile(rel).path, o)?.asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).border(if (selected) 2.dp else 1.dp, if (selected) reel.ember else reel.line, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)).let { if (onClick != null) it.clickable { onClick() } else it }, contentAlignment = Alignment.Center) {
        bmp?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: MonoLabel("…")
    }
}

// ---------------------------------------------------------------- Script
@Composable
fun ScriptStage(vm: AppViewModel, p: Project, jobs: List<Job>, next: () -> Unit) {
    val s = p.script
    fun set(n: Script) = vm.mutate { it.copy(script = n) }
    StageScroll {
        Section("Script", trailing = { MonoLabel(vm.model("llm")?.name ?: "no LLM") }) {
            Text("The language model writes the script and scene plan. Edit anything before continuing.", style = Type.small, color = reel.muted)
            Spacer(Modifier.height(10.dp))
            val busy = jobs.any { it.task == "script" && !it.state.terminal }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton(if (s == null) "Generate script" else "Regenerate", { vm.generateScript() }, enabled = !busy)
                if (s == null) GhostButton("Skip to storyboard", next)
            }
            JobHint(jobs, "script")
        }
        if (s == null) EmptyState("No script yet", "Generate one from your brief, or go straight to the storyboard.")
        else Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LabeledField("Title", s.title, { set(s.copy(title = it)) })
            LabeledField("Hook", s.hook, { set(s.copy(hook = it)) }, lines = 2)
            LabeledField("Introduction", s.introduction, { set(s.copy(introduction = it)) }, lines = 3)
            s.sections.forEachIndexed { i, sec ->
                Hairline(); MonoLabel("Section ${i + 1}")
                LabeledField("Heading", sec.heading, { v -> set(s.copy(sections = s.sections.toMutableList().also { it[i] = sec.copy(heading = v) })) })
                LabeledField("Narration", sec.narration, { v -> set(s.copy(sections = s.sections.toMutableList().also { it[i] = sec.copy(narration = v) })) }, lines = 3)
                LabeledField("Scene description", sec.sceneDescription, { v -> set(s.copy(sections = s.sections.toMutableList().also { it[i] = sec.copy(sceneDescription = v) })) }, lines = 2)
            }
            Hairline()
            LabeledField("Ending", s.ending, { set(s.copy(ending = it)) }, lines = 2)
            LabeledField("Call to action", s.callToAction ?: "", { set(s.copy(callToAction = it.ifBlank { null })) })
            EmberButton("Continue to storyboard", next, Modifier.fillMaxWidth())
        }
    }
}

// ---------------------------------------------------------------- Storyboard
@Composable
fun StoryboardStage(vm: AppViewModel, p: Project, jobs: List<Job>, next: () -> Unit) {
    var sel by rememberSaveable { mutableStateOf(0) }
    val scenes = p.scenes
    if (sel > scenes.lastIndex) sel = scenes.lastIndex.coerceAtLeast(0)
    fun setScene(i: Int, f: (Scene) -> Scene) = vm.mutate { cur -> cur.copy(scenes = cur.scenes.mapIndexed { k, s -> if (k == i) f(s) else s }) }
    StageScroll {
        Section("Storyboard", trailing = { MonoLabel("${scenes.size} scenes · ${"%.0f".format(scenes.sumOf { it.durationS })}s") }) {
            val busy = jobs.any { it.task == "storyboard" && !it.state.terminal }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EmberButton(if (scenes.isEmpty()) "Generate storyboard" else "Regenerate all", { vm.generateStoryboard() }, enabled = !busy)
                GhostButton("Add scene", { vm.mutate { cur -> cur.copy(scenes = cur.scenes + Scene(sceneId = "s${cur.scenes.size + 1}_${vm.newId().take(3)}", title = "New scene", visualPrompt = "")) }; sel = scenes.size })
            }
            JobHint(jobs, "storyboard")
        }
        if (scenes.isEmpty()) EmptyState("No scenes", "Generate a storyboard from your brief or script, or add scenes by hand.")
        else {
            // scene strip
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(scenes.size) { i ->
                    val s = scenes[i]; val on = i == sel
                    Column(Modifier.width(124.dp).height(84.dp).border(1.dp, if (on) reel.ember else reel.line).background(if (on) reel.raised else reel.surface).clickable { sel = i }.padding(8.dp)) {
                        MonoLabel("${i + 1} · ${"%.0f".format(s.durationS)}s", color = if (on) reel.ember else reel.muted)
                        Text(s.title, style = Type.small, color = reel.ink, maxLines = 2)
                    }
                }
            }
            val s = scenes[sel]
            Section("Scene ${sel + 1}") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("↑ Earlier", { vm.mutate { it.copy(scenes = it.scenes.moved(sel, sel - 1)) }; if (sel > 0) sel-- }, enabled = sel > 0)
                    GhostButton("↓ Later", { vm.mutate { it.copy(scenes = it.scenes.moved(sel, sel + 1)) }; if (sel < scenes.lastIndex) sel++ }, enabled = sel < scenes.lastIndex)
                    GhostButton("Delete", { vm.mutate { it.copy(scenes = it.scenes.filterIndexed { k, _ -> k != sel }) } }, danger = true)
                }
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LabeledField("Title", s.title, { v -> setScene(sel) { it.copy(title = v) } })
                    LabeledField("Description", s.description, { v -> setScene(sel) { it.copy(description = v) } }, lines = 2)
                    LabeledField("Narration", s.narration, { v -> setScene(sel) { it.copy(narration = v) } }, lines = 3)
                    LabeledField("Visual prompt", s.visualPrompt, { v -> setScene(sel) { it.copy(visualPrompt = v) } }, lines = 3)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostButton("Enhance prompt with LLM", { vm.enhancePrompt(s.sceneId) }, enabled = s.visualPrompt.isNotBlank() && jobs.none { it.task == "enhance_prompt" && it.sceneId == s.sceneId && !it.state.terminal })
                    }
                    JobHint(jobs.filter { it.sceneId == s.sceneId }, "enhance_prompt")
                    LabeledField("Camera movement", s.cameraMovement, { v -> setScene(sel) { it.copy(cameraMovement = v) } })
                    LabeledField("Subject movement", s.subjectMovement, { v -> setScene(sel) { it.copy(subjectMovement = v) } })
                    LabeledField("Lighting", s.lighting, { v -> setScene(sel) { it.copy(lighting = v) } })
                    LabeledField("Environment", s.environment, { v -> setScene(sel) { it.copy(environment = v) } })
                    LabeledField("Duration target (seconds)", "%.1f".format(s.durationS).trimEnd('0').trimEnd('.'), { v -> v.toDoubleOrNull()?.let { d -> if (d in 1.0..30.0) setScene(sel) { it.copy(durationS = d) } } }, number = true)
                    MonoLabel("Transition into next"); Chips(listOf("cut", "fade", "dissolve", "wipeleft", "slideup"), s.transition, { v -> setScene(sel) { it.copy(transition = v) } })
                    if (s.requiredAssets.isNotEmpty()) { MonoLabel("Required assets"); Text(s.requiredAssets.joinToString(" · "), style = Type.small, color = reel.ink) }
                }
            }
            Box(Modifier.padding(16.dp)) { EmberButton("Continue to assets", next, Modifier.fillMaxWidth()) }
        }
    }
}
