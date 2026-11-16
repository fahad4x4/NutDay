package com.abufaisal.nutday.domain.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase correlation must recover a known synthetic translation to within one pixel; everything in
 * the tracking pipeline depends on that.
 */
class PhaseCorrelatorTest {

    private companion object {
        const val SIZE = 128
    }

    /** Deterministic textured image: several sine gratings at different frequencies plus a blob. */
    private fun texture(seed: Int, shiftX: Int = 0, shiftY: Int = 0): FloatArray {
        val frame = FloatArray(SIZE * SIZE)
        for (y in 0 until SIZE) {
            for (x in 0 until SIZE) {
                val sx = x - shiftX
                val sy = y - shiftY
                val value = 128.0 +
                    40.0 * sin((sx + seed) * 0.31 + sy * 0.11) +
                    30.0 * cos(sy * 0.47 - sx * 0.07) +
                    20.0 * sin((sx * 0.13 + sy * 0.23) + seed * 0.5) +
                    25.0 * cos(((sx - 60.0) * (sx - 60.0) + (sy - 55.0) * (sy - 55.0)) / 300.0)
                frame[y * SIZE + x] = value.toFloat()
            }
        }
        return frame
    }

    @Test
    fun recoversPureHorizontalShiftWithinOnePixel() {
        val base = texture(3)
        val moved = texture(3, shiftX = 7)
        val shift = PhaseCorrelator.estimateShift(base, moved, SIZE)
        assertNotNull("shift must be found", shift)
        assertEquals(7f, shift!!.dx, 1f)
        assertEquals(0f, shift.dy, 1f)
    }

    @Test
    fun recoversNegativeHorizontalShift() {
        val shift = PhaseCorrelator.estimateShift(
            texture(5),
            texture(5, shiftX = -9),
            SIZE,
        )
        assertNotNull(shift)
        assertEquals(-9f, shift!!.dx, 1f)
        assertEquals(0f, shift.dy, 1f)
    }

    @Test
    fun recoversVerticalShift() {
        val shift = PhaseCorrelator.estimateShift(
            texture(11),
            texture(11, shiftY = 6),
            SIZE,
        )
        assertNotNull(shift)
        assertEquals(0f, shift!!.dx, 1f)
        assertEquals(6f, shift.dy, 1f)
    }

    @Test
    fun recoversDiagonalShift() {
        val shift = PhaseCorrelator.estimateShift(
            texture(17),
            texture(17, shiftX = -5, shiftY = 11),
            SIZE,
        )
        assertNotNull(shift)
        assertEquals(-5f, shift!!.dx, 1f)
        assertEquals(11f, shift!!.dy, 1f)
    }

    @Test
    fun identityFrameHasZeroShift() {
        val shift = PhaseCorrelator.estimateShift(texture(2), texture(2), SIZE)
        assertNotNull(shift)
        assertEquals(0f, shift!!.dx, 0.5f)
        assertEquals(0f, shift.dy, 0.5f)
    }

    @Test
    fun flatFrameIsRejectedInsteadOfGuessing() {
        val flat = FloatArray(SIZE * SIZE) { 40f }
        val shift = PhaseCorrelator.estimateShift(flat, flat, SIZE)
        assertTrue("a featureless frame must not produce a shift", shift == null)
    }

    @Test
    fun accumulatedPathTracksASyntheticPan() {
        // 30 frames panning 3 px right per frame at 30 fps == 0.1 frame width per second.
        val start = texture(23)
        val frames = (0 until 30).map { step -> texture(23, shiftX = step * 3) }
        val path = CameraMotionAccumulator.analyze(frames.asSequence(), SIZE, 30f)

        assertEquals(30, path.frameCount)
        // Frame 29 has travelled 29 * 3 = 87 px == 0.68 frame widths.
        val end = path.offsetAtFrame(29)
        assertEquals(87f / SIZE, end.dx, 0.05f)
        assertEquals(0f, end.dy, 0.05f)
        // The first sample is the origin.
        assertEquals(0f, path.offsetAtFrame(0).dx, 0.001f)
        // One second of travel at 30 fps lands on frame 29.
        assertEquals(end.dx, path.offsetAtMs(29 * 1000L / 30L).dx, 0.05f)
    }

    @Test
    fun displacementIsRelativeToTheAnchor() {
        val frames = (0 until 20).map { step -> texture(31, shiftX = step * 2) }
        val path = CameraMotionAccumulator.analyze(frames.asSequence(), SIZE, 30f)
        val anchor = 300L
        val later = 600L
        val displacement = path.displacement(anchor, later)
        val direct = path.offsetAtMs(later).dx - path.offsetAtMs(anchor).dx
        assertEquals(direct, displacement.dx, 1e-6f)
        assertTrue(abs(displacement.dx) > 0.05f)
        // Same instant means no displacement at all.
        assertEquals(0f, path.displacement(later, later).dx, 1e-6f)
    }

    @Test
    fun pathSurvivesSerializationRoundTrip() {
        val frames = (0 until 12).map { step -> texture(41, shiftX = step * 4) }
        val path = CameraMotionAccumulator.analyze(frames.asSequence(), SIZE, 30f)
        val restored = CameraPath.fromByteArray(path.toByteArray())
        assertNotNull(restored)
        assertEquals(path.frameCount, restored!!.frameCount)
        assertEquals(path.frameRateHz, restored.frameRateHz, 1e-6f)
        for (i in 0 until path.frameCount) {
            assertEquals(path.offsetAtFrame(i).dx, restored.offsetAtFrame(i).dx, 1e-6f)
            assertEquals(path.offsetAtFrame(i).dy, restored.offsetAtFrame(i).dy, 1e-6f)
        }
    }

    @Test
    fun corruptBlobIsRejected() {
        assertEquals(null, CameraPath.fromByteArray(null))
        assertEquals(null, CameraPath.fromByteArray(ByteArray(4)))
        assertEquals(null, CameraPath.fromByteArray(ByteArray(64) { 0x7F }))
    }

    @Test
    fun offsetsAreNormalizedSoResolutionDoesNotMatter() {
        // A 6 px shift on a 128 px frame is 6/128 of the frame.
        val path = CameraMotionAccumulator.analyze(
            listOf(texture(7), texture(7, shiftX = 6)).asSequence(),
            SIZE,
            30f,
        )
        assertEquals(6f / SIZE, path.offsetAtFrame(1).dx, 1f / SIZE)
    }
}
