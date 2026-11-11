package app.openvideoai.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Brief(
    val idea: String = "",
    val topic: String = "",
    val audience: String = "",
    val language: String = "English",
    @SerialName("duration_s") val durationS: Int = 30,
    val style: String = "Cinematic",
    @SerialName("aspect_ratio") val aspectRatio: String = "16:9",
    val platform: String = "",
    val voice: String = "af_heart",
    val instructions: String = "",
    val workflow: String = Workflow.TEXT_TO_VIDEO,
)

object Workflow {
    const val TEXT_TO_VIDEO = "Text to video"
    const val IMAGE_TO_VIDEO = "Image to video"
    const val SCRIPT_TO_VIDEO = "Script to video"
    const val STORY = "Story to video"
    const val PRODUCT = "Product video"
    const val EDUCATIONAL = "Educational video"
    const val EXPLAINER = "Explainer video"
    const val SOCIAL = "Social media video"
    const val CINEMATIC = "Cinematic short film"
    const val AD = "Advertisement"
    const val PRESENTATION = "Presentation video"
    const val EDIT_EXISTING = "Edit existing video"
    val all = listOf(TEXT_TO_VIDEO, IMAGE_TO_VIDEO, SCRIPT_TO_VIDEO, STORY, PRODUCT, EDUCATIONAL, EXPLAINER, SOCIAL, CINEMATIC, AD, PRESENTATION, EDIT_EXISTING)
}

@Serializable
data class ScriptSection(val heading: String = "", val narration: String = "", @SerialName("scene_description") val sceneDescription: String = "")

@Serializable
data class Script(
    val title: String = "",
    val hook: String = "",
    val introduction: String = "",
    val sections: List<ScriptSection> = emptyList(),
    val ending: String = "",
    @SerialName("call_to_action") val callToAction: String? = null,
) {
    /** Plain text used for editing. */
    fun fullNarration(): String = listOf(hook, introduction).plus(sections.map { it.narration }).plus(ending).plus(callToAction ?: "").filter { it.isNotBlank() }.joinToString("\n\n")
}

@Serializable
data class Scene(
    @SerialName("scene_id") val sceneId: String,
    val title: String = "",
    val description: String = "",
    val narration: String = "",
    @SerialName("visual_prompt") val visualPrompt: String = "",
    @SerialName("camera_movement") val cameraMovement: String = "static",
    @SerialName("subject_movement") val subjectMovement: String = "",
    val lighting: String = "",
    val environment: String = "",
    @SerialName("duration_s") val durationS: Double = 4.0,
    val transition: String = "cut",
    @SerialName("required_assets") val requiredAssets: List<String> = emptyList(),
    // --- local state (never sent by the server) ---
    val imagePaths: List<String> = emptyList(),   // project-relative
    val imageSelected: Int = 0,
    val clipPaths: List<String> = emptyList(),
    val clipSelected: Int = 0,
    val narrationPath: String? = null,
    val narrationDurationMs: Long = 0,
) {
    fun selectedImage(): String? = imagePaths.getOrNull(imageSelected)
    fun selectedClip(): String? = clipPaths.getOrNull(clipSelected)
}

@Serializable
data class Storyboard(val title: String = "", val hook: String = "", val scenes: List<Scene> = emptyList(), @SerialName("call_to_action") val callToAction: String? = null)

@Serializable
data class References(
    val characterImages: List<String> = emptyList(),
    val styleImages: List<String> = emptyList(),
    val environmentImages: List<String> = emptyList(),
    val palette: List<String> = emptyList(),     // "#RRGGBB"
    val visualIdentity: String = "",
)

@Serializable
data class Project(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val brief: Brief = Brief(),
    val script: Script? = null,
    val scenes: List<Scene> = emptyList(),
    val references: References = References(),
    val timeline: Timeline = Timeline(),
    val export: ExportSettings = ExportSettings(),
    val thumbnails: List<String> = emptyList(),
    val exportedFiles: List<String> = emptyList(),
    /** Server job ids whose results were already applied to this project (makes result handling idempotent across restarts). */
    val appliedJobs: List<String> = emptyList(),
)

/** Reorder helper used by the storyboard. */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().also { it.add(to, it.removeAt(from)) }
}
