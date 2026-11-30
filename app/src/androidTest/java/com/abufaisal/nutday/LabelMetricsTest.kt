package com.abufaisal.nutday

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abufaisal.nutday.domain.model.LabelData
import com.abufaisal.nutday.domain.model.LabelFont
import com.abufaisal.nutday.domain.model.LabelStyle
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.timing.ShotWindow
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimelineSegment
import com.abufaisal.nutday.overlay.OverlayRenderer
import java.io.File
import java.io.FileOutputStream
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Renders a caption on a flat background and writes it out, so the box geometry can be measured
 * with a script instead of eyeballed from a compressed export. Artifacts land in the app's external
 * files dir as `label_solid.png` and `label_single.png`.
 */
@RunWith(AndroidJUnit4::class)
class LabelMetricsTest {

    private fun timeline(): StoryTimeline {
        val markers = listOf(0L, 5_100L, 10_200L)
        val segments = mutableListOf<TimelineSegment>()
        var cursor = 0L
        markers.forEachIndexed { index, marker ->
            segments += TimelineSegment(
                type = SegmentType.SHOT,
                shotIndex = index,
                sourceStartMs = marker,
                sourceEndMs = marker + 2_500L,
                compositionStartMs = cursor,
                compositionEndMs = cursor + 2_500L,
            )
            cursor += 2_500L
        }
        val shots = markers.mapIndexed { index, marker ->
            ShotWindow(
                index = index,
                markerMs = marker,
                startMs = marker,
                endMs = marker + 2_500L,
                compositionStartMs = index * 2_500L,
                compositionEndMs = index * 2_500L + 2_500L,
            )
        }
        return StoryTimeline(12_700L, shots, segments)
    }

    @Test
    fun writesCaptionScreensForMeasurement() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val cases = mapOf(
            "label_solid.png" to "GRANDMA\nMARJIE",
            "label_single.png" to "CAKE FIRST!",
        )
        for ((fileName, text) in cases) {
            val renderer = OverlayRenderer(context)
            renderer.setStory(
                timeline = timeline(),
                overlays = listOf(
                    Overlay(
                        id = "caption",
                        type = OverlayType.LABEL,
                        shotIndex = 0,
                        x = 0.5f,
                        y = 0.5f,
                        label = LabelData(
                            text = text,
                            style = LabelStyle.SOLID,
                            font = LabelFont.LATIN,
                        ),
                        trackCamera = false,
                    ),
                ),
                storyDurationMs = 12_700L,
                watermarkEnabled = false,
            )
            val size = 720
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            // 1 000 ms into the shot: past the 450 ms entrance, so alpha and scale are final.
            renderer.drawComposition(canvas, 1_000L, size, size)
            val out = File(context.getExternalFilesDir(null), fileName)
            FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            renderer.clearCaches()
        }
    }
}
