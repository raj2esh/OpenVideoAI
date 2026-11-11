package app.openvideoai.domain

/** Gain applied to audio at [tMs] into the item: volume with linear fade-in / fade-out. */
fun fadeGain(tMs: Double, volume: Float, fadeInMs: Long, fadeOutMs: Long, durationMs: Long): Float {
    var g = volume
    if (fadeInMs > 0 && tMs < fadeInMs) g *= (tMs / fadeInMs).coerceIn(0.0, 1.0).toFloat()
    if (fadeOutMs > 0 && tMs > durationMs - fadeOutMs) g *= ((durationMs - tMs) / fadeOutMs).coerceIn(0.0, 1.0).toFloat()
    return g
}

/**
 * Opacity (0..1) of the black "dip" overlay at composition time [tMs] for the on-device fade transition.
 * Each non-cut boundary dips to black for [transitionMs]/2 before and after the cut point.
 * [boundaries] = (cut time ms, transition ms) pairs.
 */
fun dipAlpha(tMs: Long, boundaries: List<Pair<Long, Long>>): Float {
    var a = 0f
    for ((cut, len) in boundaries) {
        val half = len / 2.0
        if (half <= 0) continue
        val d = kotlin.math.abs(tMs - cut)
        if (d < half) a = maxOf(a, (1.0 - d / half).toFloat())
    }
    return a
}
