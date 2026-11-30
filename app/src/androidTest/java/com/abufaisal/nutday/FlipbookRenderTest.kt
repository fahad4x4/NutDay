package com.abufaisal.nutday

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.ShotWindow
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimelineSegment
import com.abufaisal.nutday.overlay.OverlayRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end check of the flipbook path: a pack is imported, its frames are decoded, and the same
 * overlay renders differently as time advances.
 *
 * The artwork is generated here (a dot travelling across the frame) so the test carries no
 * third-party images.
 */
@RunWith(AndroidJUnit4::class)
class FlipbookRenderTest {

    private val packId = "dot"
    private val frameCount = 6

    @Test
    fun importedFlipbookAnimatesInTheComposition() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        // Never touch the pack installed on the device: import into a scratch directory.
        val scratch = File(context.cacheDir, "flipbook_under_test").apply {
            deleteRecursively()
            mkdirs()
        }
        writeInboxPack(context)
        val repository = ImportedStickerRepository(context)
        repository.packDirOverride = scratch

        assertTrue("pack imported from the inbox", repository.importFromInbox())
        val sticker = repository.sticker(packId)
        assertTrue("flipbook sticker loaded", sticker?.data?.isFlipbook == true)
        assertEquals(frameCount, sticker?.frameFiles?.size)

        val frames = repository.ensureFrames(packId)
        assertEquals("every frame decoded", frameCount, frames?.size)

        val renderer = OverlayRenderer(
            context = context,
            importedProvider = repository::cachedArtwork,
            importedFrameProvider = repository::cachedFlipbook,
        )
        renderer.setStory(
            timeline = timeline(),
            overlays = listOf(
                Overlay(
                    id = "flip",
                    type = OverlayType.STICKER,
                    shotIndex = 0,
                    x = 0.5f,
                    y = 0.5f,
                    stickerId = "${ImportedStickerRepository.PREFIX}$packId",
                    trackCamera = false,
                ),
            ),
            storyDurationMs = 2_500L,
            watermarkEnabled = false,
        )

        // 500 ms is past the 450 ms caption/overlay entrance, so alpha and scale are final.
        val first = render(renderer, 500L)
        val later = render(renderer, 700L)
        val painted = countPainted(first)
        assertTrue("the sticker is drawn at all ($painted px)", painted > 200)
        assertTrue("the sticker is drawn later too", countPainted(later) > 200)
        val start = centroidX(first)
        val moved = centroidX(later)
        assertTrue(
            "the artwork must travel between frames (x %.1f -> %.1f)".format(start, moved),
            kotlin.math.abs(moved - start) > 3f,
        )
        // A looping six-frame sequence at 10 fps is 600 ms long, so 600 ms is back at frame 0.
        val looped = render(renderer, 500L + 1_000L * frameCount / 10L)
        assertEquals(
            "a full loop returns to the first frame",
            countPainted(first).toFloat(),
            countPainted(looped).toFloat(),
            3f,
        )
        assertEquals("and to the same position", start, centroidX(looped), 1.5f)
        renderer.clearCaches()
        scratch.deleteRecursively()
        Unit
    }

    private fun render(renderer: OverlayRenderer, timeMs: Long): Bitmap {
        val size = 240
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)
        renderer.drawComposition(canvas, timeMs, size, size)
        return bitmap
    }

    private fun countPainted(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { Color.alpha(it) > 24 }
    }

    /** Mean x of the painted pixels, which is where the travelling dot sits. */
    private fun centroidX(bitmap: Bitmap): Float {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var sum = 0L
        var count = 0L
        for (index in pixels.indices) {
            if (Color.alpha(pixels[index]) > 24) {
                sum += index % bitmap.width
                count++
            }
        }
        return if (count == 0L) -1f else sum.toFloat() / count
    }

    private fun difference(a: Bitmap, b: Bitmap): Int {
        val pa = IntArray(a.width * a.height)
        val pb = IntArray(b.width * b.height)
        a.getPixels(pa, 0, a.width, 0, 0, a.width, a.height)
        b.getPixels(pb, 0, b.width, 0, 0, b.width, b.height)
        return pa.indices.count { pa[it] != pb[it] }
    }

    private fun timeline(): StoryTimeline {
        val shot = ShotWindow(
            index = 0,
            markerMs = 0L,
            startMs = 0L,
            endMs = 2_500L,
            compositionStartMs = 0L,
            compositionEndMs = 2_500L,
        )
        val segment = TimelineSegment(
            type = SegmentType.SHOT,
            shotIndex = 0,
            sourceStartMs = 0L,
            sourceEndMs = 2_500L,
            compositionStartMs = 0L,
            compositionEndMs = 2_500L,
        )
        return StoryTimeline(2_500L, listOf(shot), listOf(segment))
    }

    /** Writes a six-frame pack with a white dot that travels left to right. */
    private fun writeInboxPack(context: Context) {
        val root = File(context.filesDir, "stickers_inbox/pack")
        root.deleteRecursively()
        val framesDir = File(root, "frames").apply { mkdirs() }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        for (index in 0 until frameCount) {
            val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val x = 12f + index * 12f
            canvas.drawCircle(x, 48f, 10f, paint)
            FileOutputStream(File(framesDir, "%03d.png".format(index))).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        val frames = (0 until frameCount).joinToString(",") { "\"frames/%03d.png\"".format(it) }
        File(root, "manifest.json").writeText(
            """
            {
              "pack_version": 1,
              "name": "test",
              "coordinate_size": 512,
              "total_stickers": 1,
              "stickers": [
                {
                  "id": "$packId",
                  "name": "Dot",
                  "category": "animated",
                  "class": "color",
                  "svg": "",
                  "thumb": "",
                  "frames": [$frames],
                  "fps": 10,
                  "loop": true
                }
              ]
            }
            """.trimIndent(),
        )
    }
}
