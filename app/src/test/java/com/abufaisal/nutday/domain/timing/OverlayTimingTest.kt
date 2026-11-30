package com.abufaisal.nutday.domain.timing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayTimingTest {

    @Test
    fun labelFadesAndPopsInAfterShotStart() {
        val atZero = OverlayTiming.shotOverlayState(0, 3_000, false, 10_000, 0)
        assertEquals(0f, atZero.alpha, 0.001f)
        assertEquals(0f, atZero.enterProgress, 0.001f)

        val halfway = OverlayTiming.shotOverlayState(
            TimingConfig.LABEL_ENTER_MS / 2, 3_000, false, 10_000, 225,
        )
        assertEquals(0.5f, halfway.alpha, 0.02f)

        val entered = OverlayTiming.shotOverlayState(
            TimingConfig.LABEL_ENTER_MS, 3_000, false, 10_000, 450,
        )
        assertEquals(1f, entered.alpha, 0.001f)
        assertEquals(1f, entered.enterProgress, 0.001f)

        assertEquals(TimingConfig.LABEL_ENTER_SCALE_FROM, OverlayTiming.enterScale(0f), 0.001f)
        assertEquals(1f, OverlayTiming.enterScale(1f), 0.001f)
        assertTrue(OverlayTiming.enterScale(0f) < OverlayTiming.enterScale(1f))
    }

    @Test
    fun exitFadesInPlaceWithoutMovingOrShrinking() {
        val shotDuration = 3_000L
        val exitMs = TimingConfig.LABEL_EXIT_MS
        val half = OverlayTiming.shotOverlayState(
            localTimeMs = shotDuration + exitMs / 2,
            shotDurationMs = shotDuration,
            isLastShot = false,
            storyDurationMs = 10_000,
            compositionTimeMs = shotDuration + exitMs / 2,
        )
        assertEquals(0.5f, half.alpha, 0.02f)
        // The scale is pinned at its final value during the exit, so the label never shrinks.
        assertEquals(1f, OverlayTiming.enterScale(half.enterProgress), 0.001f)
    }

    @Test
    fun captionMetricsMatchTheReferenceProportions() {
        val textSize = 1080f * TimingConfig.LABEL_BASE_TEXT_FRACTION
        val boxHeight = textSize * TimingConfig.LABEL_SOLID_BOX_FACTOR
        // One marker stroke is ~12.5% of the design square by construction, which measures ~13.6%
        // once the per-line lean and antialiasing are included, exactly like the reference.
        assertEquals(0.124f, boxHeight / 1080f, 0.004f)

        // League Gothic's cap height is 0.88 x the font size (measured on device), and the reference
        // stroke is ~1.8x the cap height. Horizontal padding is 0.34 x font size = ~0.39 x cap.
        val capHeight = textSize * 0.88f
        assertEquals(1.58f, boxHeight / capHeight, 0.06f)
        assertEquals(0.39f, textSize * TimingConfig.LABEL_PAD_X_FRACTION / capHeight, 0.03f)
        // Two stacked strokes must not merge: the gap is a positive fraction of the font size.
        assertTrue(TimingConfig.LABEL_SOLID_LINE_GAP_FACTOR > 0f)
    }

    @Test
    fun labelExitsAfterTheShotEnds() {
        val half = OverlayTiming.shotOverlayState(
            localTimeMs = 3_000 + TimingConfig.LABEL_EXIT_MS / 2,
            shotDurationMs = 3_000,
            isLastShot = false,
            storyDurationMs = 10_000,
            compositionTimeMs = 3_125,
        )
        assertEquals(0.5f, half.alpha, 0.02f)
        assertEquals(0.5f, half.exitProgress, 0.02f)
        val finished = OverlayTiming.shotOverlayState(
            localTimeMs = 3_000 + TimingConfig.LABEL_EXIT_MS,
            shotDurationMs = 3_000,
            isLastShot = false,
            storyDurationMs = 10_000,
            compositionTimeMs = 3_250,
        )
        assertEquals(0f, finished.alpha, 0.001f)
    }

    @Test
    fun labelExitStillCompletesInsideASpedUpTransition() {
        // This test is about the compressed gap and the frozen hold, so it opts into both.
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 9_000),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val shot = timeline.shots[0]
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        val shotDuration = shot.compositionDurationMs
        assertEquals(TimingConfig.HOLD_MS, shotDuration)
        val end = OverlayTiming.shotOverlayState(
            localTimeMs = shotDuration + TimingConfig.LABEL_EXIT_MS,
            shotDurationMs = shotDuration,
            isLastShot = false,
            storyDurationMs = timeline.durationMs,
            compositionTimeMs = shot.compositionEndMs + TimingConfig.LABEL_EXIT_MS,
        )
        assertEquals(0f, end.alpha, 0.001f)
        // The exit runs on the composition clock, so it still fits inside the compressed gap.
        assertTrue(TimingConfig.LABEL_EXIT_MS < transition.compositionDurationMs)
        assertTrue(transition.compositionDurationMs < transition.sourceDurationMs)
        assertEquals(shot.compositionEndMs, transition.compositionStartMs)
    }

    @Test
    fun lastShotFadesOverFinalHalfSecond() {
        val before = OverlayTiming.shotOverlayState(
            localTimeMs = 2_400,
            shotDurationMs = 3_000,
            isLastShot = true,
            storyDurationMs = 10_000,
            compositionTimeMs = 9_400,
        )
        assertEquals(1f, before.alpha, 0.001f)
        val midway = OverlayTiming.shotOverlayState(
            localTimeMs = 2_750,
            shotDurationMs = 3_000,
            isLastShot = true,
            storyDurationMs = 10_000,
            compositionTimeMs = 9_750,
        )
        assertEquals(0.5f, midway.alpha, 0.02f)
        val end = OverlayTiming.shotOverlayState(
            localTimeMs = 3_000,
            shotDurationMs = 3_000,
            isLastShot = true,
            storyDurationMs = 10_000,
            compositionTimeMs = 10_000,
        )
        assertEquals(0f, end.alpha, 0.001f)
    }

    @Test
    fun labelRotationIsStableAndInRange() {
        val first = OverlayTiming.labelRotation("abc-123")
        val second = OverlayTiming.labelRotation("abc-123")
        assertEquals(first, second, 0f)
        assertTrue(first in -TimingConfig.LABEL_ROTATION_RANGE_DEG..TimingConfig.LABEL_ROTATION_RANGE_DEG)
        assertNotEquals(first, OverlayTiming.labelRotation("different"))
    }

    @Test
    fun stickerDrawOnCompletesInConfiguredWindow() {
        assertEquals(0f, OverlayTiming.stickerDrawOnProgress(0, 750), 0.001f)
        assertEquals(0.5f, OverlayTiming.stickerDrawOnProgress(375, 750), 0.001f)
        assertEquals(1f, OverlayTiming.stickerDrawOnProgress(750, 750), 0.001f)
        assertEquals(1f, OverlayTiming.stickerDrawOnProgress(5_000, 750), 0.001f)
    }

    @Test
    fun watermarkShowsAtStartAndEndOnly() {
        val duration = 12_000L
        assertEquals(1f, OverlayTiming.watermarkAlpha(0, duration), 0.001f)
        assertEquals(0f, OverlayTiming.watermarkAlpha(700, duration), 0.001f)
        assertEquals(0f, OverlayTiming.watermarkAlpha(8_000, duration), 0.001f)
        assertEquals(0f, OverlayTiming.watermarkAlpha(9_500, duration), 0.001f)
        assertEquals(0.5f, OverlayTiming.watermarkAlpha(9_600, duration), 0.02f)
        assertEquals(1f, OverlayTiming.watermarkAlpha(11_000, duration), 0.001f)
        assertEquals(1f, OverlayTiming.watermarkAlpha(12_000, duration), 0.001f)
    }
}
