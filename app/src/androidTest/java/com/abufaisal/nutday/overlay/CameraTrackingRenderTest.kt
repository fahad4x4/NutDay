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
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimingConfig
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

    /** Linear pan: 1% of the frame width per frame at 10 fps, i.e. 0.1 frame width per second. */
    private fun linearPath(): CameraPath {
        val frames = 40
        val offsets = FloatArray(frames * 2)
        for (i in 0 until frames) {
            offsets[i * 2] = i * 0.01f
            offsets[i * 2 + 1] = 0f
        }
        return CameraPath.fromOffsets(10f, offsets)
    }

    private fun timeline(): StoryTimeline {
        val markers = listOf(
            TimingConfig.SHOT_PRE_ROLL_MS,
            TimingConfig.SHOT_PRE_ROLL_MS + TimingConfig.SHUTTER_COOLDOWN_MS,
            TimingConfig.SHOT_PRE_ROLL_MS + 2 * TimingConfig.SHUTTER_COOLDOWN_MS,
        )
        val recording = markers.last() + TimingConfig.SHOT_HOLD_MS + TimingConfig.POST_ROLL_MS
        return StoryTimeline.fromMarkers(markers, recording)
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
    fun exportedOverlayFollowsTheCameraPath() {
        val path = linearPath()
        val early = captionCenter(1_000L, path, track = true)
        val late = captionCenter(2_000L, path, track = true)

        assertNotNull("caption must be drawn", early)
        assertNotNull("caption must be drawn", late)

        // 1 s of a 0.1 frame-width-per-second pan == 0.1 * 720 px == 72 px.
        val expected = 0.10f * canvasSize
        val measured = late!! - early!!
        assertEquals("overlay must follow the measured pan", expected, measured, 6f)
    }

    @Test
    fun overlayWithoutTrackingStaysPut() {
        val path = linearPath()
        val early = captionCenter(1_000L, path, track = false)
        val late = captionCenter(2_000L, path, track = false)
        assertNotNull(early)
        assertNotNull(late)
        assertEquals("untracked overlay must not move", 0f, late!! - early!!, 2f)
    }

    @Test
    fun missingPathLeavesOverlayInPlace() {
        val early = captionCenter(1_000L, null, track = true)
        val late = captionCenter(2_000L, null, track = true)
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
