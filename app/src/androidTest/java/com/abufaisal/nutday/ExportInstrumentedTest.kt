package com.abufaisal.nutday

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abufaisal.nutday.domain.model.LabelData
import com.abufaisal.nutday.domain.model.LabelStyle
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.model.Project
import com.abufaisal.nutday.domain.model.VideoQuality
import com.abufaisal.nutday.media.ExportRequest
import com.abufaisal.nutday.media.VideoExporter
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end smoke test for the export pipeline: real Media3 Transformer, real hardware/software
 * H.264 + AAC encoding, real overlay bitmap. Runs on a device or emulator.
 */
@RunWith(AndroidJUnit4::class)
class ExportInstrumentedTest {
    @Test
    fun exportsSquareMp4WithExpectedDuration() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val source = File(context.cacheDir, "spike_source.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample_story.mp4").use { input ->
            source.outputStream().use { output -> input.copyTo(output) }
        }
        val project = Project(
            id = 1,
            createdAt = 0,
            updatedAt = 0,
            videoPath = source.absolutePath,
            videoDurationMs = 13_000,
            markersMs = listOf(1_000, 5_000, 9_000),
            overlays = listOf(
                Overlay(
                    id = "label-1",
                    type = OverlayType.LABEL,
                    shotIndex = 0,
                    x = 0.5f,
                    y = 0.32f,
                    label = LabelData(text = "MORNING", style = LabelStyle.SOLID),
                ),
                Overlay(
                    id = "sticker-1",
                    type = OverlayType.STICKER,
                    shotIndex = 1,
                    x = 0.68f,
                    y = 0.68f,
                    stickerId = "stars",
                ),
            ),
        )
        val output = File(context.cacheDir, "spike_export.mp4")
        val outcome = VideoExporter(context).export(
            ExportRequest(
                project = project,
                quality = VideoQuality.P720,
                keepAudio = true,
                outputPath = output.absolutePath,
            ),
        )
        assertTrue("export exists", output.exists())
        assertTrue("export is non-trivial", output.length() > 50_000)
        assertEquals("square output is 720x720", 720, outcome.width)
        assertEquals("square output is 720x720", 720, outcome.height)
        assertTrue("duration around 11s", outcome.durationMs in 9_000..13_000)
        assertTrue("audio track kept", outcome.hasAudio)

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(output.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt()
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong()
            assertEquals(720, width)
            assertEquals(720, height)
            assertTrue("mp4 has a duration", (duration ?: 0) > 8_000)
        } finally {
            retriever.release()
            source.delete()
            output.delete()
        }
    }
}
