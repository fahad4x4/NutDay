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
import com.abufaisal.nutday.media.ExportRequest
import com.abufaisal.nutday.media.VideoExporter
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exports a story whose single overlay lives on shot 1 only, so the produced file can be scanned
 * frame by frame to confirm the overlay appears exactly during that shot and nowhere else.
 */
@RunWith(AndroidJUnit4::class)
class OverlayPresenceExportTest {

    @Test
    fun exportsStoryWithOneOverlayOnTheMiddleShot() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val source = File(context.cacheDir, "presence_source.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("sample_story.mp4").use { input ->
            source.outputStream().use { output -> input.copyTo(output) }
        }
        val markers = listOf(0L, 5_100L, 10_200L)
        val recording = 12_700L
        val timeline = StoryTimeline.fromMarkers(markers, recording)
        val project = Project(
            id = 11,
            createdAt = 0,
            updatedAt = 0,
            videoPath = source.absolutePath,
            videoDurationMs = recording,
            markersMs = markers,
            overlays = listOf(
                Overlay(
                    id = "only-middle",
                    type = OverlayType.LABEL,
                    shotIndex = 1,
                    x = 0.5f,
                    y = 0.5f,
                    label = LabelData(text = "MIDDLE", style = LabelStyle.SOLID),
                    trackCamera = false,
                ),
            ),
        )
        val output = File(context.getExternalFilesDir(null), "export_presence.mp4")
        if (output.exists()) output.delete()
        VideoExporter(context).export(
            ExportRequest(
                project = project,
                quality = VideoQuality.P720,
                keepAudio = true,
                outputPath = output.absolutePath,
                freezeHolds = false,
                timeLapse = false,
            ),
        )
        println("timeline: " + timeline.segments.joinToString { "${it.type}@${it.compositionStartMs}-${it.compositionEndMs}" })
    }
}
