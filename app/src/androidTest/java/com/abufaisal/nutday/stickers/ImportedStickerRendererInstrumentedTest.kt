package com.abufaisal.nutday.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.overlay.OverlayRenderer
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImportedStickerRendererInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun loadAsset(name: String, kind: String): SvgArtwork {
        val svg = File(context.cacheDir, name)
        InstrumentationRegistry.getInstrumentation().context.assets.open("stickers/$name").use { input ->
            svg.outputStream().use { output -> input.copyTo(output) }
        }
        val sticker = PackSticker(
            id = "test-$kind",
            name = kind,
            category = "decor",
            stickerClass = kind,
            tintable = kind != "color",
            recommendedDrawMs = 600,
            revealMode = if (kind == "outline-fill") "mask" else "none",
            maskStrokeWidth = 26f,
            svg = name,
        )
        return SvgStickerLoader().load(sticker.id, svg, sticker)
    }

    private fun render(artwork: SvgArtwork, ageMs: Long): Bitmap {
        val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(512f / OverlayRenderer.DESIGN, 512f / OverlayRenderer.DESIGN)
        val renderer = ImportedStickerRenderer(provider = { artwork })
        renderer.draw(
            canvas,
            Overlay(
                id = "overlay",
                type = OverlayType.STICKER,
                shotIndex = 0,
                x = 0.5f,
                y = 0.5f,
                scale = 1.4f,
                stickerId = ImportedStickerRepository.PREFIX + artwork.id,
                tintArgb = if (artwork.tintable) Color.WHITE else null,
            ),
            ageMs,
            1f,
        )
        return bitmap
    }

    private fun visiblePixels(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { Color.alpha(it) > 8 }
    }

    @Test
    fun allThreeClassesRenderAndAnimate() {
        val stroke = loadAsset("stroke_sample.svg", "stroke")
        val outline = loadAsset("outline_sample.svg", "outline-fill")
        val color = loadAsset("color_sample.svg", "color")
        assertEquals(StickerKind.STROKE, stroke.kind)
        assertEquals(StickerKind.OUTLINE_FILL, outline.kind)
        assertEquals(StickerKind.COLOR, color.kind)

        val strokeStart = visiblePixels(render(stroke, 10))
        val strokeMid = visiblePixels(render(stroke, 280))
        val strokeEnd = visiblePixels(render(stroke, 1_200))
        assertTrue("stroke draws in", strokeStart < strokeMid)
        assertTrue("stroke completes", strokeMid < strokeEnd)
        assertTrue(strokeEnd > 300)

        val outlineStart = visiblePixels(render(outline, 10))
        val outlineMid = visiblePixels(render(outline, 350))
        val outlineEnd = visiblePixels(render(outline, 1_500))
        assertTrue("mask reveal starts small", outlineStart < outlineMid)
        assertTrue("mask reveal completes", outlineMid < outlineEnd)
        assertTrue(outlineEnd > 1_000)

        val colorStart = visiblePixels(render(color, 0))
        val colorEnd = visiblePixels(render(color, 900))
        assertTrue("color pops in", colorStart < colorEnd)
        assertTrue(colorEnd > 2_000)
    }

    @Test
    fun overlayRendererBoundsIncludeImportedSticker() {
        val artwork = loadAsset("stroke_sample.svg", "stroke")
        val renderer = OverlayRenderer(context, importedProvider = { artwork })
        renderer.setStory(null, emptyList(), watermarkEnabled = false)
        val overlay = Overlay(
            id = "overlay",
            type = OverlayType.STICKER,
            shotIndex = 0,
            x = 0.5f,
            y = 0.5f,
            stickerId = ImportedStickerRepository.PREFIX + artwork.id,
        )
        val bounds = renderer.overlayBounds(overlay)
        assertTrue(bounds[2] > 0f)
        assertTrue(bounds[3] > 0f)
    }
}
