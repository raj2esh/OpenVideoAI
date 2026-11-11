package app.openvideoai.data.render

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import app.openvideoai.domain.ExportValidation
import app.openvideoai.domain.RenderCapabilities

/** Capabilities of the on-device renderer, measured from the actual H.264 encoders (not assumed). */
object DeviceCaps {
    fun detect(sourceFps: Int = 24): RenderCapabilities {
        val encoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in it.supportedTypes }
        val vcs = encoders.mapNotNull { runCatching { it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities }.getOrNull() }
        // Hardware encoders need 16-pixel alignment (1080 is encoded as 1088 and cropped); check the real frame size of each aspect.
        fun a16(x: Int) = (x + 15) / 16 * 16
        fun ok(aspect: String, h: Int): Boolean {
            val (w, hh) = ExportValidation.frameSize(aspect, h)
            return vcs.any { v -> runCatching { v.isSizeSupported(a16(w), a16(hh)) && v.getSupportedFrameRatesFor(a16(w), a16(hh)).upper >= sourceFps.toDouble() }.getOrDefault(false) }
        }
        val aspects = ExportValidation.ASPECT_RATIOS.keys.toList()
        val heights = listOf(480, 720, 1080, 1440, 2160).filter { h -> aspects.any { ok(it, h) } }
        vcs.forEach { v -> android.util.Log.i("OvaiCaps", "widths=${v.supportedWidths} heights=${v.supportedHeights} 1080x1920=${v.isSizeSupported(1080, 1920)} 1920x1080=${v.isSizeSupported(1920, 1080)} 1280x720=${v.isSizeSupported(1280, 720)} fps@1080=${runCatching { v.getSupportedFrameRatesFor(1920, 1080) }.getOrNull()}") }
        val maxBr = vcs.maxOfOrNull { it.bitrateRange.upper / 1000 } ?: 20_000
        return RenderCapabilities(
            heights = heights,
            fps = listOf(sourceFps),                                 // frame-rate conversion is not offered on-device; use the server renderer for 25/30/50/60
            aspects = aspects,
            transitions = listOf("cut", "fade"),                     // fade = dip to black (Media3 cannot overlap clips)
            subtitles = true,
            maxVideoBitrateKbps = maxBr,
            sizeCheck = ::ok,
            note = if (encoders.isEmpty()) "No H.264 encoder found on this device" else "Encoders: ${encoders.joinToString { it.name }}",
        )
    }
}
