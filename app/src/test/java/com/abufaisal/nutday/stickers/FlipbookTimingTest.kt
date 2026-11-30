package com.abufaisal.nutday.stickers

import org.junit.Assert.assertEquals
import org.junit.Test

class FlipbookTimingTest {

    @Test
    fun startsOnTheFirstFrame() {
        assertEquals(0, FlipbookTiming.frameIndex(0, 10, 12, loop = true))
        assertEquals(0, FlipbookTiming.frameIndex(-500, 10, 12, loop = true))
    }

    @Test
    fun advancesAtTheFrameRate() {
        // 12 fps means a new frame every 83.3 ms.
        assertEquals(0, FlipbookTiming.frameIndex(83, 10, 12, loop = true))
        assertEquals(1, FlipbookTiming.frameIndex(84, 10, 12, loop = true))
        assertEquals(12, FlipbookTiming.frameIndex(1_000, 40, 12, loop = true))
        assertEquals(24, FlipbookTiming.frameIndex(2_000, 40, 12, loop = true))
    }

    @Test
    fun aLoopingSequenceWrapsAround() {
        assertEquals(0, FlipbookTiming.frameIndex(1_000, 12, 12, loop = true))
        assertEquals(3, FlipbookTiming.frameIndex(1_250, 12, 12, loop = true))
        assertEquals(0, FlipbookTiming.frameIndex(60_000, 12, 12, loop = true))
    }

    @Test
    fun aOneShotSequenceHoldsItsLastFrame() {
        assertEquals(4, FlipbookTiming.frameIndex(500, 5, 12, loop = false))
        assertEquals(4, FlipbookTiming.frameIndex(5_000, 5, 12, loop = false))
        assertEquals(4, FlipbookTiming.frameIndex(600_000, 5, 12, loop = false))
    }

    @Test
    fun degenerateInputsStayInsideTheSequence() {
        assertEquals(0, FlipbookTiming.frameIndex(1_000, 0, 12, loop = true))
        assertEquals(0, FlipbookTiming.frameIndex(1_000, 1, 12, loop = true))
        // A pack with a broken rate must not divide by zero or run faster than 60 fps.
        assertEquals(0, FlipbookTiming.frameIndex(100, 10, 0, loop = true))
        assertEquals(6, FlipbookTiming.frameIndex(100, 10, 60, loop = true))
        assertEquals(
            "an absurd rate is treated as the 60 fps ceiling",
            FlipbookTiming.frameIndex(100, 10, 60, loop = true),
            FlipbookTiming.frameIndex(100, 10, 600, loop = true),
        )
    }

    @Test
    fun durationCoversOnePass() {
        assertEquals(1_000L, FlipbookTiming.durationMs(12, 12))
        assertEquals(2_500L, FlipbookTiming.durationMs(30, 12))
        assertEquals(0L, FlipbookTiming.durationMs(0, 12))
    }
}
