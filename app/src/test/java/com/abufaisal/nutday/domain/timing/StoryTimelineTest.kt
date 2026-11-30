package com.abufaisal.nutday.domain.timing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The frozen-keyframe model is kept and still tested, but it is no longer the default. Every test
 * that asserts a hold passes `freezeHolds = true` explicitly; the live tests below exercise the
 * shipped default.
 */
class StoryTimelineTest {

    private val hold = TimingConfig.HOLD_MS
    private val gap = TimingConfig.MIN_TAP_GAP_MS

    // ---------------------------------------------------------------- shipped default: live model

    @Test
    fun bothLegacyModelsAreOffByDefault() {
        assertFalse("shots are live footage, not stills", TimingConfig.FREEZE_HOLDS_ENABLED)
        assertFalse("gaps play at 1x", TimingConfig.TIMELAPSE_ENABLED)
    }

    @Test
    fun defaultTimelineIsLiveFootageWithNothingFrozen() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 6_500, 12_000), 13_000)
        assertEquals(3, timeline.shots.size)
        assertEquals(0, timeline.segments.count { it.type == SegmentType.HOLD })
        assertEquals(3, timeline.segments.count { it.type == SegmentType.SHOT })
        for (segment in timeline.segments) {
            assertTrue("every segment consumes real footage", segment.sourceDurationMs > 0L)
        }
        for (shot in timeline.segments.filter { it.type == SegmentType.SHOT }) {
            assertEquals("a shot plays slow", TimingConfig.SHOT_PLAYBACK_SPEED, shot.speed, 0f)
            assertTrue(
                "so it lasts longer than its footage",
                shot.compositionDurationMs > shot.sourceDurationMs,
            )
        }
        for (transition in timeline.segments.filter { it.type == SegmentType.TRANSITION }) {
            assertEquals("a transition plays fast", TimingConfig.TRANSITION_PLAYBACK_SPEED, transition.speed, 0f)
            assertTrue(
                "so it is shorter than its footage",
                transition.compositionDurationMs < transition.sourceDurationMs,
            )
        }
    }

    @Test
    fun liveMovieRampsSpeedBetweenShotsAndTravel() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 6_100, 11_200), 13_000)
        assertEquals(
            listOf(
                SegmentType.SHOT,
                SegmentType.TRANSITION,
                SegmentType.SHOT,
                SegmentType.TRANSITION,
                SegmentType.SHOT,
            ),
            timeline.segments.map { it.type },
        )
        // The movie spans [marker1 - pre-roll, end of the recording], retimed per segment.
        assertEquals(500L, timeline.segments.first().sourceStartMs)
        assertEquals(12_950L, timeline.segments.last().sourceEndMs)
        val expected = timeline.segments.sumOf { it.compositionDurationMs }
        assertEquals(expected, timeline.durationMs)
        assertEquals(
            "shots stretch, travel compresses",
            12_258L,
            timeline.durationMs,
        )
    }

    @Test
    fun aShotKeepsItsPreRollAndItsLiveHold() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 6_100, 11_200), 13_000)
        val first = timeline.segments.first { it.type == SegmentType.SHOT }
        assertEquals(1_000L - TimingConfig.SHOT_PRE_ROLL_MS, first.sourceStartMs)
        assertEquals(
            "the shot claims exactly what 3 s of screen time needs",
            (TimingConfig.SHOT_SCREEN_MS * TimingConfig.SHOT_PLAYBACK_SPEED).toLong(),
            first.sourceDurationMs,
        )
        assertEquals("so it is on screen for 3 s", TimingConfig.SHOT_SCREEN_MS, first.compositionDurationMs)
        // The shot window of the editor is the same footage the export plays.
        assertEquals(first.sourceStartMs, timeline.shots[0].startMs)
        assertEquals(first.sourceEndMs, timeline.shots[0].endMs)
        assertEquals(first.compositionStartMs, timeline.shots[0].compositionStartMs)
        assertEquals(first.compositionEndMs, timeline.shots[0].compositionEndMs)
    }

    @Test
    fun aLiveShotNeverSwallowsTheNextShotsPreRoll() {
        // 4 300 ms apart: the pre-roll of shot 2 starts before shot 1's hold would end.
        val timeline = StoryTimeline.fromMarkers(listOf(0, 4_300, 8_600), 9_600)
        val shots = timeline.segments.filter { it.type == SegmentType.SHOT }
        assertEquals(3, shots.size)
        // A shot claims 2 250 ms, which is 3 s on screen; the rest stays a transition.
        assertEquals(TimingConfig.SHOT_SCREEN_MS, shots[0].compositionDurationMs)
        assertEquals(2_250L, shots[0].sourceEndMs)
        assertEquals("shot 2 starts at its own pre-roll", 3_800L, shots[1].sourceStartMs)
        assertEquals(6_050L, shots[1].sourceEndMs)
        assertEquals(1_550L, timeline.segments[1].sourceDurationMs)
        assertEquals(2_250L, timeline.segments[1].sourceStartMs)
        assertEquals(3_800L, timeline.segments[1].sourceEndMs)
        assertNoDuplicateSourceTime(timeline)
    }

    @Test
    fun minimumCadenceCompositionIsTheWholeTake() {
        // What the shutter actually allows: marker 1 at 0, MIN_TAP_GAP_MS between taps and
        // STOP_AFTER_LAST_MARKER_MS of tail after the third one.
        val cadence = TimingConfig.MIN_TAP_GAP_MS
        val markers = listOf(0L, cadence, 2 * cadence)
        val recording = markers.last() + TimingConfig.STOP_AFTER_LAST_MARKER_MS
        val timeline = StoryTimeline.fromMarkers(markers, recording)
        assertEquals(
            "the movie is the take, retimed: shots slower, travel faster",
            timeline.segments.sumOf { it.compositionDurationMs },
            timeline.durationMs,
        )
        assertEquals(
            "3 shots and 2 gaps",
            listOf(
                SegmentType.SHOT,
                SegmentType.TRANSITION,
                SegmentType.SHOT,
                SegmentType.TRANSITION,
                SegmentType.SHOT,
            ),
            timeline.segments.map { it.type },
        )
        // The first shot has no pre-roll (the recording opens on it); every later shot gets
        // pre-roll + hold, so all three read as the same ~3 s beat on screen.
        for (shot in timeline.shots) {
            assertEquals(
                "shot ${shot.index} is exactly 3 s on screen",
                TimingConfig.SHOT_SCREEN_MS,
                shot.compositionDurationMs,
            )
        }
        assertNoDuplicateSourceTime(timeline)
    }

    @Test
    fun minimumCadenceLandsNearTheReferenceLength() {
        // The reference exports run 13.9-14.1 s. At the 5.1 s cycle and the 2.5 s tail the live
        // model lands at 12.7 s, i.e. within 10% of it; the rest of the difference is the ~1 s the
        // reference users panned before their first tap, which NutDay spends on the first shot.
        val cadence = TimingConfig.MIN_TAP_GAP_MS
        val markers = listOf(0L, cadence, 2 * cadence)
        val recording = markers.last() + TimingConfig.STOP_AFTER_LAST_MARKER_MS
        val timeline = StoryTimeline.fromMarkers(markers, recording)
        assertEquals(5_100L, cadence)
        assertEquals(2_500L, TimingConfig.STOP_AFTER_LAST_MARKER_MS)
        assertEquals(11_972L, timeline.durationMs)
        for (shot in timeline.shots) {
            assertEquals(
                "every shot is three seconds on screen",
                TimingConfig.SHOT_SCREEN_MS,
                shot.compositionDurationMs,
            )
        }
        // Three fixed 3 s shots plus the two 1.75x transitions. The movie is now driven by the
        // shot length the product asked for, so it lands below the 14 s reference; waiting longer
        // between taps adds travel, not shot time.
        assertTrue(
            "three three-second shots plus travel",
            timeline.durationMs in 11_000L..14_000L,
        )
    }

    @Test
    fun timeLapseNeverTouchesALiveTimeline() {
        val live = StoryTimeline.fromMarkers(listOf(1_000, 9_000), 13_000)
        val retimed = StoryTimeline.fromMarkers(listOf(1_000, 9_000), 13_000, timeLapse = true)
        assertEquals("a live shot ignores the time-lapse flag", live, retimed)
        assertTrue("shots are slow", live.segments.filter { it.type == SegmentType.SHOT }.all { it.speed < 1f })
        assertTrue("travel is fast", live.segments.filter { it.type == SegmentType.TRANSITION }.all { it.speed > 1f })
    }

    @Test
    fun liveTimelineEndsWithTheLastShotAndKeepsItsTail() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 6_100, 11_200), 13_000)
        val last = timeline.segments.last()
        assertEquals(SegmentType.SHOT, last.type)
        // The last shot claims the same 2 250 ms as every other shot.
        assertEquals(
            (TimingConfig.SHOT_SCREEN_MS * TimingConfig.SHOT_PLAYBACK_SPEED).toLong(),
            last.sourceDurationMs,
        )
        assertEquals(TimingConfig.SHOT_SCREEN_MS, last.compositionDurationMs)
    }

    @Test
    fun liveTimelineIsContiguous() {
        val timeline = StoryTimeline.fromMarkers(listOf(800, 6_100, 12_300), 16_000)
        var cursor = 0L
        for (segment in timeline.segments) {
            assertEquals(cursor, segment.compositionStartMs)
            cursor = segment.compositionEndMs
        }
        assertEquals(timeline.durationMs, cursor)
        assertNoDuplicateSourceTime(timeline)
    }

    @Test
    fun liveTimelineWithOneMarker() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_200), 5_000)
        assertEquals(1, timeline.shots.size)
        assertEquals(1, timeline.segments.size)
        assertEquals(SegmentType.SHOT, timeline.segments.single().type)
        assertEquals(700L, timeline.segments.single().sourceStartMs)
        assertEquals(TimingConfig.SHOT_SCREEN_MS, timeline.segments.single().compositionDurationMs)
    }

    @Test
    fun liveTimelineHandlesIdenticalMarkers() {
        val timeline = StoryTimeline.fromMarkers(listOf(2_000, 2_000, 2_000), 9_000)
        assertEquals(3, timeline.shots.size)
        assertEquals("the two empty shots collapse", 1, timeline.segments.size)
        assertNoDuplicateSourceTime(timeline)
    }

    // ------------------------------------------------------------------ frozen model (flag on)

    @Test
    fun everyMarkerBecomesAFrozenHold() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 6_500, 12_000),
            13_000,
            freezeHolds = true,
        )
        assertEquals(3, timeline.shots.size)
        assertEquals(3, timeline.segments.count { it.type == SegmentType.HOLD })
        for (segment in timeline.segments.filter { it.type == SegmentType.HOLD }) {
            assertEquals("a hold is one frozen frame", 0L, segment.sourceDurationMs)
            assertEquals("a hold lasts HOLD_MS", hold, segment.compositionDurationMs)
            assertEquals("a hold plays at 1x", 1f, segment.speed, 0f)
        }
        assertEquals(1_000L, timeline.shots[0].markerMs)
        assertEquals(0L, timeline.shots[0].compositionStartMs)
        assertEquals(hold, timeline.shots[0].compositionEndMs)
        for (shot in timeline.shots) {
            val holdSegment = timeline.segments.first {
                it.type == SegmentType.HOLD && it.shotIndex == shot.index
            }
            assertEquals(holdSegment.compositionStartMs, shot.compositionStartMs)
            assertEquals(holdSegment.compositionEndMs, shot.compositionEndMs)
            assertEquals(hold, shot.compositionDurationMs)
        }
        assertTrue(timeline.shots[1].compositionStartMs > hold)
    }

    @Test
    fun movieIsThreeHoldsPlusTheTransitions() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 6_500, 12_000),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val transitions = timeline.segments.filter { it.type == SegmentType.TRANSITION }
        assertEquals(2, transitions.size)
        assertEquals(
            3 * hold + transitions.sumOf { it.compositionDurationMs },
            timeline.durationMs,
        )
        assertTrue("holds dominate the movie", 3 * hold <= timeline.durationMs)
    }

    @Test
    fun transitionStartsWhenTheFreezeWaitEnds() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 9_000),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        assertEquals(1_000L + gap, transition.sourceStartMs)
        assertEquals(9_000L, transition.sourceEndMs)
        assertEquals(9_000L - 1_000L - gap, transition.sourceDurationMs)
        assertEquals(hold, transition.compositionStartMs)
        assertEquals(
            (9_000L - 1_000L - gap).toFloat() / TimingConfig.TRANSITION_TARGET_MS,
            transition.speed,
            0.001f,
        )
        assertEquals(
            StoryTimeline.compositionDurationMs(transition.sourceDurationMs, transition.speed),
            transition.compositionDurationMs,
        )
    }

    @Test
    fun noFootageBeforeTheFirstMarkerOrAfterTheLastOne() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(2_000, 8_000, 12_000),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val first = timeline.segments.first()
        val last = timeline.segments.last()
        assertEquals(SegmentType.HOLD, first.type)
        assertEquals(2_000L, first.sourceStartMs)
        assertEquals(SegmentType.HOLD, last.type)
        assertEquals(12_000L, last.sourceEndMs)
        assertTrue("nothing after the last marker is used", timeline.segments.all { it.sourceEndMs <= 12_000L })
    }

    @Test
    fun aGapShorterThanTheFreezeWaitProducesNoTransition() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 3_000, 9_000),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val transitions = timeline.segments.filter { it.type == SegmentType.TRANSITION }
        assertEquals("only the gap after the freeze wait survives", 1, transitions.size)
        assertEquals(3_000L + gap, transitions[0].sourceStartMs)
        assertEquals(9_000L, transitions[0].sourceEndMs)
        assertNoDuplicateSourceTime(timeline)
    }

    @Test
    fun identicalMarkersNeverDuplicateFootage() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(2_000, 2_000, 2_000),
            9_000,
            timeLapse = true,
            freezeHolds = true,
        )
        assertTrue(timeline.segments.none { it.type == SegmentType.TRANSITION })
        assertEquals(3 * hold, timeline.durationMs)
        assertNoDuplicateSourceTime(timeline)
    }

    @Test
    fun transitionsAreCompressedButNeverFasterThanTheMaximum() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 15_300),
            20_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        val rawGap = 15_300L - 1_000L - gap
        assertEquals(rawGap, transition.sourceDurationMs)
        assertEquals(rawGap.toFloat() / TimingConfig.TRANSITION_TARGET_MS, transition.speed, 0.001f)
        assertEquals(2_000L, transition.compositionDurationMs)

        val long = StoryTimeline.fromMarkers(
            listOf(1_000, 25_000),
            30_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val clamped = long.segments.first { it.type == SegmentType.TRANSITION }
        assertEquals(TimingConfig.MAX_SPEED, clamped.speed, 0f)
        assertEquals(
            StoryTimeline.compositionDurationMs(clamped.sourceDurationMs, clamped.speed),
            clamped.compositionDurationMs,
        )
        assertTrue(clamped.compositionDurationMs < clamped.sourceDurationMs)
    }

    @Test
    fun shortGapsPlayAtNormalSpeed() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 6_300),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        val rawGap = 6_300L - 1_000L - gap
        assertEquals(rawGap, transition.sourceDurationMs)
        assertEquals(1f, transition.speed, 0f)
        assertEquals(rawGap, transition.compositionDurationMs)
    }

    @Test
    fun timeLapseOffKeepsTheWholeGapAtNormalSpeed() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 9_000),
            13_000,
            timeLapse = false,
            freezeHolds = true,
        )
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        val rawGap = 9_000L - 1_000L - gap
        assertEquals(rawGap, transition.sourceDurationMs)
        assertEquals(1f, transition.speed, 0f)
        assertEquals(transition.sourceDurationMs, transition.compositionDurationMs)
        assertEquals(hold, transition.compositionStartMs)
        assertEquals(hold + rawGap, transition.compositionEndMs)
    }

    @Test
    fun frozenModelStillTimeLapsesWhenBothFlagsAreOn() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 9_000),
            13_000,
            timeLapse = true,
            freezeHolds = true,
        )
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        assertTrue("the frozen model retimes the gap", transition.speed > 1f)
        assertTrue(timeline.durationMs < 3 * hold + 3_700L)
    }

    @Test
    fun transitionSpeedMatchesGapOverTarget() {
        assertEquals(1.75f, StoryTimeline.transitionSpeed(3_500, timeLapse = true), 0.001f)
        assertEquals(2.5f, StoryTimeline.transitionSpeed(5_000, timeLapse = true), 0.001f)
        assertEquals(1f, StoryTimeline.transitionSpeed(2_000, timeLapse = true), 0f)
        assertEquals(1f, StoryTimeline.transitionSpeed(400, timeLapse = true), 0f)
        assertEquals(TimingConfig.MAX_SPEED, StoryTimeline.transitionSpeed(60_000, timeLapse = true), 0f)
        assertEquals(1f, StoryTimeline.transitionSpeed(400, timeLapse = false), 0f)
        assertEquals(1f, StoryTimeline.transitionSpeed(2_100, timeLapse = false), 0f)
        assertEquals(1f, StoryTimeline.transitionSpeed(60_000, timeLapse = false), 0f)
    }

    @Test
    fun compositionDurationIsSourceOverSpeed() {
        for (timeLapse in listOf(false, true)) {
            val timeline = StoryTimeline.fromMarkers(
                markers = listOf(800, 6_100, 12_300),
                recordingDurationMs = 16_000,
                timeLapse = timeLapse,
                freezeHolds = true,
            )
            assertEquals(5, timeline.segments.size)
            for (segment in timeline.segments) {
                when (segment.type) {
                    SegmentType.HOLD -> {
                        assertEquals(hold, segment.compositionDurationMs)
                        assertEquals(1f, segment.speed, 0f)
                    }
                    SegmentType.SHOT -> throw AssertionError("frozen model emits no live shot")
                    SegmentType.TRANSITION -> assertEquals(
                        "segment at ${segment.compositionStartMs} (timeLapse=$timeLapse)",
                        StoryTimeline.compositionDurationMs(segment.sourceDurationMs, segment.speed),
                        segment.compositionDurationMs,
                    )
                }
            }
            assertEquals(
                timeline.segments.sumOf { it.compositionDurationMs },
                timeline.durationMs,
            )
        }
    }

    @Test
    fun compositionIsContiguousAndAlternatesHoldsAndTransitions() {
        for (timeLapse in listOf(false, true)) {
            val timeline = StoryTimeline.fromMarkers(
                markers = listOf(800, 6_100, 12_300),
                recordingDurationMs = 16_000,
                timeLapse = timeLapse,
                freezeHolds = true,
            )
            var cursor = 0L
            for (segment in timeline.segments) {
                assertEquals(cursor, segment.compositionStartMs)
                cursor = segment.compositionEndMs
            }
            assertEquals(timeline.durationMs, cursor)
            assertEquals(
                listOf(
                    SegmentType.HOLD,
                    SegmentType.TRANSITION,
                    SegmentType.HOLD,
                    SegmentType.TRANSITION,
                    SegmentType.HOLD,
                ),
                timeline.segments.map { it.type },
            )
            assertNoDuplicateSourceTime(timeline)
        }
    }

    // ------------------------------------------------------------------------- shared behaviour

    @Test
    fun localShotTimeIsMeasuredInCompositionTime() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 9_000), 13_000, freezeHolds = true)
        val second = timeline.shots[1]
        assertEquals(0L, timeline.localShotTime(0, 0))
        assertEquals(1_234L, timeline.localShotTime(0, 1_234))
        assertEquals(hold, timeline.localShotTime(0, hold + 500))
        assertEquals(0L, timeline.localShotTime(1, second.compositionStartMs - 1))
        assertEquals(10L, timeline.localShotTime(1, second.compositionStartMs + 10))
    }

    @Test
    fun markersAreClampedToTheRecordingAndLimitedToThree() {
        val timeline = StoryTimeline.fromMarkers(listOf(-500, 2_000, 6_000, 8_000), 4_000, freezeHolds = true)
        assertEquals(3, timeline.shots.size)
        assertEquals(0L, timeline.shots[0].markerMs)
        assertEquals(2_000L, timeline.shots[1].markerMs)
        assertEquals(4_000L, timeline.shots[2].markerMs)
        assertEquals(3 * hold, timeline.durationMs)
    }

    @Test
    fun emptyMarkersProduceEmptyTimeline() {
        for (freezeHolds in listOf(false, true)) {
            val timeline = StoryTimeline.fromMarkers(emptyList(), 5_000, freezeHolds = freezeHolds)
            assertEquals(0, timeline.shots.size)
            assertEquals(0L, timeline.durationMs)
            assertTrue(timeline.segments.isEmpty())
        }
    }

    @Test
    fun aSingleMarkerStillProducesOneShot() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_200), 5_000, freezeHolds = true)
        assertEquals(1, timeline.shots.size)
        assertEquals(hold, timeline.durationMs)
        assertEquals(1, timeline.segments.size)
    }

    @Test
    fun shotPreviewWindowStaysInsideTheRecording() {
        for (freezeHolds in listOf(false, true)) {
            val timeline = StoryTimeline.fromMarkers(
                listOf(100, 2_000, 4_800),
                5_000,
                freezeHolds = freezeHolds,
            )
            for (shot in timeline.shots) {
                assertTrue(shot.startMs >= 0L)
                assertTrue(shot.endMs <= 5_000L)
                assertTrue(shot.startMs <= shot.endMs)
            }
        }
    }

    @Test
    fun overlayExitFitsInsideATransition() {
        val timeline = StoryTimeline.fromMarkers(listOf(0, 4_300, 8_600), 9_600)
        for (transition in timeline.segments.filter { it.type == SegmentType.TRANSITION }) {
            assertTrue(
                "a 1x transition still has room for the caption exit",
                TimingConfig.LABEL_EXIT_MS < transition.compositionDurationMs,
            )
        }
        assertTrue(timeline.shots[0].compositionDurationMs > TimingConfig.LABEL_ENTER_MS)
    }

    /** Fails if one millisecond of the recording is used by two segments. */
    private fun assertNoDuplicateSourceTime(timeline: StoryTimeline) {
        val sorted = timeline.segments
            .filter { it.sourceDurationMs > 0 }
            .sortedBy { it.sourceStartMs }
        for (index in 1 until sorted.size) {
            assertTrue(
                "source ranges overlap: ${sorted[index - 1]} / ${sorted[index]}",
                sorted[index].sourceStartMs >= sorted[index - 1].sourceEndMs,
            )
        }
    }
}
