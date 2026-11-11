package app.openvideoai.data.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.media3.common.*
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.*
import androidx.media3.transformer.*
import app.openvideoai.domain.ExportSettings
import app.openvideoai.domain.ExportValidation
import app.openvideoai.domain.Timeline
import app.openvideoai.domain.dipAlpha
import app.openvideoai.domain.fadeGain
import com.google.common.collect.ImmutableList
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.File
import java.nio.ByteBuffer

sealed class ExportState {
    /** [fraction] is null when Media3 cannot report progress yet: the UI shows an indeterminate bar rather than a made-up number. */
    data class Progress(val fraction: Float?) : ExportState()
    data class Done(val file: File, val bytes: Long) : ExportState()
    data class Failed(val message: String) : ExportState()
    data object Cancelled : ExportState()
}

@UnstableApi
class GainFadeProcessor(private val volume: Float, private val fadeInMs: Long, private val fadeOutMs: Long, private val durationMs: Long) : BaseAudioProcessor() {
    private var frames = 0L
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }
    override fun queueInput(inputBuffer: ByteBuffer) {
        val ch = inputAudioFormat.channelCount; val sr = inputAudioFormat.sampleRate
        val out = replaceOutputBuffer(inputBuffer.remaining())
        while (inputBuffer.remaining() >= 2 * ch) {
            val g = fadeGain(frames * 1000.0 / sr, volume, fadeInMs, fadeOutMs, durationMs)
            repeat(ch) { out.putShort((inputBuffer.short * g).toInt().coerceIn(-32768, 32767).toShort()) }
            frames++
        }
        out.flip()
    }
    override fun onFlush() { frames = 0 }
}

/** Builds a Media3 Composition from the project timeline and renders it to H.264/AAC MP4 with MediaCodec. */
@UnstableApi
class DeviceExporter(private val context: Context, private val resolve: (String) -> File) {

    fun buildComposition(tl: Timeline, s: ExportSettings): Composition {
        require(tl.clips.isNotEmpty()) { "Timeline has no clips" }
        val (w, h) = ExportValidation.frameSize(s.aspect, s.height)
        val videoItems = tl.clips.map { c ->
            val effects = mutableListOf<Effect>()
            if (c.speed != 1f) effects += SpeedChangeEffect(c.speed)
            c.crop?.let { effects += androidx.media3.effect.Crop(-1f + 2f * it.x, -1f + 2f * (it.x + it.w), 1f - 2f * (it.y + it.h), 1f - 2f * it.y) }
            if (c.rotate != 0) effects += ScaleAndRotateTransformation.Builder().setRotationDegrees(c.rotate.toFloat()).build()
            effects += Presentation.createForWidthAndHeight(w, h, Presentation.LAYOUT_SCALE_TO_FIT)
            val mi = MediaItem.Builder().setUri(Uri.fromFile(resolve(c.path)))
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.trimStartMs).setEndPositionMs(c.trimEndMs).build()).build()
            EditedMediaItem.Builder(mi).setRemoveAudio(true).setEffects(Effects(emptyList(), effects)).build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence.Builder(videoItems).build())
        for (a in tl.audio) {
            val items = mutableListOf<EditedMediaItem>()
            val ami = MediaItem.fromUri(Uri.fromFile(resolve(a.path)))
            val item = EditedMediaItem.Builder(ami).setRemoveVideo(true)
                .setEffects(Effects(listOf<AudioProcessor>(GainFadeProcessor(a.volume, a.fadeInMs, a.fadeOutMs, a.sourceDurationMs)), emptyList())).build()
            val b = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            if (a.startMs > 0) b.addGap(a.startMs * 1000)
            b.addItem(item)
            sequences += b.build()
        }
        return Composition.Builder(sequences).setEffects(Effects(emptyList(), compositionEffects(tl, w, h))).build()
    }

    /** Dip-to-black transitions + text overlays + subtitles, all at composition time. */
    private fun compositionEffects(tl: Timeline, w: Int, h: Int): List<Effect> {
        val overlays = ImmutableList.builder<TextureOverlay>()
        var any = false
        val boundaries = (1 until tl.clips.size).filter { tl.clips[it].transition != "cut" }.map { tl.clipStartMs(it, overlapping = false) to tl.clips[it].transitionMs }
        if (boundaries.isNotEmpty()) {
            val black = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.BLACK) }
            overlays.add(object : BitmapOverlay() {
                override fun getBitmap(presentationTimeUs: Long): Bitmap = black
                override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
                    StaticOverlaySettings.Builder().setAlphaScale(dipAlpha(presentationTimeUs / 1000, boundaries)).build()
            }); any = true
        }
        fun textOverlay(text: String, startMs: Long, endMs: Long, x: Float, y: Float, sizePx: Int) {
            val sp = SpannableString(text).also { it.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, 0); it.setSpan(AbsoluteSizeSpan(sizePx), 0, text.length, 0) }
            overlays.add(object : TextOverlay() {
                override fun getText(presentationTimeUs: Long): SpannableString = sp
                override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
                    val ms = presentationTimeUs / 1000
                    return StaticOverlaySettings.Builder().setBackgroundFrameAnchor(x * 2 - 1, 1 - y * 2).setAlphaScale(if (ms in startMs until endMs) 1f else 0f).build()
                }
            }); any = true
        }
        val subPx = (h * 0.045f).toInt()
        tl.subtitles.forEach { textOverlay(it.text, it.startMs, it.endMs, 0.5f, 0.88f, subPx) }
        tl.texts.forEach { textOverlay(it.text, it.startMs, it.endMs, it.x, it.y, (h * it.sizeSp / 600f).toInt().coerceAtLeast(12)) }
        return if (any) listOf(OverlayEffect(overlays.build())) else emptyList()
    }

    fun export(tl: Timeline, s: ExportSettings, out: File): Flow<ExportState> = callbackFlow {
        val main = Handler(Looper.getMainLooper())
        var transformer: Transformer? = null
        var finished = false
        val poll = object : Runnable {
            override fun run() {
                val t = transformer ?: return
                if (finished) return
                val holder = ProgressHolder()
                val st = t.getProgress(holder)
                trySend(ExportState.Progress(if (st == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress / 100f else null))
                main.postDelayed(this, 300)
            }
        }
        main.post {
            try {
                out.parentFile?.mkdirs(); out.delete()
                val br = if (s.videoBitrateKbps > 0) s.videoBitrateKbps else ExportValidation.autoBitrateKbps(s.height, s.fps)
                val enc = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(br * 1000).build())
                    .setRequestedAudioEncoderSettings(AudioEncoderSettings.Builder().setBitrate(s.audioBitrateKbps * 1000).build()).build()
                transformer = Transformer.Builder(context).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC).setEncoderFactory(enc)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            finished = true; trySend(ExportState.Done(out, out.length())); close()
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            finished = true; out.delete(); trySend(ExportState.Failed("${exportException.errorCodeName}: ${exportException.message}")); close()
                        }
                    }).build()
                transformer!!.start(buildComposition(tl, s), out.absolutePath)
                trySend(ExportState.Progress(null)); main.postDelayed(poll, 300)
            } catch (e: Exception) { finished = true; trySend(ExportState.Failed(e.message ?: e.javaClass.simpleName)); close() }
        }
        awaitClose {
            main.post {
                if (!finished) { finished = true; transformer?.cancel(); out.delete() }
            }
        }
    }
}
