package com.abufaisal.nutday.domain.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A frame prepared for phase correlation: Hann-windowed, mean-subtracted and transformed to the
 * frequency domain. Preparing a frame once lets a whole clip be analyzed with one FFT per frame
 * instead of two.
 *
 * Pure Kotlin on purpose: the analyzer and its accuracy tests run on the JVM with no Android,
 * OpenCV or native dependency.
 */
class FrameSpectrum internal constructor(
    val size: Int,
    internal val re: DoubleArray,
    internal val im: DoubleArray,
)

/** Translation of image content between two frames, in pixels of the analyzed square. */
data class CameraShift(
    val dx: Float,
    val dy: Float,
    /** Peak-to-noise ratio of the correlation surface; low values mean a blurred / ambiguous frame. */
    val confidence: Float,
)

/**
 * FFT based phase correlation.
 *
 * Phase correlation is preferred over template matching for camera motion because it is immune to
 * uniform brightness changes (auto-exposure) and returns the dominant global translation of the
 * whole frame, which is exactly what "the overlay is glued to the scene" needs.
 */
object PhaseCorrelator {

    /** Returns the dominant translation of [current]'s content relative to [previous]. */
    fun shift(previous: FrameSpectrum, current: FrameSpectrum): CameraShift? {
        val size = previous.size
        if (size != current.size) return null
        val n = size * size
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        var validBins = 0
        for (i in 0 until n) {
            // current * conj(previous), normalized to unit magnitude (phase only).
            val ar = current.re[i]
            val ai = current.im[i]
            val br = previous.re[i]
            val bi = -previous.im[i]
            val cr = ar * br - ai * bi
            val ci = ar * bi + ai * br
            val mag = sqrt(cr * cr + ci * ci)
            if (mag > 1e-12) {
                re[i] = cr / mag
                im[i] = ci / mag
                validBins++
            }
        }
        if (validBins < n / 8) return null

        fft2d(re, im, size, inverse = true)

        var peak = 0.0
        var peakIndex = 0
        var sum = 0.0
        var sumSq = 0.0
        for (i in 0 until n) {
            val v = re[i]
            sum += v
            sumSq += v * v
            if (v > peak) {
                peak = v
                peakIndex = i
            }
        }
        val mean = sum / n
        val variance = (sumSq / n) - mean * mean
        val sigma = sqrt(if (variance > 0.0) variance else 0.0)
        val significance = if (sigma > 1e-12) ((peak - mean) / sigma).toFloat() else 0f
        if (significance < MIN_CONFIDENCE) return null

        val py = peakIndex / size
        val px = peakIndex % size

        // Periodicity guard: repeated structure (window grids, railings, colour bars) produces
        // several competing peaks of similar height, and picking any of them would drift the path.
        // Reject such frames so the accumulator holds its last offset instead.
        var second = 0.0
        val excluded = PEAK_EXCLUSION_RADIUS
        for (y in 0 until size) {
            val dyAbs = kotlin.math.abs(y - py)
            if (dyAbs <= excluded) continue
            for (x in 0 until size) {
                if (kotlin.math.abs(x - px) <= excluded) continue
                val v = re[y * size + x]
                if (v > second) second = v
            }
        }
        if (second > 0.0 && peak / second < MIN_PEAK_RATIO) return null

        // Accumulate the sub-pixel offset from a parabolic fit around the peak.
        val dxSub = parabolic(
            left = re[py * size + wrap(px - 1, size)],
            center = re[py * size + px],
            right = re[py * size + wrap(px + 1, size)],
        )
        val dySub = parabolic(
            left = re[wrap(py - 1, size) * size + px],
            center = re[py * size + px],
            right = re[wrap(py + 1, size) * size + px],
        )

        return CameraShift(
            dx = (wrapSigned(px, size) + dxSub).toFloat(),
            dy = (wrapSigned(py, size) + dySub).toFloat(),
            confidence = significance,
        )
    }

    fun estimateShift(previous: FloatArray, current: FloatArray, size: Int): CameraShift? =
        shift(spectrum(previous, size), spectrum(current, size))

