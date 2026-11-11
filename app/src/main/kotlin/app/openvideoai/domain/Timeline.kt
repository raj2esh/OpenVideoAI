package app.openvideoai.domain

import kotlinx.serialization.Serializable

@Serializable
data class Crop(val x: Float, val y: Float, val w: Float, val h: Float) {
    init { require(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= 1.0001f && y + h <= 1.0001f) { "invalid crop" } }
}

@Serializable
data class TlClip(
    val id: String,
    val path: String,                 // project-relative
    val label: String = "",
    val sourceDurationMs: Long,
    val trimStartMs: Long = 0,
    val trimEndMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val transition: String = "cut",   // transition INTO this clip
    val transitionMs: Long = 500,
    val rotate: Int = 0,
    val crop: Crop? = null,
) {
    init {
        require(trimStartMs >= 0 && trimEndMs > trimStartMs && trimEndMs <= sourceDurationMs) { "invalid trim" }
        require(speed in 0.25f..4f) { "speed out of range" }
        require(rotate in listOf(0, 90, 180, 270)) { "rotate must be 0/90/180/270" }
    }
    val durationMs: Long get() = ((trimEndMs - trimStartMs) / speed).toLong()
}

@Serializable
data class TlAudio(
    val id: String,
    val path: String,
    val label: String = "",
    val kind: String = "narration",    // narration | music | sfx
    val sourceDurationMs: Long,
    val startMs: Long = 0,
    val volume: Float = 1f,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
)

@Serializable data class TlSubtitle(val startMs: Long, val endMs: Long, val text: String)
@Serializable data class TlText(val id: String, val text: String, val startMs: Long, val endMs: Long, val x: Float = 0.5f, val y: Float = 0.85f, val sizeSp: Float = 28f)

@Serializable
data class Timeline(
    val clips: List<TlClip> = emptyList(),
    val audio: List<TlAudio> = emptyList(),
    val subtitles: List<TlSubtitle> = emptyList(),
    val texts: List<TlText> = emptyList(),
) {
    /**
     * Transition overlap entering clip [i]. [overlapping]=true is the FFmpeg/xfade model (clips overlap during a transition);
     * false is the on-device model (Media3 cannot overlap clips: "fade" is a dip to black inside each clip, so nothing overlaps).
     * cut => 0. Clamped so it never exceeds half of either neighbour.
     */
    fun overlapMs(i: Int, overlapping: Boolean = true): Long {
        if (!overlapping || i <= 0 || i >= clips.size) return 0
        val c = clips[i]
        if (c.transition == "cut") return 0
        return minOf(c.transitionMs, clips[i - 1].durationMs / 2, c.durationMs / 2)
    }
    fun clipStartMs(i: Int, overlapping: Boolean = true): Long { var t = 0L; for (k in 0 until i) t += clips[k].durationMs - overlapMs(k + 1, overlapping); return t }
    fun totalMs(overlapping: Boolean = true): Long = if (clips.isEmpty()) 0 else clipStartMs(clips.lastIndex, overlapping) + clips.last().durationMs
    val totalMs: Long get() = totalMs(true)
    val audioEndMs: Long get() = audio.maxOfOrNull { it.startMs + it.sourceDurationMs } ?: 0
    fun clipAt(timeMs: Long, overlapping: Boolean = true): Int { for (i in clips.indices.reversed()) if (timeMs >= clipStartMs(i, overlapping)) return i; return -1 }
}

/** Pure timeline editing operations. All return a new Timeline (undo = keep the old one). */
object TimelineOps {
    fun add(t: Timeline, clip: TlClip): Timeline = t.copy(clips = t.clips + clip)

    fun delete(t: Timeline, id: String): Timeline = t.copy(clips = t.clips.filterNot { it.id == id }.let { l -> if (l.isNotEmpty() && l.first().transition != "cut") listOf(l.first().copy(transition = "cut")) + l.drop(1) else l })

    fun move(t: Timeline, from: Int, to: Int): Timeline = t.copy(clips = t.clips.moved(from, to).let { l -> if (l.isNotEmpty()) listOf(l.first().copy(transition = "cut")) + l.drop(1) else l })

    /** Split clip [id] at timeline time [atMs]. Returns same timeline when the point is not strictly inside the clip. */
    fun split(t: Timeline, id: String, atMs: Long, newId: String, overlapping: Boolean = true): Timeline {
        val i = t.clips.indexOfFirst { it.id == id }
        if (i < 0) return t
        val c = t.clips[i]
        val local = atMs - t.clipStartMs(i, overlapping)
        if (local <= MIN_CLIP_MS || local >= c.durationMs - MIN_CLIP_MS) return t
        val srcCut = c.trimStartMs + (local * c.speed).toLong()
        if (srcCut <= c.trimStartMs || srcCut >= c.trimEndMs) return t
        val a = c.copy(trimEndMs = srcCut)
        val b = c.copy(id = newId, trimStartMs = srcCut, transition = "cut")
        return t.copy(clips = t.clips.toMutableList().also { it[i] = a; it.add(i + 1, b) })
    }

    fun trim(t: Timeline, id: String, startMs: Long, endMs: Long): Timeline = update(t, id) {
        val s = startMs.coerceIn(0, it.sourceDurationMs - MIN_CLIP_MS)
        val e = endMs.coerceIn(s + MIN_CLIP_MS, it.sourceDurationMs)
        it.copy(trimStartMs = s, trimEndMs = e)
    }

    fun setSpeed(t: Timeline, id: String, speed: Float): Timeline = update(t, id) { it.copy(speed = speed.coerceIn(0.25f, 4f)) }
    fun setTransition(t: Timeline, id: String, type: String, ms: Long = 500): Timeline {
        val i = t.clips.indexOfFirst { it.id == id }
        return if (i <= 0) t else update(t, id) { it.copy(transition = type, transitionMs = ms.coerceIn(100, 3000)) }
    }
    fun rotate(t: Timeline, id: String): Timeline = update(t, id) { it.copy(rotate = (it.rotate + 90) % 360) }
    fun crop(t: Timeline, id: String, crop: Crop?): Timeline = update(t, id) { it.copy(crop = crop) }

    fun addAudio(t: Timeline, a: TlAudio) = t.copy(audio = t.audio + a)
    fun updateAudio(t: Timeline, id: String, f: (TlAudio) -> TlAudio) = t.copy(audio = t.audio.map { if (it.id == id) f(it) else it })
    fun removeAudio(t: Timeline, id: String) = t.copy(audio = t.audio.filterNot { it.id == id })

    private fun update(t: Timeline, id: String, f: (TlClip) -> TlClip) = t.copy(clips = t.clips.map { if (it.id == id) f(it) else it })
    const val MIN_CLIP_MS = 200L
}

/** Immutable, bounded undo/redo history. Every operation returns a new History, so it can live in a StateFlow. */
data class History<T>(val current: T, val undoStack: List<T> = emptyList(), val redoStack: List<T> = emptyList(), val limit: Int = 100) {
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()
    fun push(next: T): History<T> = if (next == current) this else copy(current = next, undoStack = (undoStack + current).takeLast(limit), redoStack = emptyList())
    fun undo(): History<T> = if (undoStack.isEmpty()) this else copy(current = undoStack.last(), undoStack = undoStack.dropLast(1), redoStack = redoStack + current)
    fun redo(): History<T> = if (redoStack.isEmpty()) this else copy(current = redoStack.last(), redoStack = redoStack.dropLast(1), undoStack = undoStack + current)
}
