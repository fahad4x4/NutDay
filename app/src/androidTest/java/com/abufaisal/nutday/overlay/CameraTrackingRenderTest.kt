package com.abufaisal.nutday.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abufaisal.nutday.domain.model.LabelData
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.motion.CameraPath
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.StoryTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end proof that the exported composition (the very same [OverlayRenderer.drawComposition]
 * path Media3 uses) moves an overlay by exactly the measured camera displacement.
 */
@RunWith(AndroidJUnit4::class)
class CameraTrackingRenderTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val canvasSize = 720

    /**
     * Linear pan: 0.4% of the frame width per frame at 10 fps, i.e. 0.04 frame width per second.
     * Long enough (8 s) to cover the source range of the transition under test.
     */
    private fun linearPath(): CameraPath {
        val frames = 80
        val offsets = FloatArray(frames * 2)
        for (i in 0 until frames) {
            offsets[i * 2] = i * 0.004f
            offsets[i * 2 + 1] = 0f
        }
        return CameraPath.fromOffsets(10f, offsets)
    }

    /**
     * Holds at 0 s / 8 s / 12.5 s: the first gap is 3.7 s of footage, so it is time-lapsed.
     *
     * These tests are about the frozen-hold model specifically (a hold must not pan, a transition
     * must follow the scene at its own speed), so they opt into both legacy flags instead of relying
     * on a default that is now live footage.
     */
    private fun timeline(): StoryTimeline {
        val markers = listOf(0L, 8_000L, 12_500L)
        return StoryTimeline.fromMarkers(
            markers,
            13_000L,
            timeLapse = true,
            freezeHolds = true,
        )
    }

    /** Composition time inside the first (sped-up) transition, [offsetMs] after it begins. */
    private fun transitionTime(offsetMs: Long): Long {
        val transition = timeline().segments.first { it.type == SegmentType.TRANSITION }
        return transition.compositionStartMs + offsetMs
    }

    private fun overlay(track: Boolean = true) = Overlay(
        id = "label-1",
        type = OverlayType.LABEL,
        shotIndex = 0,
        x = 0.5f,
        y = 0.5f,
        label = LabelData(text = "TRACK"),
        trackCamera = track,
    )

    /** Center of the yellow caption box in pixels, or null when nothing was drawn. */
    private fun captionCenter(compositionTimeMs: Long, path: CameraPath?, track: Boolean): Float? {
        val renderer = OverlayRenderer(context)
        renderer.setStory(
            timeline = timeline(),
            overlays = listOf(overlay(track)),
            storyDurationMs = timeline().durationMs,
            watermarkEnabled = false,
            cameraPath = path,
            cameraTrackingEnabled = true,
        )
        val bitmap = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            renderer.drawComposition(canvas, compositionTimeMs, canvasSize, canvasSize)

            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            val pixels = IntArray(canvasSize * canvasSize)
            bitmap.getPixels(pixels, 0, canvasSize, 0, 0, canvasSize, canvasSize)
            for (y in 0 until canvasSize) {
                for (x in 0 until canvasSize) {
                    val pixel = pixels[y * canvasSize + x]
                    val r = Color.red(pixel)
                    val g = Color.green(pixel)
                    val b = Color.blue(pixel)
                    // Caption fill is #F5C400.
                    if (r > 235 && g in 180..215 && b < 40) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                    }
                }
            }
            if (maxX < minX) return null
            return (minX + maxX) / 2f
        } finally {
            bitmap.recycle()
            renderer.clearCaches()
        }
    }

    @Test
    fun holdPinsTheOverlayToTheMarkerFrame() {
        val path = linearPath()
        val early = captionCenter(1_000L, path, track = true)
        val late = captionCenter(2_000L, path, track = true)

        assertNotNull("caption must be drawn", early)
        assertNotNull("caption must be drawn", late)
        // The hold is a still of one source frame, so tracking must not move the overlay inside it.
        assertEquals("a frozen hold must not pan", 0f, late!! - early!!, 2f)
    }

    @Test
    fun transitionAdvancesTheOverlayAtTheSegmentSpeed() {
        val path = linearPath()
        val timeline = timeline()
        val transition = timeline.segments.first { it.type == SegmentType.TRANSITION }
        val early = captionCenter(transitionTime(200), path, track = true)
        val late = captionCenter(transitionTime(1_200), path, track = true)

        assertNotNull("caption must be drawn", early)
        assertNotNull("caption must be drawn", late)

        // One composition second of a 1.85x transition == 1.85 s of a 0.04 width-per-second pan.
        val sourceSeconds = transition.speed.toDouble()
        val expected = (sourceSeconds * 0.04 * canvasSize).toFloat()
        assertEquals(
            "overlay must follow the scene at the segment's playback rate",
            expected,
            late!! - early!!,
            6f,
        )
    }

    @Test
    fun overlayWithoutTrackingStaysPut() {
        val path = linearPath()
        val early = captionCenter(transitionTime(200), path, track = false)
        val late = captionCenter(transitionTime(1_200), path, track = false)
        assertNotNull(early)
        assertNotNull(late)
        assertEquals("untracked overlay must not move", 0f, late!! - early!!, 2f)
    }

    @Test
    fun missingPathLeavesOverlayInPlace() {
        val early = captionCenter(transitionTime(200), null, track = true)
        val late = captionCenter(transitionTime(1_200), null, track = true)
        assertNotNull(early)
        assertNotNull(late)
        assertEquals(0f, late!! - early!!, 2f)
    }

    @Test
    fun overlayFarOffscreenDoesNotCrash() {
        // A path that pushes the caption far outside the frame.
        val offsets = FloatArray(80)
        for (i in 0 until 40) {
            offsets[i * 2] = i * 0.5f
        }
        val extreme = CameraPath.fromOffsets(10f, offsets)
        val renderer = OverlayRenderer(context)
        renderer.setStory(
            timeline = timeline(),
            overlays = listOf(overlay(track = true)),
            storyDurationMs = timeline().durationMs,
            watermarkEnabled = false,
            cameraPath = extreme,
            cameraTrackingEnabled = true,
        )
        val bitmap = Bitmap.createBitmap(canvasSize, canvasSize, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            renderer.drawComposition(canvas, 3_000L, canvasSize, canvasSize)
            renderer.drawComposition(canvas, 13_000L, canvasSize, canvasSize)
            assertTrue("renderer survived offscreen positions", true)
        } finally {
            bitmap.recycle()
            renderer.clearCaches()
        }
    }
}
