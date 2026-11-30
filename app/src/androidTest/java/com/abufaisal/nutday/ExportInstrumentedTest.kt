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
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimingConfig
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
                // The frozen-keyframe smoke test: three stills, no transition.
                freezeHolds = true,
            ),
        )
        assertTrue("export exists", output.exists())
        assertTrue("export is non-trivial", output.length() > 50_000)
        assertEquals("square output is 720x720", 720, outcome.width)
        assertEquals("square output is 720x720", 720, outcome.height)
        // Three frozen holds and no transition (both taps land inside the freeze wait).
        assertTrue("duration is three holds", outcome.durationMs in 14_500..15_500)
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

    /**
     * The same pipeline with a gap long enough to be time-lapsed, exported with the retiming on and
     * with it off. Both artifacts stay in the app's external files dir so they can be pulled and
     * probed with ffprobe; the next run overwrites them.
     */
    @Test
    fun exportsTimeLapsedTransitionsAndKeepsAudioInSync(): Unit = runBlocking {
        val (timeline, outcome, output) = exportStory(timeLapse = true, fileName = "export_timelapse_on.mp4")
        val transitions = timeline.segments.filter { it.type == SegmentType.TRANSITION }
        assertTrue("the retimed model still has a transition", transitions.isNotEmpty())
        val transition = transitions.first()
        assertTrue(
            "${transition.sourceDurationMs} ms of footage must be shorter in the movie",
            transition.compositionDurationMs < transition.sourceDurationMs,
        )
        assertEquals(
            "the gap is compressed to the transition target",
            TimingConfig.TRANSITION_TARGET_MS,
            transition.compositionDurationMs,
        )
        assertEquals(
            "3 holds plus the sped-up gaps",
            3 * TimingConfig.HOLD_MS + transitions.sumOf { it.compositionDurationMs },
            timeline.durationMs,
        )
        assertTrue("export exists", output.exists())
        assertEquals(
            "encoded duration follows the composition timeline",
            timeline.durationMs.toDouble(),
            outcome.durationMs.toDouble(),
            120.0,
        )
        assertTrue("audio track kept", outcome.hasAudio)
    }

    /**
     * The shipped default: every gap keeps its real length, so the movie is the whole recording.
     * The artifact is kept for the ffprobe comparison against the time-lapsed export above.
     */
    @Test
    fun exportsNormalSpeedStoryMatchingTheReference(): Unit = runBlocking {
        val (timeline, outcome, output) = exportStory(timeLapse = false, fileName = "export_timelapse_off.mp4")
        assertTrue("every segment plays at 1x", timeline.segments.all { it.speed == 1f })
        val transitions = timeline.segments.filter { it.type == SegmentType.TRANSITION }
        assertTrue("the raw gaps survive at normal speed", transitions.isNotEmpty())
        for (transition in transitions) {
            assertEquals(
                "at normal speed the gap keeps its real length",
                transition.sourceDurationMs,
                transition.compositionDurationMs,
            )
        }
        assertEquals(
            "3 holds plus the whole gap",
            3 * TimingConfig.HOLD_MS + transitions.sumOf { it.compositionDurationMs },
            timeline.durationMs,
        )
        assertEquals(
            "encoded duration follows the composition timeline",
            timeline.durationMs.toDouble(),
            outcome.durationMs.toDouble(),
            120.0,
        )
        assertTrue("export exists", output.exists())
        assertTrue("audio track kept", outcome.hasAudio)
    }

    private suspend fun exportStory(
        timeLapse: Boolean,
        fileName: String,
    ): Triple<StoryTimeline, com.abufaisal.nutday.media.ExportOutcome, File> {
        val context: Context = ApplicationProvider.getApplicationContext()
        val source = File(context.cacheDir, "timelapse_source.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample_story.mp4").use { input ->
            source.outputStream().use { output -> input.copyTo(output) }
        }
        // 0.5 s -> 8.0 s leaves 3.2 s of footage after the 4.3 s freeze wait; 8.0 s -> 12.5 s does not.
        val markers = listOf(500L, 8_000L, 12_500L)
        val timeline = StoryTimeline.fromMarkers(markers, 13_000L, timeLapse = timeLapse, freezeHolds = true)
        val project = Project(
            id = 2,
            createdAt = 0,
            updatedAt = 0,
            videoPath = source.absolutePath,
            videoDurationMs = 13_000,
            markersMs = markers,
            overlays = listOf(
                Overlay(
                    id = "label-timelapse",
                    type = OverlayType.LABEL,
                    shotIndex = 1,
                    x = 0.5f,
                    y = 0.4f,
                    label = LabelData(text = "TIME LAPSE", style = LabelStyle.SOLID),
                ),
            ),
        )
        val output = File(context.getExternalFilesDir(null), fileName)
        if (output.exists()) output.delete()
        val outcome = VideoExporter(context).export(
            ExportRequest(
                project = project,
                quality = VideoQuality.P720,
                keepAudio = true,
                outputPath = output.absolutePath,
                timeLapse = timeLapse,
                freezeHolds = true,
            ),
        )
        return Triple(timeline, outcome, output)
    }
}
