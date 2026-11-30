package com.abufaisal.nutday

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abufaisal.nutday.domain.model.LabelData
import com.abufaisal.nutday.domain.model.LabelStyle
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.model.Project
import com.abufaisal.nutday.domain.model.VideoQuality
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.media.ExportOutcome
import com.abufaisal.nutday.media.ExportRequest
import com.abufaisal.nutday.media.VideoExporter
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Produces the three artifacts used to verify the live model, the retro profile and the sticker
 * animation. Every export lands in the app's external files dir so it can be pulled and probed with
 * ffprobe; a rerun overwrites it.
 *
 * All three use the same markers and the same overlays, so the only variable is the model itself:
 *
 *  - `export_flags_off.mp4`  live shots, 1x gaps, 720p   (the shipped default)
 *  - `export_flags_on.mp4`   frozen holds, time-lapsed   (both legacy flags on, frozen background)
 *  - `export_retro.mp4`      live shots, 360p @ 400 kbps (the retro profile)
 *
 * The sticker sits on shot 0 at a known position. In `export_flags_on.mp4` the footage behind it is
 * a frozen still, so any pixel change inside the sticker box can only come from the sticker.
 */
@RunWith(AndroidJUnit4::class)
class LiveModelExportTest {

    private val markers = listOf(500L, 8_000L, 12_500L)
    private val recordingMs = 13_000L

    /** Where the sticker is drawn, in normalized canvas coordinates. */
    private val stickerX = 0.70f
    private val stickerY = 0.30f

    @Test
    fun liveDefaultKeepsTheWholeRecording() = runBlocking {
        val (timeline, outcome, file) = export(
            fileName = "export_flags_off.mp4",
            quality = VideoQuality.P720,
            freezeHolds = false,
            timeLapse = false,
        )
        assertTrue("no frozen hold survives", timeline.segments.none { it.type.name == "HOLD" })
        assertTrue(
            "shots play slow",
            timeline.segments.filter { it.type.name == "SHOT" }.all { it.speed < 1f },
        )
        assertTrue(
            "travel plays fast",
            timeline.segments.filter { it.type.name == "TRANSITION" }.all { it.speed > 1f },
        )
        assertEquals(
            "the movie is the take, retimed",
            timeline.segments.sumOf { it.compositionDurationMs },
            timeline.durationMs,
        )
        assertEquals("nothing before the first marker", 0L, timeline.segments.first().sourceStartMs)
        assertEquals("nothing after the recording", recordingMs, timeline.segments.last().sourceEndMs)
        assertEquals(
            "encoded duration follows the composition timeline",
            timeline.durationMs.toDouble(),
            outcome.durationMs.toDouble(),
            150.0,
        )
        assertTrue("export exists", file.exists())
    }

    @Test
    fun frozenFlagsStillWork() = runBlocking {
        val (timeline, outcome, file) = export(
            fileName = "export_flags_on.mp4",
            quality = VideoQuality.P720,
            freezeHolds = true,
            timeLapse = true,
        )
        assertEquals("three frozen holds", 3, timeline.segments.count { it.type.name == "HOLD" })
        assertTrue("transitions are still compressed", timeline.segments.any { it.speed > 1f })
        assertEquals(
            "encoded duration follows the composition timeline",
            timeline.durationMs.toDouble(),
            outcome.durationMs.toDouble(),
            150.0,
        )
        assertTrue("export exists", file.exists())
    }

    @Test
    fun retroProfileMatchesTheTarget() = runBlocking {
        val (timeline, outcome, file) = export(
            fileName = "export_retro.mp4",
            quality = VideoQuality.RETRO,
            freezeHolds = false,
            timeLapse = false,
        )
        assertEquals("square 360 output", 360, outcome.width)
        assertEquals("square 360 output", 360, outcome.height)
        assertTrue("a 13 s 360p story stays small", file.length() in 200_000..1_500_000)
        assertEquals(timeline.durationMs.toDouble(), outcome.durationMs.toDouble(), 150.0)
        assertTrue("audio track kept", outcome.hasAudio)
    }

    @Test
    fun defaultsAreLiveAndOneX() {
        assertEquals(false, TimingConfig.FREEZE_HOLDS_ENABLED)
        assertEquals(false, TimingConfig.TIMELAPSE_ENABLED)
        val timeline = StoryTimeline.fromMarkers(markers, recordingMs)
        assertEquals(3, timeline.segments.count { it.type.name == "SHOT" })
        assertTrue(timeline.segments.none { it.type.name == "HOLD" })
    }

    private suspend fun export(
        fileName: String,
        quality: VideoQuality,
        freezeHolds: Boolean,
        timeLapse: Boolean,
    ): Triple<StoryTimeline, ExportOutcome, File> {
        val context: Context = ApplicationProvider.getApplicationContext()
        val source = File(context.cacheDir, "live_model_source.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample_story.mp4").use { input ->
            source.outputStream().use { output -> input.copyTo(output) }
        }
        val project = Project(
            id = 7,
            createdAt = 0,
            updatedAt = 0,
            videoPath = source.absolutePath,
            videoDurationMs = recordingMs,
            markersMs = markers,
            overlays = listOf(
                Overlay(
                    id = "label-live",
                    type = OverlayType.LABEL,
                    shotIndex = 1,
                    x = 0.5f,
                    y = 0.72f,
                    label = LabelData(text = "GRANDMA\nMARJIE", style = LabelStyle.SOLID),
                    trackCamera = false,
                ),
                Overlay(
                    id = "sticker-live",
                    type = OverlayType.STICKER,
                    shotIndex = 0,
                    x = stickerX,
                    y = stickerY,
                    stickerId = "stars",
                    trackCamera = false,
                ),
            ),
        )
        val timeline = StoryTimeline.fromMarkers(
            markers = markers,
            recordingDurationMs = recordingMs,
            timeLapse = timeLapse,
            freezeHolds = freezeHolds,
        )
        val output = File(context.getExternalFilesDir(null), fileName)
        if (output.exists()) output.delete()
        val outcome = VideoExporter(context).export(
            ExportRequest(
                project = project,
                quality = quality,
                keepAudio = true,
                outputPath = output.absolutePath,
                timeLapse = timeLapse,
                freezeHolds = freezeHolds,
            ),
        )
        return Triple(timeline, outcome, output)
    }
}
