package com.abufaisal.nutday.stickers

/**
 * Frame selection for a flipbook sticker.
 *
 * Kept free of Android types so the JVM tests can exercise the whole timing model, including the
 * "played once then hold" case that the one-shot animations need.
 */
object FlipbookTiming {

    /** Playback rates outside this window are treated as bad data, not as a real speed. */
    private const val MIN_FPS = 1
    private const val MAX_FPS = 60

    /**
     * Index of the frame to show at [ageMs] after the sticker appeared.
     *
     * Returns 0 for an empty sequence so callers can draw something instead of dividing by zero.
     * A non-looping sequence holds its last frame once it has played through.
     */
    fun frameIndex(ageMs: Long, frameCount: Int, fps: Int, loop: Boolean): Int {
        if (frameCount <= 1) return 0
        val rate = fps.coerceIn(MIN_FPS, MAX_FPS)
        val raw = ageMs.coerceAtLeast(0L) * rate / 1000L
        return if (loop) {
            (raw % frameCount).toInt()
        } else {
            raw.coerceAtMost(frameCount - 1L).toInt()
        }
    }

    /** How long one full pass of the sequence takes. */
    fun durationMs(frameCount: Int, fps: Int): Long {
        if (frameCount <= 0) return 0L
        return frameCount * 1000L / fps.coerceIn(MIN_FPS, MAX_FPS)
    }
}
