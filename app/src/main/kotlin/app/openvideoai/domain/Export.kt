package app.openvideoai.domain

import kotlinx.serialization.Serializable

enum class Renderer { DEVICE, SERVER }

@Serializable
data class ExportSettings(
    val renderer: String = Renderer.DEVICE.name,
    val aspect: String = "16:9",
    val height: Int = 720,
    val fps: Int = 24,
    val videoBitrateKbps: Int = 0,      // 0 = automatic
    val audioBitrateKbps: Int = 192,
    val crf: Int = 20,                  // server renderer only
)

/** What a renderer can really produce. Built from MediaCodecList (device) or /v1/capabilities (server). Never hard-coded optimism. */
data class RenderCapabilities(
    val heights: List<Int>,
    val fps: List<Int>,
    val aspects: List<String>,
    val transitions: List<String>,
    val subtitles: Boolean,
    val maxVideoBitrateKbps: Int = 100_000,
    val note: String = "",
    /** Optional finer check: is this exact (aspect, preset height) encodable? Null = every listed height works for every aspect. */
    val sizeCheck: ((aspect: String, height: Int) -> Boolean)? = null,
) {
    fun supports(aspect: String, height: Int): Boolean = height in heights && (sizeCheck?.invoke(aspect, height) ?: true)
    fun heightsFor(aspect: String): List<Int> = heights.filter { supports(aspect, it) }
}

object ExportValidation {
    val ASPECT_RATIOS = mapOf("16:9" to (16 to 9), "9:16" to (9 to 16), "1:1" to (1 to 1), "4:5" to (4 to 5))

    /** Output frame size for the chosen preset height: `height` is the short side for landscape/square and the width for portrait. */
    fun frameSize(aspect: String, height: Int): Pair<Int, Int> {
        val (aw, ah) = ASPECT_RATIOS[aspect] ?: error("unknown aspect $aspect")
        val (w, h) = if (aw >= ah) (height * aw / ah) to height else height to (height * ah / aw)
        return (w - w % 2) to (h - h % 2)
    }

    fun validate(s: ExportSettings, caps: RenderCapabilities): List<String> = buildList {
        if (!caps.supports(s.aspect, s.height)) add("${s.height}p at ${s.aspect} is not supported by this renderer (supported for ${s.aspect}: ${caps.heightsFor(s.aspect).joinToString { "${it}p" }.ifEmpty { "none" }})")
        if (s.fps !in caps.fps) add("${s.fps} fps is not supported by this renderer (supported: ${caps.fps.joinToString()})")
        if (s.aspect !in caps.aspects) add("aspect ${s.aspect} is not supported")
        if (s.videoBitrateKbps != 0 && s.videoBitrateKbps !in 500..caps.maxVideoBitrateKbps) add("video bitrate must be 500..${caps.maxVideoBitrateKbps} kbps or automatic")
        if (s.audioBitrateKbps !in 64..320) add("audio bitrate must be 64..320 kbps")
        if (s.renderer == Renderer.SERVER.name && s.crf !in 14..34) add("quality (CRF) must be 14..34")
    }

    /** Heights offered for a hardware encoder that reports max supported size & frame rates. */
    fun heightsFor(maxW: Int, maxH: Int, candidates: List<Int> = listOf(480, 720, 1080, 1440, 2160)): List<Int> =
        candidates.filter { h -> val w = h * 16 / 9; (w <= maxW && h <= maxH) || (h <= maxW && w <= maxH) }

    fun estimateSizeMb(durationMs: Long, videoKbps: Int, audioKbps: Int): Double = durationMs / 1000.0 * (videoKbps + audioKbps) / 8.0 / 1024.0

    fun autoBitrateKbps(height: Int, fps: Int): Int = (when { height >= 2160 -> 35000; height >= 1440 -> 16000; height >= 1080 -> 8000; height >= 720 -> 4500; else -> 2000 } * (if (fps > 30) 1.5 else 1.0)).toInt()
}

/** Client-side job model + state machine (mirrors the server). */
enum class JobStatus(val wire: String) {
    WAITING("waiting"), PREPARING("preparing"), RUNNING("running"), COMPLETED("completed"), FAILED("failed"), CANCELLED("cancelled");
    val terminal get() = this == COMPLETED || this == FAILED || this == CANCELLED
    val active get() = this == PREPARING || this == RUNNING
    val canCancel get() = !terminal
    val canRetry get() = this == FAILED || this == CANCELLED
    /** Rank used to ignore stale/out-of-order events. */
    private val rank get() = when (this) { WAITING -> 0; PREPARING -> 1; RUNNING -> 2; else -> 3 }
    fun accepts(next: JobStatus): Boolean = when {
        this == next -> true
        terminal -> false
        this == RUNNING && next == WAITING -> true      // server restart recovery
        this == PREPARING && next == WAITING -> true
        else -> next.rank > rank || next.terminal
    }
    companion object { fun parse(s: String): JobStatus = entries.firstOrNull { it.wire == s } ?: error("unknown job status '$s'") }
}