    /** Mean-subtracts, applies a Hann window and transforms the frame. */
    fun spectrum(frame: FloatArray, size: Int): FrameSpectrum {
        require(size > 1 && size and (size - 1) == 0) { "size must be a power of two" }
        require(frame.size >= size * size) { "frame must hold size*size samples" }
        val n = size * size
        var mean = 0.0
        for (i in 0 until n) mean += frame[i]
        mean /= n

        val re = DoubleArray(n)
        val im = DoubleArray(n)
        val window = DoubleArray(size)
        for (i in 0 until size) {
            window[i] = 0.5 - 0.5 * cos(2.0 * PI * i / (size - 1).coerceAtLeast(1))
        }
        for (y in 0 until size) {
            val wy = window[y]
            val row = y * size
            for (x in 0 until size) {
                re[row + x] = (frame[row + x] - mean) * window[x] * wy
            }
        }
        fft2d(re, im, size, inverse = false)
        return FrameSpectrum(size, re, im)
    }

    private fun parabolic(left: Double, center: Double, right: Double): Double {
        val denominator = left - 2.0 * center + right
        if (abs(denominator) < 1e-12) return 0.0
        val delta = 0.5 * (left - right) / denominator
        return if (abs(delta) <= 0.5) delta else 0.0
    }

    private fun wrap(value: Int, size: Int): Int {
        var v = value % size
        if (v < 0) v += size
        return v
    }

    /** Converts an FFT bin index to a signed, wrapped displacement. */
    private fun wrapSigned(value: Int, size: Int): Int =
        if (value > size / 2) value - size else value

    private fun fft2d(re: DoubleArray, im: DoubleArray, size: Int, inverse: Boolean) {
        val rowRe = DoubleArray(size)
        val rowIm = DoubleArray(size)
        for (y in 0 until size) {
            val offset = y * size
            for (x in 0 until size) {
                rowRe[x] = re[offset + x]
                rowIm[x] = im[offset + x]
            }
            fft1d(rowRe, rowIm, inverse)
            for (x in 0 until size) {
                re[offset + x] = rowRe[x]
                im[offset + x] = rowIm[x]
            }
        }
        val colRe = DoubleArray(size)
        val colIm = DoubleArray(size)
        for (x in 0 until size) {
            for (y in 0 until size) {
                colRe[y] = re[y * size + x]
                colIm[y] = im[y * size + x]
            }
            fft1d(colRe, colIm, inverse)
            for (y in 0 until size) {
                re[y * size + x] = colRe[y]
                im[y * size + x] = colIm[y]
            }
        }
        if (inverse) {
            val scale = 1.0 / (size.toDouble() * size.toDouble())
            for (i in re.indices) {
                re[i] *= scale
                im[i] *= scale
            }
        }
    }

    /** In-place iterative radix-2 Cooley-Tukey transform. */
    private fun fft1d(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        if (n <= 1) return

        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }

        var length = 2
        while (length <= n) {
            val angle = 2.0 * PI / length * if (inverse) 1.0 else -1.0
            val wRe = cos(angle)
            val wIm = sin(angle)
            var start = 0
            while (start < n) {
                var curRe = 1.0
                var curIm = 0.0
                val half = length / 2
                for (k in 0 until half) {
                    val a = start + k
                    val b = a + half
                    val tRe = re[b] * curRe - im[b] * curIm
                    val tIm = re[b] * curIm + im[b] * curRe
                    re[b] = re[a] - tRe
                    im[b] = im[a] - tIm
                    re[a] += tRe
                    im[a] += tIm
                    val nextRe = curRe * wRe - curIm * wIm
                    curIm = curRe * wIm + curIm * wRe
                    curRe = nextRe
                }
                start += length
            }
            length = length shl 1
        }
    }

    /** Below this peak-to-sigma ratio the frame is treated as unusable (heavy blur, black frame). */
    const val MIN_CONFIDENCE = 4.5f

    /** Peak must beat the best non-adjacent rival by this factor, or the match is ambiguous. */
    const val MIN_PEAK_RATIO = 1.35

    private const val PEAK_EXCLUSION_RADIUS = 2
}
