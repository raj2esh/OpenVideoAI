package app.openvideoai.data.api

import app.openvideoai.domain.JobStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

val ApiJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; isLenient = true }

@Serializable data class Health(val status: String, val version: String = "", @SerialName("api_version") val apiVersion: Int = 0,
    @SerialName("auth_required") val authRequired: Boolean = false, @SerialName("mock_mode") val mockMode: Boolean = false)

@Serializable data class Gpu(val index: Int, val name: String, @SerialName("vram_total_mb") val vramTotalMb: Int, @SerialName("vram_used_mb") val vramUsedMb: Int, @SerialName("vram_free_mb") val vramFreeMb: Int)
@Serializable data class Ram(@SerialName("total_mb") val totalMb: Long? = null, @SerialName("available_mb") val availableMb: Long? = null)
@Serializable data class Disk(@SerialName("free_gb") val freeGb: Double = 0.0, @SerialName("total_gb") val totalGb: Double = 0.0)
@Serializable data class FfmpegInfo(val version: String = "", val gpl: Boolean = false)
@Serializable data class ExportCaps(
    val container: List<String> = emptyList(), val heights: List<Int> = emptyList(), val fps: List<Int> = emptyList(), val aspects: List<String> = emptyList(),
    val subtitles: Boolean = false, val transitions: List<String> = emptyList(), val ffmpeg: FfmpegInfo? = null,
)
@Serializable data class Limits(@SerialName("max_upload_mb") val maxUploadMb: Int = 0, @SerialName("max_frames") val maxFrames: Int = 0)
@Serializable data class Capabilities(
    @SerialName("api_version") val apiVersion: Int = 0, val version: String = "", @SerialName("mock_mode") val mockMode: Boolean = false,
    val gpus: List<Gpu> = emptyList(), val ram: Ram = Ram(), val disk: Disk = Disk(),
    @SerialName("loaded_model") val loadedModel: String? = null, @SerialName("current_job") val currentJob: String? = null,
    val limits: Limits = Limits(), val tasks: List<String> = emptyList(), val export: ExportCaps = ExportCaps(),
    @SerialName("auth_required") val authRequired: Boolean = false,
)

@Serializable data class Compat(val status: String = "", val reason: String = "")
@Serializable data class ModelInfo(
    val id: String, val name: String, val family: String = "", val version: String = "",
    @SerialName("task_type") val taskType: String, val repo: String = "", @SerialName("model_card_url") val modelCardUrl: String = "",
    val license: String = "", @SerialName("license_class") val licenseClass: String = "",
    @SerialName("download_size_gb") val downloadSizeGb: Double = 0.0, @SerialName("required_vram_gb") val requiredVramGb: Double? = null,
    @SerialName("supported_resolutions") val supportedResolutions: List<String> = emptyList(), val modes: List<String> = emptyList(),
    val runtime: String = "", val adapter: String? = null, val recommended: Boolean = false, val mock: Boolean = false, val notes: String = "",
    val installed: Boolean = false, val compatibility: Compat = Compat(),
)
@Serializable data class ModelList(val models: List<ModelInfo>)

@Serializable data class Voice(val id: String, @SerialName("lang_code") val langCode: String = "", val language: String = "", val gender: String = "", val name: String = "", val supported: Boolean = true)
@Serializable data class VoiceList(val voices: List<Voice> = emptyList(), val note: String? = null)

@Serializable data class SubmitJob(val task: String, @SerialName("model_id") val modelId: String, @SerialName("project_id") val projectId: String, @SerialName("scene_id") val sceneId: String? = null, val params: JsonObject)

@Serializable
data class Job(
    val id: String, @SerialName("project_id") val projectId: String = "", @SerialName("scene_id") val sceneId: String? = null,
    @SerialName("model_id") val modelId: String = "", val task: String, val params: JsonObject = JsonObject(emptyMap()),
    val created: Double = 0.0, val started: Double? = null, val finished: Double? = null,
    val status: String, val progress: Double? = null, val message: String = "",
    val outputs: List<String> = emptyList(), val result: JsonObject = JsonObject(emptyMap()), val info: JsonObject = JsonObject(emptyMap()),
    val error: String? = null, val attempts: Int = 0, @SerialName("retry_of") val retryOf: String? = null,
    @SerialName("queue_position") val queuePosition: Int? = null,
) {
    val state: JobStatus get() = JobStatus.parse(status)
}
@Serializable data class JobList(val jobs: List<Job>, @SerialName("current_job") val currentJob: String? = null)
@Serializable data class JobEvent(val type: String, val job: Job? = null)
@Serializable data class UploadResult(@SerialName("upload_id") val uploadId: String, val kind: String, val bytes: Long)
