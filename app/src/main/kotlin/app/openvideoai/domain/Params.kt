package app.openvideoai.domain

import app.openvideoai.data.api.ApiJson
import app.openvideoai.data.api.ModelInfo
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/** Builds server job parameters. The server stays authoritative for validation; these checks give early, readable errors. */
object Params {
    const val WAN_FPS = 24

    fun briefJson(b: Brief): JsonObject = ApiJson.encodeToJsonElement(Brief.serializer(), b).jsonObject

    fun script(b: Brief, maxTokens: Int = 2048) = buildJsonObject { put("brief", briefJson(b)); put("max_new_tokens", maxTokens) }

    fun storyboard(b: Brief, script: Script?, maxTokens: Int = 3072) = buildJsonObject {
        put("brief", briefJson(b))
        if (script != null) put("script", ApiJson.encodeToJsonElement(Script.serializer(), script))
        put("max_new_tokens", maxTokens)
    }

    /** Scene -> single self-contained generation prompt (style + references + camera + lighting). */
    fun scenePrompt(scene: Scene, brief: Brief, refs: References): String = buildList {
        add(scene.visualPrompt.ifBlank { scene.description })
        if (scene.environment.isNotBlank()) add(scene.environment)
        if (scene.lighting.isNotBlank()) add("${scene.lighting} lighting")
        if (scene.subjectMovement.isNotBlank()) add(scene.subjectMovement)
        if (scene.cameraMovement.isNotBlank() && scene.cameraMovement != "static") add("camera: ${scene.cameraMovement}")
        if (brief.style.isNotBlank()) add("${brief.style} style")
        if (refs.visualIdentity.isNotBlank()) add(refs.visualIdentity)
        if (refs.palette.isNotEmpty()) add("colour palette ${refs.palette.joinToString(", ")}")
    }.filter { it.isNotBlank() }.joinToString(", ")

    /** Image resolution for an aspect ratio, restricted to what the selected model advertises. */
    fun pickResolution(model: ModelInfo?, aspect: String, preferSmall: Boolean = false): String? {
        val res = model?.supportedResolutions.orEmpty().mapNotNull { r -> r.split("x").takeIf { it.size == 2 }?.let { (w, h) -> (w.toIntOrNull() ?: return@let null) to (h.toIntOrNull() ?: return@let null) } }
        val want = ExportValidation.ASPECT_RATIOS[aspect] ?: (16 to 9)
        val target = want.first.toDouble() / want.second
        // aspect ratios within 6% count as equivalent (832x480 vs 1280x704 are both "16:9"); then rank by pixel count
        fun err(r: Pair<Int, Int>) = Math.abs(r.first.toDouble() / r.second - target) / target
        val nearest = res.minOfOrNull { err(it) } ?: return null
        val tol = maxOf(0.06, nearest)
        val best = res.filter { err(it) <= tol }.sortedBy { if (preferSmall) it.first * it.second else -(it.first * it.second) }.first()
        return "${best.first}x${best.second}"
    }

    /** Wan-style frame counts must be 4k+1; derived from a target duration at the model fps. */
    fun framesFor(durationS: Double, fps: Int = WAN_FPS, maxFrames: Int = 121): Int {
        val raw = (durationS * fps).coerceAtLeast(5.0)
        val k = Math.round((raw - 1) / 4.0).toInt()          // nearest valid 4k+1 frame count
        return (k * 4 + 1).coerceIn(5, maxFrames)
    }

    fun image(prompt: String, resolution: String, steps: Int = 30, seed: Long? = null, negative: String = "", count: Int = 1) = buildJsonObject {
        put("prompt", prompt); put("resolution", resolution); put("steps", steps); put("count", count)
        if (negative.isNotBlank()) put("negative_prompt", negative)
        if (seed != null) put("seed", seed)
    }

    fun video(prompt: String, resolution: String, frames: Int, steps: Int = 30, seed: Long? = null, negative: String = "", imageUploadId: String? = null, guidance: Double? = null) = buildJsonObject {
        put("prompt", prompt); put("resolution", resolution); put("num_frames", frames); put("steps", steps); put("fps", WAN_FPS)
        if (negative.isNotBlank()) put("negative_prompt", negative)
        if (seed != null) put("seed", seed)
        if (imageUploadId != null) put("image_upload_id", imageUploadId)
        if (guidance != null) put("guidance", guidance)
    }

    fun tts(text: String, voice: String, speed: Double) = buildJsonObject { put("text", text); put("voice", voice); put("speed", speed) }

    /** Returns problems with video parameters vs. the chosen model (empty = ok). */
    fun checkVideo(model: ModelInfo?, mode: String, resolution: String?, frames: Int, hasImage: Boolean): List<String> = buildList {
        if (model == null) { add("No video model selected"); return@buildList }
        if (!model.installed) add("${model.name} is not installed on the server")
        if (mode !in model.modes) add("${model.name} does not support $mode")
        if (resolution == null || resolution !in model.supportedResolutions) add("Resolution ${resolution ?: "?"} is not supported by ${model.name}")
        if ((frames - 1) % 4 != 0) add("Frame count must be 4k+1")
        if (mode == "i2v" && !hasImage) add("Image-to-video needs a source image")
        if (mode == "t2v" && hasImage) add("Text-to-video does not take an image")
    }

    /** Subtitle lines from narration timing; falls back to even splitting when the TTS gave no segment timings. */
    fun subtitlesFromNarration(text: String, startMs: Long, durationMs: Long, maxChars: Int = 42): List<TlSubtitle> {
        val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty() || durationMs <= 0) return emptyList()
        val lines = mutableListOf<String>(); var cur = ""
        for (w in words) { if (cur.isNotEmpty() && cur.length + 1 + w.length > maxChars) { lines += cur; cur = w } else cur = if (cur.isEmpty()) w else "$cur $w" }
        if (cur.isNotEmpty()) lines += cur
        val total = lines.sumOf { it.length }.toDouble()
        var t = startMs.toDouble()
        return lines.map { l -> val d = durationMs * (l.length / total); TlSubtitle(t.toLong(), (t + d).toLong(), l).also { t += d } }
    }
}
