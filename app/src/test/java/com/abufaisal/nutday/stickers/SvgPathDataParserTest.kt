package com.abufaisal.nutday.stickers

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgPathDataParserTest {
    private companion object {
        val MANIFEST_JSON = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    }

    @Test
    fun parsesAbsoluteCommands() {
        val commands = SvgPathDataParser.parse("M 10 20 L 30 40 H 50 V 60 Z")
        assertEquals(5, commands.size)
        assertEquals(PathCommand.MoveTo(10f, 20f), commands[0])
        assertEquals(PathCommand.LineTo(30f, 40f), commands[1])
        assertEquals(PathCommand.LineTo(50f, 40f), commands[2])
        assertEquals(PathCommand.LineTo(50f, 60f), commands[3])
        assertEquals(PathCommand.Close, commands[4])
    }

    @Test
    fun parsesRelativeCommandsAndImplicitRepetition() {
        val commands = SvgPathDataParser.parse("m10,10 l20,0 0,20 z")
        assertEquals(PathCommand.MoveTo(10f, 10f), commands[0])
        assertEquals(PathCommand.LineTo(30f, 10f), commands[1])
        assertEquals(PathCommand.LineTo(30f, 30f), commands[2])
        assertEquals(PathCommand.Close, commands.last())
    }

    @Test
    fun convertsQuadraticAndSmoothCurvesToCubics() {
        val commands = SvgPathDataParser.parse("M0,0 Q10,20 20,0 T40,0 S60,20 80,0")
        val cubics = commands.filterIsInstance<PathCommand.CubicTo>()
        assertEquals(3, cubics.size)
        assertEquals(20f, cubics[0].x, 0.001f)
        assertEquals(0f, cubics[0].y, 0.001f)
        assertEquals(40f, cubics[1].x, 0.001f)
        assertEquals(80f, cubics[2].x, 0.001f)
    }

    @Test
    fun convertsArcsAndEndsAtRequestedPoint() {
        val commands = SvgPathDataParser.parse("M10,50 A40,40 0 0 1 90,50")
        val cubics = commands.filterIsInstance<PathCommand.CubicTo>()
        assertTrue(cubics.isNotEmpty())
        assertTrue(abs(cubics.last().x - 90f) < 0.01f)
        assertTrue(abs(cubics.last().y - 50f) < 0.01f)
    }

    @Test
    fun affineTransformsComposeInSvgOrder() {
        val scale = Affine.scale(2f)
        val translate = Affine.translate(5f, 7f)
        // SVG transform lists post-multiply: translate then scale reads as T * S.
        val point = translate * scale
        assertEquals(15f, point.mapX(5f, 0f), 0.001f)
        assertEquals(7f, point.mapY(0f, 0f), 0.001f)
    }

    @Test
    fun parsesTransformList() {
        val transform = TransformParser.parse("translate(10 20) scale(2) rotate(90)")
        assertTrue(transform.mapX(0f, 0f).isFinite())
        assertTrue(transform.mapY(0f, 0f).isFinite())
    }

    @Test
    fun parsesManifestJson() {
        val json = """
            {"pack_version":1,"name":"Test","total_stickers":1,"stickers":[
              {"id":"demo","name":"Demo","category":"decor","tags":["star"],
               "class":"outline-fill","tintable":true,"source_file_id":"1","source_index":1,
               "bbox":[0,0,100,100],"path_count":1,"total_length":10,
               "recommended_draw_ms":600,"reveal_mode":"mask","mask_stroke_width":8,
               "svg":"decor/demo.svg","thumb":"previews/thumbs/demo.png"}]}
        """.trimIndent()
        val manifest = MANIFEST_JSON.decodeFromString<StickerPackManifest>(json)
        assertEquals(1, manifest.stickers.size)
        assertEquals("outline-fill", manifest.stickers[0].stickerClass)
        assertEquals(listOf("star"), manifest.stickers[0].tags)
    }

    @Test
    fun truncatedMoveDoesNotThrow() {
        assertEquals(emptyList<PathCommand>(), SvgPathDataParser.parse("M10"))
    }

    @Test
    fun truncatedCubicDoesNotThrow() {
        assertEquals(emptyList<PathCommand>(), SvgPathDataParser.parse("C 1 2 3"))
    }

    @Test
    fun truncatedArcDoesNotThrow() {
        assertEquals(emptyList<PathCommand>(), SvgPathDataParser.parse("A 5 5 0 0"))
    }

    @Test
    fun truncatedCommandKeepsEarlierCommands() {
        assertEquals(
            listOf(PathCommand.MoveTo(0f, 0f)),
            SvgPathDataParser.parse("M0,0 C 1 2 3"),
        )
    }
}
