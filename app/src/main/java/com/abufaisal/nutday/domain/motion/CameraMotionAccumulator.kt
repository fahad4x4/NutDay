package com.abufaisal.nutday.domain.motion

import kotlin.math.abs

/**
 * Turns a stream of square grayscale frames into a [CameraPath].
 *
 * Frames are streamed so a long clip never holds more than two frames of working memory, and each
 * frame is transformed only once.
 *
 * Decoders occasionally skip a frame. Callers that know the real frame index pass it to
 * [addFrame]; the gap is filled with the current cumulative offset so the path stays on a uniform
 * time grid.
 */
class CameraMotionAccumulator(
    private val size: Int = DEFAULT_SIZE,
    private val frameRateHz: Float = 30f,
    private val maxShiftFraction: Float = 0.45f,
    private val expectedFrames: Int = 0,
) {
    private var previous: FrameSpectrum? = null
    private var offsets = FloatArray(if (expectedFrames > 0) expectedFrames * 2 else 512)
    private var written = 0
    private var cumulativeX = 0f
    private var cumulativeY = 0f
    private var rejected = 0

    /** Number of frame pairs whose correlation was rejected as unusable. */
    val rejectedFrames: Int get() = rejected

    /** Number of frames actually consumed. */
    val sampledFrames: Int get() = written

    fun addFrame(frame: FloatArray, frameIndex: Int = -1) {
        val spectrum = PhaseCorrelator.spectrum(frame, size)
        val last = previous
        previous = spectrum

        if (last == null) {
            cumulativeX = 0f
            cumulativeY = 0f
        } else {
            val shift = PhaseCorrelator.shift(last, spectrum)
            if (shift == null) {
                // Ambiguous frame (motion blur / fade). Hold the previous offset rather than
                // injecting a random jump into the path.
                rejected++
            } else {
                val limit = size * maxShiftFraction
                val dx = shift.dx.coerceIn(-limit, limit)
                val dy = shift.dy.coerceIn(-limit, limit)
                if (abs(dx) < limit && abs(dy) < limit) {
                    cumulativeX += dx / size
                    cumulativeY += dy / size
                } else {
                    rejected++
                }
            }
        }

        if (frameIndex < 0) {
            append(cumulativeX, cumulativeY)
        } else {
            writeAt(frameIndex, cumulativeX, cumulativeY)
        }
    }

    private fun append(x: Float, y: Float) {
        ensureCapacity(written + 1)
        offsets[written * 2] = x
        offsets[written * 2 + 1] = y
        written++
    }

    /** Fills every index from [written] up to [index] so skipped frames repeat the last offset. */
    private fun writeAt(index: Int, x: Float, y: Float) {
        if (index < written) return
        ensureCapacity(index + 1)
        val lastX = if (written == 0) x else offsets[(written - 1) * 2]
        val lastY = if (written == 0) y else offsets[(written - 1) * 2 + 1]
        for (i in written until index) {
            offsets[i * 2] = lastX
            offsets[i * 2 + 1] = lastY
        }
        offsets[index * 2] = x
        offsets[index * 2 + 1] = y
        written = index + 1
    }

    private fun ensureCapacity(frames: Int) {
        val needed = frames * 2
        if (needed <= offsets.size) return
        var newSize = offsets.size.coerceAtLeast(2)
        while (newSize < needed) newSize *= 2
        offsets = offsets.copyOf(newSize)
    }

    fun build(): CameraPath {
        val exact = FloatArray(written * 2)
        System.arraycopy(offsets, 0, exact, 0, written * 2)
        return CameraPath.fromOffsets(frameRateHz, exact)
    }

    companion object {
        /** 128 px keeps ~1 px precision while staying cheap enough to run per frame. */
        const val DEFAULT_SIZE = 128

        fun analyze(
            frames: Sequence<FloatArray>,
            size: Int = DEFAULT_SIZE,
            frameRateHz: Float = 30f,
        ): CameraPath {
            val accumulator = CameraMotionAccumulator(size, frameRateHz)
            for (frame in frames) accumulator.addFrame(frame)
            return accumulator.build()
        }
    }
}
