package app.openvideoai.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.openvideoai.OvaiApp
import app.openvideoai.data.api.*
import app.openvideoai.data.api.Job
import app.openvideoai.data.render.DeviceCaps
import app.openvideoai.data.render.DeviceExporter
import app.openvideoai.data.render.ExportState
import app.openvideoai.data.store.ServerConfig
import app.openvideoai.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.*
import java.io.File
import java.util.UUID

sealed class Conn {
    data object Unconfigured : Conn()
    data object Checking : Conn()
    data class Online(val health: Health, val caps: Capabilities) : Conn()
    data class Error(val message: String) : Conn()
}

data class Consent(val what: String, val onAccept: () -> Unit)
data class ExportUi(val running: Boolean = false, val fraction: Float? = null, val message: String = "", val result: File? = null, val error: String? = null)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val ovai = app as OvaiApp
    private val store = ovai.projects
    private val settings = ovai.settings
    private val ctx get() = getApplication<Application>()

    // ---------- server ----------
    val config = MutableStateFlow(settings.load())
    val conn = MutableStateFlow<Conn>(Conn.Unconfigured)
    val models = MutableStateFlow<List<ModelInfo>>(emptyList())
    val voices = MutableStateFlow<List<Voice>>(emptyList())
    val jobs = MutableStateFlow<Map<String, Job>>(emptyMap())
    val wsConnected = MutableStateFlow(false)
    val selectedModel = MutableStateFlow<Map<String, String>>(emptyMap())     // task type -> model id
    val message = MutableStateFlow<String?>(null)                               // transient snackbar text
    val consent = MutableStateFlow<Consent?>(null)
    val themeMode = MutableStateFlow(settings.theme)
    fun setTheme(m: String) { settings.theme = m; themeMode.value = m }
    fun setPreferredRenderer(r: String) { settings.renderer = r }
    fun preferredRenderer() = settings.renderer
    private var client: OvaiClient? = null
    private var eventsJob: kotlinx.coroutines.Job? = null

    // ---------- projects ----------
    val projects = MutableStateFlow<List<Project>>(emptyList())
    val project = MutableStateFlow<Project?>(null)
    val history = MutableStateFlow(History(Timeline()))
    val exportUi = MutableStateFlow(ExportUi())
    val downloads = MutableStateFlow<Set<String>>(emptySet())
    private var exportJob: kotlinx.coroutines.Job? = null

    init {
        refreshProjects()
        if (config.value.url.isNotBlank()) connect()
    }

    fun toast(s: String?) { message.value = s }
    fun isLocalServer() = (ServerUrlPolicy.check(config.value.url) as? ServerUrlPolicy.Result.Ok)?.isLocal == true
    fun jobsFor(projectId: String) = jobs.value.values.filter { it.projectId == projectId }.sortedByDescending { it.created }

    // ================= connection =================
    /** Validates + stores the server config, then tests it. */
    fun saveConfig(url: String, token: String, onResult: (String?) -> Unit = {}) {
        when (val r = ServerUrlPolicy.check(url)) {
            is ServerUrlPolicy.Result.Rejected -> onResult(r.reason)
            is ServerUrlPolicy.Result.Ok -> {
                val newCfg = config.value.copy(url = r.normalized, token = token.trim(), mediaUploadAcknowledged = if (r.normalized != config.value.url) false else config.value.mediaUploadAcknowledged)
                settings.save(newCfg); config.value = newCfg; connect(); onResult(null)
            }
        }
    }

    fun connect() {
        val cfg = config.value
        eventsJob?.cancel(); client = null
        if (cfg.url.isBlank()) { conn.value = Conn.Unconfigured; return }
        val c = OvaiClient(cfg.url, cfg.token); client = c
        conn.value = Conn.Checking
        viewModelScope.launch {
            try {
                val health = c.health()
                if (health.apiVersion != 1) { conn.value = Conn.Error("Incompatible server: API version ${health.apiVersion}, this app needs 1"); return@launch }
                val caps = c.capabilities()          // 401 here => token wrong
                conn.value = Conn.Online(health, caps)
                models.value = c.models()
                autoSelectModels()
                runCatching { voices.value = c.voices().voices }
                syncJobs(); startEvents(c)
            } catch (e: Exception) { conn.value = Conn.Error(friendly(e)) }
        }
    }

    private fun friendly(e: Exception): String = when (e) {
        is ApiException -> e.message ?: "Server error"
        is java.net.UnknownHostException -> "Cannot find that server. Check the address."
        is java.net.SocketTimeoutException, is java.net.ConnectException -> "Cannot reach the server. Is it running and on the same network?"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun autoSelectModels() {
        val cur = selectedModel.value.toMutableMap()
        models.value.groupBy { it.taskType }.forEach { (t, l) ->
            val usable = l.filter { it.installed && it.compatibility.status == "compatible" }
            if (cur[t] == null || usable.none { it.id == cur[t] }) usable.sortedWith(compareBy({ it.mock }, { !it.recommended })).firstOrNull()?.let { cur[t] = it.id }
        }
        selectedModel.value = cur
    }
    fun selectModel(type: String, id: String) { selectedModel.value = selectedModel.value + (type to id) }
    fun model(type: String): ModelInfo? = selectedModel.value[type]?.let { id -> models.value.firstOrNull { it.id == id } }

    private suspend fun syncJobs() {
        val c = client ?: return
        runCatching { c.jobs().jobs }.onSuccess { l -> jobs.value = l.associateBy { it.id }; reconcile() }
    }

    private fun startEvents(c: OvaiClient) {
        eventsJob?.cancel()
        eventsJob = viewModelScope.launch {
            var backoff = 1000L
            while (isActive) {
                c.events().collect { ev ->
                    when (ev) {
                        WsEvent.Connected -> { wsConnected.value = true; backoff = 1000L; syncJobs() }      // resync: events may have been missed while offline
                        is WsEvent.Disconnected -> wsConnected.value = false
                        is WsEvent.JobUpdate -> onJob(ev.job)
                    }
                }
                wsConnected.value = false
                delay(backoff); backoff = (backoff * 2).coerceAtMost(15_000)
                runCatching { c.health() }.onSuccess { if (conn.value is Conn.Error) connect() }
            }
        }
    }

    private fun onJob(j: Job) {
        val old = jobs.value[j.id]
        if (old != null && !old.state.accepts(j.state)) return        // stale / out-of-order event
        jobs.value = jobs.value + (j.id to j)
        if (j.state == JobStatus.COMPLETED) viewModelScope.launch { applyResult(j) }
    }

    fun clearServer() { eventsJob?.cancel(); client = null; settings.clear(); config.value = ServerConfig(); conn.value = Conn.Unconfigured; models.value = emptyList(); jobs.value = emptyMap(); wsConnected.value = false }
    fun refreshServerInfo() { if (client != null) connect() }

    fun cancelJob(id: String) = launchApi { client!!.cancel(id).also { onJob(it) } }
    fun retryJob(id: String) = launchApi { client!!.retry(id).also { onJob(it) } }
    fun deleteJob(id: String) = launchApi { client!!.deleteJob(id); jobs.value = jobs.value - id }
    fun unloadModel(id: String) = launchApi { client!!.unload(id); toast("Model unloaded from GPU") }

    private fun launchApi(block: suspend () -> Unit) { viewModelScope.launch { try { block() } catch (e: Exception) { toast(friendly(e)) } } }

    // ================= projects =================
    fun refreshProjects() { projects.value = store.list() }

    fun createProject(name: String, brief: Brief): Project {
        val p = store.create(name).copy(brief = brief); store.save(p); refreshProjects(); open(p.id); return p
    }

    fun open(id: String) { store.load(id)?.let { project.value = it; history.value = History(it.timeline); reconcileLater() } }
    fun close() { project.value = null; refreshProjects() }
    fun deleteProject(id: String) { if (project.value?.id == id) project.value = null; store.delete(id); refreshProjects() }

    fun mutate(f: (Project) -> Project) {
        val p = project.value ?: return
        val n = f(p); project.value = n; store.save(n)
    }
    fun assetFile(rel: String): File = store.resolve(project.value!!.id, rel)
    fun projectBytes(id: String) = store.usedBytes(id)
    fun fileUri(rel: String): Uri = Uri.fromFile(assetFile(rel))

    // timeline edits go through History for undo/redo
    fun editTimeline(f: (Timeline) -> Timeline) {
        val next = history.value.push(f(history.value.current))
        if (next === history.value) return
        history.value = next; mutate { it.copy(timeline = next.current) }
    }
    fun undo() { history.value = history.value.undo(); mutate { it.copy(timeline = history.value.current) } }
    fun redo() { history.value = history.value.redo(); mutate { it.copy(timeline = history.value.current) } }

    // ================= generation =================
    private fun needClient(): OvaiClient? { if (client == null || conn.value !is Conn.Online) { toast("Connect to an inference server first (Settings)"); return null }; return client }

    private fun submit(task: String, modelType: String, sceneId: String?, params: JsonObject, label: String) {
        val c = needClient() ?: return; val p = project.value ?: return
        val m = model(modelType) ?: run { toast("No installed $modelType model is available on the server"); return }
        viewModelScope.launch {
            try { onJob(c.submit(SubmitJob(task, m.id, p.id, sceneId, params))); toast("Queued: $label") } catch (e: Exception) { toast(friendly(e)) }
        }
    }

    fun generateScript() { val p = project.value ?: return; if (p.brief.idea.isBlank()) { toast("Describe your video idea first"); return }; submit("script", "llm", null, Params.script(p.brief), "script") }
    fun generateStoryboard() { val p = project.value ?: return; if (p.brief.idea.isBlank()) { toast("Describe your video idea first"); return }; submit("storyboard", "llm", null, Params.storyboard(p.brief, p.script), "storyboard") }
    fun enhancePrompt(sceneId: String) { val s = project.value?.scenes?.firstOrNull { it.sceneId == sceneId } ?: return; submit("enhance_prompt", "llm", sceneId, buildJsonObject { put("prompt", s.visualPrompt); put("max_new_tokens", 400) }, "prompt") }

    fun generateImages(sceneId: String?, prompt: String, count: Int = 1, steps: Int = 30, negative: String = "", seed: Long? = null) {
        val p = project.value ?: return
        val m = model("image"); val res = Params.pickResolution(m, p.brief.aspectRatio) ?: run { toast("The selected image model has no supported resolution"); return }
        submit("t2i", "image", sceneId, Params.image(prompt, res, steps, seed, negative, count), "image")
    }

    fun generateThumbnails() { val p = project.value ?: return; generateImages(null, "${p.brief.idea}, ${p.brief.style} style, eye-catching video thumbnail", 2) }

    fun generateClip(scene: Scene, mode: String, resolution: String? = null, frames: Int? = null, steps: Int = 30, seed: Long? = null, negative: String = "") {
        val p = project.value ?: return; val c = needClient() ?: return
        val m = model("video"); val res = resolution ?: Params.pickResolution(m, p.brief.aspectRatio, preferSmall = true)
        val nf = frames ?: Params.framesFor(scene.durationS)
        val img = scene.selectedImage()
        val problems = Params.checkVideo(m, mode, res, nf, mode == "i2v" && img != null)
        if (problems.isNotEmpty()) { toast(problems.first()); return }
        val prompt = Params.scenePrompt(scene, p.brief, p.references)
        val go = { imageId: String? -> submit(mode, "video", scene.sceneId, Params.video(prompt, res!!, nf, steps, seed, negative, imageId), "${if (mode == "i2v") "image→video" else "video"} · ${scene.title}") }
        if (mode == "i2v") withUploadConsent("Scene image \"${scene.title}\"") {
            viewModelScope.launch { try { go(c.upload(assetFile(img!!), "image/png").uploadId) } catch (e: Exception) { toast(friendly(e)) } }
        } else go(null)
    }

    fun generateNarration(scene: Scene, voice: String = project.value?.brief?.voice ?: "af_heart", speed: Double = 1.0) {
        if (scene.narration.isBlank()) { toast("Scene has no narration text"); return }
        submit("tts", "tts", scene.sceneId, Params.tts(scene.narration, voice, speed), "narration · ${scene.title}")
    }

    /** Uploading user media to a server that is not on the local network needs explicit, remembered consent. */
    fun withUploadConsent(what: String, proceed: () -> Unit) {
        if (isLocalServer() || config.value.mediaUploadAcknowledged) { proceed(); return }
        consent.value = Consent(what) { val c = config.value.copy(mediaUploadAcknowledged = true); settings.save(c); config.value = c; proceed() }
    }

    // ---------- applying finished jobs ----------
    private fun reconcileLater() { viewModelScope.launch { reconcile() } }
    private suspend fun reconcile() { val p = project.value ?: return; jobs.value.values.filter { it.projectId == p.id && it.state == JobStatus.COMPLETED }.forEach { applyResult(it) } }

    private val applying = mutableSetOf<String>()
    private suspend fun applyResult(j: Job) {
        val p = project.value ?: return
        if (j.projectId != p.id || j.id in p.appliedJobs || !applying.add(j.id)) return
        val c = client ?: run { applying.remove(j.id); return }
        try {
            when (j.task) {
                "script" -> { val s = ApiJson.decodeFromJsonElement(Script.serializer(), j.result); mutate { it.copy(script = s) } }
                "storyboard" -> {
                    val sb = ApiJson.decodeFromJsonElement(Storyboard.serializer(), j.result)
                    mutate { cur -> cur.copy(name = if (cur.name == "Untitled video" || cur.name.isBlank()) sb.title.ifBlank { cur.name } else cur.name, scenes = sb.scenes.map { n -> cur.scenes.firstOrNull { it.sceneId == n.sceneId && it.title == n.title }?.let { n.copy(imagePaths = it.imagePaths, clipPaths = it.clipPaths, narrationPath = it.narrationPath) } ?: n }) }
                }
                "enhance_prompt" -> { val txt = j.result["prompt"]?.jsonPrimitive?.contentOrNull; if (txt != null && j.sceneId != null) mutate { cur -> cur.copy(scenes = cur.scenes.map { if (it.sceneId == j.sceneId) it.copy(visualPrompt = txt) else it }) } }
                "t2i", "t2v", "i2v", "tts" -> {
                    val saved = j.outputs.map { name -> val rel = "assets/${j.id}_$name"; downloads.value += j.id; c.download(j.id, name, assetFile(rel)); rel }
                    downloads.value -= j.id
                    mutate { cur ->
                        when (j.task) {
                            "t2i" -> if (j.sceneId == null) cur.copy(thumbnails = cur.thumbnails + saved)
                                     else cur.copy(scenes = cur.scenes.map { if (it.sceneId == j.sceneId) it.copy(imagePaths = it.imagePaths + saved, imageSelected = it.imagePaths.size) else it })
                            "tts" -> { val dur = ((j.result["duration_s"]?.jsonPrimitive?.doubleOrNull ?: 0.0) * 1000).toLong()
                                cur.copy(scenes = cur.scenes.map { if (it.sceneId == j.sceneId) it.copy(narrationPath = saved.first(), narrationDurationMs = dur) else it }) }
                            else -> cur.copy(scenes = cur.scenes.map { if (it.sceneId == j.sceneId) it.copy(clipPaths = it.clipPaths + saved, clipSelected = it.clipPaths.size) else it })
                        }
                    }
                }
                "compose" -> { val rel = "exports/server_${j.id}.mp4"; downloads.value += j.id; c.download(j.id, "final.mp4", assetFile(rel)); downloads.value -= j.id; mutate { it.copy(exportedFiles = it.exportedFiles + rel) }; exportUi.value = ExportUi(result = assetFile(rel)) }
            }
            mutate { it.copy(appliedJobs = it.appliedJobs + j.id) }
        } catch (e: Exception) { downloads.value -= j.id; toast("Could not apply ${j.task} result: ${friendly(e)}") }
        finally { applying.remove(j.id) }
    }

    // ================= assets / import =================
    private fun displayName(uri: Uri): String = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "import"

    /** Imports a user-picked file (Photo Picker / SAF Uri) into app-private project storage. */
    fun importUri(uri: Uri): String? {
        val p = project.value ?: return null
        return runCatching { store.importAsset(p.id, ctx.contentResolver.openInputStream(uri)!!, displayName(uri)) }.onFailure { toast("Import failed: ${it.message}") }.getOrNull()
    }
    fun durationMs(rel: String): Long = runCatching { android.media.MediaMetadataRetriever().use { r -> r.setDataSource(assetFile(rel).path); r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() } }.getOrDefault(0)

    fun importVideoAsClip(uri: Uri) {
        val rel = importUri(uri) ?: return; val d = durationMs(rel)
        if (d <= 0) { toast("That file does not look like a playable video"); return }
        editTimeline { TimelineOps.add(it, TlClip(newId(), rel, rel.substringAfterLast('/'), d)) }
    }
    fun importAudio(uri: Uri, kind: String) {
        val rel = importUri(uri) ?: return; val d = durationMs(rel)
        if (d <= 0) { toast("That file does not look like playable audio"); return }
        editTimeline { TimelineOps.addAudio(it, TlAudio(newId(), rel, rel.substringAfterLast('/'), kind, d, volume = if (kind == "music") 0.35f else 1f)) }
    }
    fun importReference(uri: Uri, kind: String) {
        val rel = importUri(uri) ?: return
        mutate { it.copy(references = when (kind) { "character" -> it.references.copy(characterImages = it.references.characterImages + rel); "style" -> it.references.copy(styleImages = it.references.styleImages + rel); else -> it.references.copy(environmentImages = it.references.environmentImages + rel) }) }
    }

    fun newId() = UUID.randomUUID().toString().take(8)

    /** Lays the generated scene clips + narration onto the timeline (replacing it). */
    fun assembleTimeline() {
        val p = project.value ?: return
        val clips = p.scenes.mapNotNull { s -> s.selectedClip()?.let { rel -> TlClip(newId(), rel, s.title, durationMs(rel).coerceAtLeast(500), transition = "cut").let { c -> c.copy(transition = if (s.transition in setOf("fade", "dissolve", "fadeblack")) "fade" else "cut") } } }
            .mapIndexed { i, c -> if (i == 0) c.copy(transition = "cut") else c }
        if (clips.isEmpty()) { toast("Generate or import at least one clip first"); return }
        var tl = Timeline(clips = clips)
        val subs = mutableListOf<TlSubtitle>()
        p.scenes.forEachIndexed { i, s ->
            val clipIdx = clips.indexOfFirst { it.label == s.title }.takeIf { it >= 0 } ?: return@forEachIndexed
            val start = tl.clipStartMs(clipIdx, overlapping = false)
            s.narrationPath?.let { np -> tl = TimelineOps.addAudio(tl, TlAudio(newId(), np, "Narration · ${s.title}", "narration", s.narrationDurationMs.coerceAtLeast(durationMs(np)), startMs = start)) }
            if (s.narration.isNotBlank()) subs += Params.subtitlesFromNarration(s.narration, start, (s.narrationDurationMs.takeIf { it > 0 } ?: clips[clipIdx].durationMs))
        }
        tl = tl.copy(subtitles = subs)
        editTimeline { tl }
        toast("Timeline assembled: ${clips.size} clips")
    }

    /** Rebuilds subtitle lines from the scene narration, placed at each scene's clip start. */
    fun assembleTimelineSubtitlesOnly() {
        val p = project.value ?: return; val tl = p.timeline
        val subs = mutableListOf<TlSubtitle>()
        p.scenes.forEach { s ->
            val i = tl.clips.indexOfFirst { it.label == s.title }.takeIf { it >= 0 } ?: return@forEach
            if (s.narration.isNotBlank()) subs += Params.subtitlesFromNarration(s.narration, tl.clipStartMs(i, false), s.narrationDurationMs.takeIf { it > 0 } ?: tl.clips[i].durationMs)
        }
        editTimeline { it.copy(subtitles = subs) }
    }

    fun forgetConsent() { val c = config.value.copy(mediaUploadAcknowledged = false); settings.save(c); config.value = c }

    // ================= export =================
    fun renderCaps(r: Renderer): RenderCapabilities = when (r) {
        Renderer.DEVICE -> DeviceCaps.detect(sourceFps = 24)
        Renderer.SERVER -> (conn.value as? Conn.Online)?.caps?.export?.let { e ->
            RenderCapabilities(e.heights, e.fps, e.aspects, e.transitions, e.subtitles, 100_000, "Server FFmpeg ${e.ffmpeg?.version.orEmpty()}")
        } ?: RenderCapabilities(emptyList(), emptyList(), emptyList(), listOf("cut"), false, 0, "Not connected")
    }

    fun setExport(f: (ExportSettings) -> ExportSettings) = mutate { it.copy(export = f(it.export)) }

    fun startExport() {
        val p = project.value ?: return
        val s = p.export; val r = Renderer.valueOf(s.renderer)
        val problems = ExportValidation.validate(s, renderCaps(r))
        if (problems.isNotEmpty()) { exportUi.value = ExportUi(error = problems.first()); return }
        if (p.timeline.clips.isEmpty()) { exportUi.value = ExportUi(error = "The timeline is empty"); return }
        if (r == Renderer.DEVICE) exportOnDevice(p) else exportOnServer(p)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun exportOnDevice(p: Project) {
        val out = File(store.exportsDir(p.id), "export_${System.currentTimeMillis()}.mp4")
        exportUi.value = ExportUi(running = true, message = "Rendering on this device")
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            DeviceExporter(ctx) { assetFile(it) }.export(p.timeline, p.export, out).collect { st ->
                when (st) {
                    is ExportState.Progress -> exportUi.value = ExportUi(true, st.fraction, "Rendering on this device")
                    is ExportState.Done -> { exportUi.value = ExportUi(result = st.file); mutate { it.copy(exportedFiles = it.exportedFiles + "exports/${st.file.name}") } }
                    is ExportState.Failed -> exportUi.value = ExportUi(error = st.message)
                    ExportState.Cancelled -> exportUi.value = ExportUi(error = "Export cancelled")
                }
            }
        }
    }

    private fun exportOnServer(p: Project) {
        val c = needClient() ?: return
        val tl = p.timeline; val s = p.export
        withUploadConsent("All timeline clips and audio (${tl.clips.size} clips, ${tl.audio.size} audio tracks)") {
            exportUi.value = ExportUi(running = true, message = "Uploading media to the server")
            exportJob = viewModelScope.launch {
                try {
                    val ids = mutableMapOf<String, String>()
                    for (rel in (tl.clips.map { it.path } + tl.audio.map { it.path }).distinct()) ids[rel] = c.upload(assetFile(rel)).uploadId
                    val timeline = buildJsonObject {
                        put("aspect", s.aspect); put("height", s.height); put("fps", s.fps); put("crf", s.crf); put("audio_bitrate_k", s.audioBitrateKbps)
                        putJsonArray("clips") { tl.clips.forEach { cl -> addJsonObject { put("source", "upload:${ids[cl.path]}"); put("trim_start", cl.trimStartMs / 1000.0); put("trim_end", cl.trimEndMs / 1000.0); put("speed", cl.speed.toDouble()); put("transition", cl.transition); put("transition_s", cl.transitionMs / 1000.0); put("rotate", cl.rotate)
                            cl.crop?.let { putJsonArray("crop") { add(it.x); add(it.y); add(it.w); add(it.h) } } } } }
                        putJsonArray("audio") { tl.audio.forEach { a -> addJsonObject { put("source", "upload:${ids[a.path]}"); put("start", a.startMs / 1000.0); put("volume", a.volume.toDouble()); put("fade_in", a.fadeInMs / 1000.0); put("fade_out", a.fadeOutMs / 1000.0) } } }
                        putJsonArray("subtitles") { tl.subtitles.forEach { sub -> addJsonObject { put("start", sub.startMs / 1000.0); put("end", sub.endMs / 1000.0); put("text", sub.text) } } }
                    }
                    val job = c.submit(SubmitJob("compose", "ffmpeg-compose", p.id, null, buildJsonObject { put("timeline", timeline) }))
                    onJob(job); exportUi.value = ExportUi(running = true, message = "Rendering on the server (see Queue)")
                    jobs.map { it[job.id] }.filterNotNull().first { it.state.terminal }.let { j ->
                        exportUi.value = when (j.state) { JobStatus.COMPLETED -> ExportUi(running = true, message = "Downloading"); JobStatus.CANCELLED -> ExportUi(error = "Server render cancelled"); else -> ExportUi(error = j.error ?: "Server render failed") }
                    }
                    // success: applyResult downloads final.mp4 and publishes exportUi.result
                } catch (e: CancellationException) { throw e } catch (e: Exception) { exportUi.value = ExportUi(error = friendly(e)) }
            }
        }
    }

    fun cancelExport() { exportJob?.cancel(); exportUi.value.let { if (it.running) exportUi.value = ExportUi(error = "Export cancelled") }
        jobs.value.values.firstOrNull { it.task == "compose" && it.state.canCancel && it.projectId == project.value?.id }?.let { cancelJob(it.id) } }

    fun deleteExport(rel: String) { runCatching { assetFile(rel).delete() }; mutate { it.copy(exportedFiles = it.exportedFiles - rel) } }
}
