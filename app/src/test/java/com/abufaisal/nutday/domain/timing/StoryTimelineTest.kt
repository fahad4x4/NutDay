package com.abufaisal.nutday.domain.timing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryTimelineTest {

    @Test
    fun shotWindowsUseConfiguredPreRollAndHold() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 5_000, 9_000), 13_000)
        assertEquals(3, timeline.shots.size)
        assertEquals(500L, timeline.shots[0].startMs)
        assertEquals(3_500L, timeline.shots[0].endMs)
        assertEquals(4_500L, timeline.shots[1].startMs)
        assertEquals(7_500L, timeline.shots[1].endMs)
        assertEquals(8_500L, timeline.shots[2].startMs)
        assertEquals(11_500L, timeline.shots[2].endMs)
    }

    @Test
    fun compositionStartsAtZeroAndConcatenatesShotsAndTransitions() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 5_000, 9_000), 13_000)
        assertEquals(11_000L, timeline.durationMs)
        assertEquals(0L, timeline.shots[0].compositionStartMs)
        assertEquals(3_000L, timeline.shots[0].compositionEndMs)
        assertEquals(4_000L, timeline.shots[1].compositionStartMs)
        assertEquals(8_000L, timeline.shots[2].compositionStartMs)
        assertEquals(11_000L, timeline.compositionEndOfShot(2))
    }

    @Test
    fun longTransitionKeepsOnlyTheLastThreeAndAHalfSeconds() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 9_000), 13_000)
        val transitions = timeline.segments.filter { it.type == SegmentType.TRANSITION }
        assertEquals(1, transitions.size)
        assertEquals(3_500L, transitions[0].durationMs)
        assertEquals(5_000L, transitions[0].sourceStartMs)
        assertEquals(8_500L, transitions[0].sourceEndMs)
        assertEquals(3_000L, transitions[0].compositionStartMs)
        assertEquals(6_500L, transitions[0].compositionEndMs)
    }

    @Test
    fun shortTransitionIsKeptWhole() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 5_000), 9_000)
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        assertEquals(1_000L, transition.durationMs)
        assertEquals(3_500L, transition.sourceStartMs)
        assertEquals(4_500L, transition.sourceEndMs)
    }

    @Test
    fun noTransitionWhenShotWindowsTouch() {
        val timeline = StoryTimeline.fromMarkers(listOf(1_000, 4_000), 9_000)
        assertTrue(timeline.segments.none { it.type == SegmentType.TRANSITION })
    }

    @Test
    fun markersAreClampedToTheRecordingAndLimitedToThree() {
        val timeline = StoryTimeline.fromMarkers(listOf(-500, 2_000, 6_000, 8_000), 4_000)
        assertEquals(3, timeline.shots.size)
        assertEquals(0L, timeline.shots[0].startMs)
        assertEquals(4_000L, timeline.shots[1].endMs)
        assertEquals(2_500L, timeline.shots[1].compositionEndMs - timeline.shots[1].compositionStartMs)
        assertTrue(timeline.durationMs <= 20_000L)
    }

    @Test
    fun emptyMarkersProduceEmptyTimeline() {
        val timeline = StoryTimeline.fromMarkers(emptyList(), 5_000)
        assertEquals(0, timeline.shots.size)
        assertEquals(0L, timeline.durationMs)
        assertTrue(timeline.segments.isEmpty())
    }

    @Test
    fun lastShotNeverExceedsMaximumRecordingLength() {
        val timeline = StoryTimeline.fromMarkers(
            listOf(1_000, 5_000, 18_000),
            TimingConfig.MAX_RECORDING_MS,
        )
        assertTrue(timeline.durationMs <= TimingConfig.MAX_RECORDING_MS)
    }
}
