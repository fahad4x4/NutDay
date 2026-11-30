package com.abufaisal.nutday.overlay

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Typeface
import androidx.annotation.StringRes
import com.abufaisal.nutday.R
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.timing.OverlayTiming
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class StickerCategory { FACES, CELEBRATE, LOVE, EXTRA }

data class StickerSpec(
    val id: String,
    @StringRes val nameRes: Int,
    val category: StickerCategory,
)

/** Original, hand-built vector artwork. No third-party sticker assets are used. */
object StickerCatalog {
    val stickers: List<StickerSpec> = listOf(
        StickerSpec("disco_ball", R.string.sticker_name_disco_ball, StickerCategory.CELEBRATE),
        StickerSpec("coffee", R.string.sticker_name_coffee, StickerCategory.EXTRA),
        StickerSpec("burst", R.string.sticker_name_burst, StickerCategory.CELEBRATE),
        StickerSpec("thumbs_up", R.string.sticker_name_thumbs_up, StickerCategory.FACES),
        StickerSpec("yeppee", R.string.sticker_name_yeppee, StickerCategory.CELEBRATE),
        StickerSpec("bunny_ears", R.string.sticker_name_bunny_ears, StickerCategory.FACES),
        StickerSpec("mustache", R.string.sticker_name_mustache, StickerCategory.FACES),
        StickerSpec("googly_eyes", R.string.sticker_name_googly_eyes, StickerCategory.FACES),
        StickerSpec("dinosaur", R.string.sticker_name_dinosaur, StickerCategory.EXTRA),
        StickerSpec("stars", R.string.sticker_name_stars, StickerCategory.LOVE),
        StickerSpec("hearts", R.string.sticker_name_hearts, StickerCategory.LOVE),
        StickerSpec("arrows", R.string.sticker_name_arrows, StickerCategory.EXTRA),
        StickerSpec("speech_burst", R.string.sticker_name_speech_burst, StickerCategory.EXTRA),
        StickerSpec("sparkles", R.string.sticker_name_sparkles, StickerCategory.LOVE),
        StickerSpec("crown", R.string.sticker_name_crown, StickerCategory.CELEBRATE),
        StickerSpec("sunglasses", R.string.sticker_name_sunglasses, StickerCategory.FACES),
        StickerSpec("clock", R.string.sticker_name_clock, StickerCategory.EXTRA),
        StickerSpec("wow", R.string.sticker_name_wow, StickerCategory.EXTRA),
        StickerSpec("rainbow", R.string.sticker_name_rainbow, StickerCategory.LOVE),
        StickerSpec("flower", R.string.sticker_name_flower, StickerCategory.LOVE),
        StickerSpec("lightning", R.string.sticker_name_lightning, StickerCategory.EXTRA),
        StickerSpec("smile", R.string.sticker_name_smile, StickerCategory.FACES),
        StickerSpec("balloons", R.string.sticker_name_balloons, StickerCategory.CELEBRATE),
        StickerSpec("party_popper", R.string.sticker_name_party_popper, StickerCategory.CELEBRATE),
    )

    fun find(id: String): StickerSpec? = stickers.firstOrNull { it.id == id }
}

/**
 * Renders all sticker artwork in a 100x100 design space. Line art is revealed with PathMeasure
 * trimming, then loops gently. Paint/Path/PathMeasure instances are reused across frames.
 */
@SuppressLint("UseKtx")
class StickerRenderer(private val fonts: FontProvider) {
    private val artwork = HashMap<String, Artwork>()
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        // Wider and darker than the white line so the artwork still reads on bright footage.
        strokeWidth = 6.4f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(150, 0, 0, 0)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val shadowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(130, 0, 0, 0)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.WHITE
    }
    private val shadowTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = Color.argb(150, 0, 0, 0)
    }
    private val measure = PathMeasure()
    private val scratch = Path()
    private val tempRect = RectF()

    fun draw(canvas: Canvas, overlay: Overlay, ageMs: Long, alpha: Float) {
        if (alpha <= 0.001f) return
        val id = overlay.stickerId ?: return
        val art = artwork.getOrPut(id) { buildArtwork(id) }
        val progress = OverlayTiming.stickerDrawOnProgress(
            ageMs,
            drawOnDurationFor(id),
        )
        val loop = ageMs / 1000f
        val wiggle = sin(loop * 2.2f) * 1.6f

        canvas.save()
        canvas.translate(overlay.x * DESIGN, overlay.y * DESIGN)
        canvas.rotate(overlay.rotationDeg + wiggle)
        val baseSize = DESIGN * ART_SPAN_FRACTION * overlay.scale.coerceIn(0.35f, 3.5f)
        val pop = OverlayTiming.enterScale(progress.coerceAtLeast(if (ageMs < 160) 0f else 1f))
        canvas.scale(pop, pop)
        canvas.translate(-baseSize / 2f, -baseSize / 2f)
        val unit = baseSize / 100f
        canvas.scale(unit, unit)

        drawShadow(canvas, art, progress)
        drawFills(canvas, art, progress, alpha)
        drawOutlines(canvas, art, progress, alpha)
        drawText(canvas, art, progress, alpha)
        drawLoops(canvas, id, art, ageMs, alpha)

        canvas.restore()
    }

    private fun drawOnDurationFor(id: String): Long = when (id) {
        "googly_eyes", "sunglasses", "smile" -> 600L
        "dinosaur", "party_popper", "rainbow" -> 1_000L
        else -> 750L
    }

    private fun drawShadow(canvas: Canvas, art: Artwork, progress: Float) {
        canvas.save()
        canvas.translate(1.8f, 2.1f)
        for (path in art.outlines) drawTrimmed(canvas, path, progress, shadow)
        for (shape in art.fills) {
            fill.color = shadow.color
            canvas.drawPath(shape.path, fill)
        }
        art.texts.forEach { text ->
            shadowTextPaint.typeface = text.typeface
            shadowTextPaint.textSize = text.size
            drawRevealedText(canvas, text, progress, shadowTextPaint)
        }
        canvas.restore()
    }

    private fun drawFills(canvas: Canvas, art: Artwork, progress: Float, alpha: Float) {
        val scale = if (progress > 0.55f) (progress - 0.55f) / 0.45f else 0f
        for (shape in art.fills) {
            fill.color = shape.color
            fill.alpha = (Color.alpha(shape.color) * alpha * scale).toInt().coerceIn(0, 255)
            canvas.drawPath(shape.path, fill)
        }
        fill.alpha = 255
    }

    private fun drawOutlines(canvas: Canvas, art: Artwork, progress: Float, alpha: Float) {
        stroke.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        for (path in art.outlines) drawTrimmed(canvas, path, progress, stroke)
        stroke.alpha = 255
    }

    private fun drawTrimmed(canvas: Canvas, path: Path, progress: Float, paint: Paint) {
        if (progress >= 0.999f) {
            canvas.drawPath(path, paint)
            return
        }
        measure.setPath(path, false)
        val length = measure.length
        if (length <= 0f) return
        scratch.reset()
        measure.getSegment(0f, length * progress, scratch, true)
        canvas.drawPath(scratch, paint)
    }

    private fun drawText(canvas: Canvas, art: Artwork, progress: Float, alpha: Float) {
        textPaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        for (text in art.texts) {
            textPaint.typeface = text.typeface
            textPaint.textSize = text.size
            drawRevealedText(canvas, text, progress, textPaint)
        }
        textPaint.alpha = 255
    }

    private fun drawRevealedText(canvas: Canvas, text: TextArt, progress: Float, paint: Paint) {
        canvas.save()
        canvas.clipRect(
            text.x - text.width / 2f,
            text.y - text.size,
            text.x - text.width / 2f + text.width * progress,
            text.y + text.size,
        )
        canvas.drawText(text.text, text.x, text.y, paint)
        canvas.restore()
    }

    private fun drawLoops(
        canvas: Canvas,
        id: String,
        art: Artwork,
        ageMs: Long,
        alpha: Float,
    ) {
        val phase = (ageMs % 3_600L) / 3_600f
        when (id) {
            "googly_eyes" -> {
                val blink = ageMs % 3_200L < 150L
                canvas.save()
                if (blink) {
                    fill.color = Color.rgb(245, 196, 0)
                    canvas.drawRect(26f, 42f, 44f, 60f, fill)
                    canvas.drawRect(56f, 42f, 74f, 60f, fill)
                }
                canvas.restore()
            }
            "clock" -> {
                val cx = 50f
                val cy = 51f
                val angle = phase * 2f * PI.toFloat()
                canvas.save()
                canvas.rotate(angle * 57.29578f, cx, cy)
                canvas.drawLine(cx, cy, cx, cy - 20f, stroke)
                canvas.restore()
                val minute = (ageMs % 60_000L) / 60_000f * 360f
                canvas.save()
                canvas.rotate(minute, cx, cy)
                canvas.drawLine(cx, cy, cx + 14f, cy, stroke)
                canvas.restore()
            }
            "hearts", "stars", "sparkles", "disco_ball" -> {
                val twinkle = 0.65f + 0.35f * sin(ageMs / 430f).coerceAtLeast(-0.2f)
                fill.color = Color.argb((255 * twinkle * alpha).toInt(), 255, 255, 255)
                for (shape in art.loops) canvas.drawPath(shape, fill)
            }
            "burst", "party_popper" -> {
                canvas.save()
                canvas.rotate(phase * 28f - 14f, 50f, 50f)
                stroke.alpha = 120
                for (path in art.loopOutlines) canvas.drawPath(path, stroke)
                stroke.alpha = 255
                canvas.restore()
            }
            else -> Unit
        }
    }

    private fun buildArtwork(id: String): Artwork {
        val outlines = mutableListOf<Path>()
        val fills = mutableListOf<FillPath>()
        val loops = mutableListOf<Path>()
        val loopOutlines = mutableListOf<Path>()
        val texts = mutableListOf<TextArt>()
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            outlines += Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        }
        fun oval(cx: Float, cy: Float, rx: Float, ry: Float) {
            outlines += Path().apply { addOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Path.Direction.CW) }
        }
        fun arc(cx: Float, cy: Float, rx: Float, ry: Float, start: Float, sweep: Float) {
            outlines += Path().apply {
                addArc(RectF(cx - rx, cy - ry, cx + rx, cy + ry), start, sweep)
            }
        }
        fun poly(close: Boolean, vararg points: Float) {
            outlines += Path().apply {
                moveTo(points[0], points[1])
                var i = 2
                while (i < points.size) {
                    lineTo(points[i], points[i + 1]); i += 2
                }
                if (close) close()
            }
        }
        fun star(cx: Float, cy: Float, outer: Float, inner: Float, points: Int = 5): Path {
            val path = Path()
            val total = points * 2
            for (i in 0 until total) {
                val radius = if (i % 2 == 0) outer else inner
                val angle = -PI.toFloat() / 2f + i * PI.toFloat() / points
                val x = cx + cos(angle) * radius
                val y = cy + sin(angle) * radius
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            return path
        }

        when (id) {
            "disco_ball" -> {
                oval(50f, 49f, 22f, 22f)
                line(28f, 49f, 72f, 49f)
                arc(50f, 49f, 15f, 22f, 270f, 180f)
                arc(50f, 49f, 15f, 22f, 90f, 180f)
                line(43f, 27f, 43f, 21f)
                line(57f, 27f, 57f, 21f)
                line(43f, 21f, 57f, 21f)
                loops += star(25f, 25f, 6f, 2.2f)
                loops += star(78f, 30f, 5f, 1.8f)
                loops += star(72f, 77f, 4f, 1.6f)
            }
            "coffee" -> {
                outlines += Path().apply {
                    moveTo(29f, 40f)
                    lineTo(68f, 40f)
                    lineTo(64f, 72f)
                    quadTo(63f, 80f, 55f, 80f)
                    lineTo(42f, 80f)
                    quadTo(34f, 80f, 33f, 72f)
                    close()
                }
                outlines += Path().apply {
                    moveTo(68f, 47f)
                    cubicTo(82f, 45f, 86f, 62f, 73f, 67f)
                }
                arc(50f, 88f, 31f, 6f, 0f, 180f)
                outlines += Path().apply {
                    moveTo(43f, 32f); cubicTo(48f, 25f, 38f, 20f, 43f, 12f)
                }
                outlines += Path().apply {
                    moveTo(56f, 32f); cubicTo(61f, 25f, 51f, 20f, 56f, 12f)
                }
            }
            "burst" -> {
                for (i in 0 until 14) {
                    val angle = i * 2f * PI.toFloat() / 14f
                    val r0 = if (i % 2 == 0) 19f else 27f
                    val r1 = if (i % 2 == 0) 44f else 38f
                    line(50f + cos(angle) * r0, 50f + sin(angle) * r0, 50f + cos(angle) * r1, 50f + sin(angle) * r1)
                }
                loopOutlines += Path().apply { addCircle(50f, 50f, 11f, Path.Direction.CW) }
            }
            "thumbs_up" -> {
                outlines += Path().apply {
                    moveTo(41f, 54f)
                    lineTo(41f, 83f)
                    lineTo(70f, 83f)
                    quadTo(76f, 83f, 77f, 77f)
                    lineTo(80f, 58f)
                    quadTo(81f, 51f, 73f, 50f)
                    lineTo(60f, 50f)
                    lineTo(63f, 36f)
                    quadTo(66f, 24f, 57f, 20f)
                    quadTo(52f, 19f, 51f, 25f)
                    lineTo(48f, 44f)
                    quadTo(47f, 50f, 41f, 54f)
                    close()
                }
                line(46f, 53f, 51f, 58f)
            }
            "yeppee" -> {
                texts += TextArt("yeppee", 50f, 62f, 25f, fonts.script, 66f)
                line(17f, 39f, 27f, 33f)
                line(73f, 39f, 83f, 33f)
                line(23f, 57f, 13f, 57f)
                line(77f, 57f, 87f, 55f)
                line(28f, 77f, 20f, 84f)
            }
            "bunny_ears" -> {
                outlines += Path().apply {
                    moveTo(36f, 55f)
                    cubicTo(18f, 35f, 22f, 9f, 34f, 13f)
                    cubicTo(44f, 17f, 43f, 45f, 44f, 57f)
                }
                outlines += Path().apply {
                    moveTo(64f, 55f)
                    cubicTo(82f, 35f, 78f, 9f, 66f, 13f)
                    cubicTo(56f, 17f, 57f, 45f, 56f, 57f)
                }
                arc(50f, 68f, 21f, 20f, 200f, 140f)
            }
            "mustache" -> {
                outlines += Path().apply {
                    moveTo(50f, 43f)
                    cubicTo(38f, 29f, 18f, 34f, 20f, 49f)
                    cubicTo(22f, 63f, 40f, 64f, 50f, 52f)
                    cubicTo(60f, 64f, 78f, 63f, 80f, 49f)
                    cubicTo(82f, 34f, 62f, 29f, 50f, 43f)
                    close()
                }
            }
            "googly_eyes" -> {
                oval(35f, 49f, 16f, 17f)
                oval(65f, 49f, 16f, 17f)
                fills += FillPath(Path().apply { addCircle(38f, 52f, 6.2f, Path.Direction.CW) }, Color.rgb(23, 20, 13))
                fills += FillPath(Path().apply { addCircle(62f, 52f, 6.2f, Path.Direction.CW) }, Color.rgb(23, 20, 13))
                fills += FillPath(Path().apply { addCircle(40f, 50f, 1.8f, Path.Direction.CW) }, Color.WHITE)
                fills += FillPath(Path().apply { addCircle(64f, 50f, 1.8f, Path.Direction.CW) }, Color.WHITE)
            }
            "dinosaur" -> {
                val body = Path().apply {
                    moveTo(22f, 70f)
                    cubicTo(17f, 55f, 26f, 42f, 40f, 40f)
                    lineTo(50f, 27f)
                    lineTo(56f, 40f)
                    cubicTo(73f, 41f, 84f, 53f, 80f, 68f)
                    lineTo(88f, 75f)
                    lineTo(77f, 77f)
                    lineTo(75f, 87f)
                    lineTo(58f, 80f)
                    lineTo(52f, 87f)
                    lineTo(45f, 80f)
                    lineTo(31f, 86f)
                    lineTo(31f, 75f)
                    lineTo(22f, 70f)
                    close()
                }
                fills += FillPath(body, Color.rgb(112, 190, 121))
                outlines += body
                fills += FillPath(Path().apply { addCircle(45f, 50f, 3.3f, Path.Direction.CW) }, Color.WHITE)
                fills += FillPath(Path().apply { addCircle(46f, 50f, 1.4f, Path.Direction.CW) }, Color.rgb(23, 20, 13))
                outlines += Path().apply { moveTo(56f, 64f); quadTo(61f, 68f, 66f, 63f) }
                outlines += Path().apply { moveTo(74f, 45f); lineTo(78f, 53f); lineTo(83f, 51f) }
                outlines += Path().apply { moveTo(78f, 52f); lineTo(84f, 58f); lineTo(87f, 54f) }
            }
            "stars" -> {
                outlines += star(36f, 43f, 19f, 8f)
                outlines += star(67f, 60f, 15f, 6.5f)
                loops += star(76f, 25f, 8f, 3f)
                loops += star(24f, 71f, 7f, 2.6f)
            }
            "hearts" -> {
                outlines += heartPath(37f, 50f, 18f)
                outlines += heartPath(68f, 64f, 13f)
                loops += heartPath(74f, 27f, 7f)
            }
            "arrows" -> {
                outlines += Path().apply {
                    moveTo(22f, 70f)
                    cubicTo(33f, 35f, 60f, 27f, 79f, 40f)
                }
                poly(true, 79f, 40f, 67f, 37f, 72f, 50f)
                line(22f, 70f, 32f, 61f)
                line(22f, 70f, 33f, 76f)
            }
            "speech_burst" -> {
                val bubble = Path().apply {
                    moveTo(50f, 18f)
                    lineTo(58f, 28f)
                    lineTo(72f, 23f)
                    lineTo(74f, 37f)
                    lineTo(87f, 45f)
                    lineTo(76f, 56f)
                    lineTo(82f, 70f)
                    lineTo(66f, 70f)
                    lineTo(58f, 82f)
                    lineTo(47f, 72f)
                    lineTo(33f, 80f)
                    lineTo(30f, 65f)
                    lineTo(17f, 57f)
                    lineTo(28f, 46f)
                    lineTo(24f, 31f)
                    lineTo(39f, 30f)
                    close()
                }
                outlines += bubble
                line(43f, 43f, 53f, 54f)
                line(57f, 42f, 48f, 54f)
            }
            "sparkles" -> {
                loops += star(32f, 44f, 16f, 4f, 4)
                loops += star(65f, 36f, 11f, 2.8f, 4)
                loops += star(57f, 70f, 14f, 3.5f, 4)
                loops += star(80f, 72f, 6f, 1.6f, 4)
            }
            "crown" -> {
                outlines += Path().apply {
                    moveTo(22f, 70f)
                    lineTo(27f, 34f)
                    lineTo(40f, 49f)
                    lineTo(50f, 27f)
                    lineTo(60f, 49f)
                    lineTo(73f, 34f)
                    lineTo(78f, 70f)
                    close()
                }
                line(26f, 78f, 74f, 78f)
                fills += FillPath(Path().apply { addCircle(50f, 58f, 4f, Path.Direction.CW) }, Color.rgb(245, 196, 0))
                fills += FillPath(Path().apply { addCircle(35f, 64f, 3f, Path.Direction.CW) }, Color.rgb(245, 196, 0))
            }
            "sunglasses" -> {
                val left = Path().apply {
                    addRoundRect(RectF(18f, 35f, 46f, 60f), 7f, 7f, Path.Direction.CW)
                }
                val right = Path().apply {
                    addRoundRect(RectF(54f, 35f, 82f, 60f), 7f, 7f, Path.Direction.CW)
                }
                fills += FillPath(left, Color.rgb(23, 20, 13))
                fills += FillPath(right, Color.rgb(23, 20, 13))
                outlines += left
                outlines += right
                line(46f, 43f, 54f, 43f)
                line(18f, 41f, 10f, 36f)
                line(82f, 41f, 90f, 36f)
            }
            "clock" -> {
                oval(50f, 51f, 25f, 25f)
                line(50f, 27f, 50f, 31f)
                line(50f, 71f, 50f, 75f)
                line(26f, 51f, 30f, 51f)
                line(70f, 51f, 74f, 51f)
                line(50f, 51f, 50f, 34f)
                line(50f, 51f, 64f, 51f)
                fills += FillPath(Path().apply { addCircle(50f, 51f, 2.6f, Path.Direction.CW) }, Color.WHITE)
            }
            "wow" -> {
                texts += TextArt("WOW", 50f, 57f, 30f, fonts.latin, 72f)
                line(14f, 36f, 26f, 32f)
                line(74f, 32f, 86f, 36f)
                line(20f, 70f, 31f, 74f)
                line(69f, 74f, 80f, 70f)
            }
            "rainbow" -> {
                arc(50f, 74f, 37f, 37f, 180f, 180f)
                arc(50f, 74f, 29f, 29f, 180f, 180f)
                arc(50f, 74f, 21f, 21f, 180f, 180f)
                oval(18f, 76f, 12f, 7f)
                oval(82f, 76f, 12f, 7f)
            }
            "flower" -> {
                for (i in 0 until 6) {
                    val angle = i * PI.toFloat() / 3f
                    val cx = 50f + cos(angle) * 18f
                    val cy = 50f + sin(angle) * 18f
                    oval(cx, cy, 10f, 7f)
                }
                fills += FillPath(Path().apply { addCircle(50f, 50f, 8f, Path.Direction.CW) }, Color.rgb(245, 196, 0))
                arc(50f, 50f, 8f, 8f, 0f, 360f)
                line(50f, 68f, 50f, 86f)
            }
            "lightning" -> {
                val bolt = Path().apply {
                    moveTo(58f, 12f)
                    lineTo(27f, 55f)
                    lineTo(45f, 55f)
                    lineTo(37f, 88f)
                    lineTo(74f, 43f)
                    lineTo(54f, 43f)
                    close()
                }
                fills += FillPath(bolt, Color.rgb(245, 196, 0))
                outlines += bolt
            }
            "smile" -> {
                oval(50f, 50f, 28f, 28f)
                fills += FillPath(Path().apply { addCircle(40f, 44f, 3.5f, Path.Direction.CW) }, Color.WHITE)
                fills += FillPath(Path().apply { addCircle(60f, 44f, 3.5f, Path.Direction.CW) }, Color.WHITE)
                outlines += Path().apply {
                    moveTo(37f, 59f)
                    quadTo(50f, 72f, 63f, 59f)
                }
            }
            "balloons" -> {
                oval(36f, 37f, 14f, 18f)
                oval(62f, 30f, 12f, 16f)
                oval(68f, 60f, 11f, 15f)
                poly(false, 36f, 55f, 36f, 62f, 40f, 57f)
                poly(false, 62f, 46f, 62f, 52f, 58f, 48f)
                poly(false, 68f, 75f, 68f, 82f, 72f, 77f)
                outlines += Path().apply { moveTo(36f, 62f); cubicTo(30f, 74f, 45f, 82f, 35f, 94f) }
                outlines += Path().apply { moveTo(62f, 52f); cubicTo(70f, 62f, 53f, 78f, 63f, 91f) }
                outlines += Path().apply { moveTo(68f, 82f); cubicTo(61f, 89f, 74f, 93f, 69f, 99f) }
            }
            "party_popper" -> {
                outlines += Path().apply {
                    moveTo(24f, 84f)
                    lineTo(43f, 46f)
                    lineTo(57f, 58f)
                    close()
                }
                line(43f, 46f, 48f, 38f)
                line(57f, 58f, 65f, 62f)
                loops += star(74f, 35f, 5f, 1.5f, 4)
                loops += star(83f, 51f, 4f, 1.4f, 4)
                loops += star(67f, 23f, 3.4f, 1.2f, 4)
                loopOutlines += Path().apply { moveTo(61f, 32f); lineTo(67f, 27f) }
                loopOutlines += Path().apply { moveTo(76f, 63f); lineTo(84f, 69f) }
                loopOutlines += Path().apply { moveTo(56f, 20f); lineTo(54f, 12f) }
            }
            else -> {
                oval(50f, 50f, 25f, 25f)
                line(50f, 30f, 50f, 70f)
                line(30f, 50f, 70f, 50f)
            }
        }
        return Artwork(outlines, fills, loops, loopOutlines, texts)
    }

    private fun heartPath(cx: Float, cy: Float, size: Float): Path = Path().apply {
        moveTo(cx, cy + size * 0.65f)
        cubicTo(
            cx - size * 1.3f, cy - size * 0.25f,
            cx - size * 0.55f, cy - size * 1.15f,
            cx, cy - size * 0.35f,
        )
        cubicTo(
            cx + size * 0.55f, cy - size * 1.15f,
            cx + size * 1.3f, cy - size * 0.25f,
            cx, cy + size * 0.65f,
        )
        close()
    }

    data class FillPath(val path: Path, val color: Int)
    data class TextArt(
        val text: String,
        val x: Float,
        val y: Float,
        val size: Float,
        val typeface: Typeface,
        val width: Float,
    )
    data class Artwork(
        val outlines: List<Path>,
        val fills: List<FillPath>,
        val loops: List<Path>,
        val loopOutlines: List<Path>,
        val texts: List<TextArt>,
    )

    companion object {
        const val DESIGN = 1080f

        /**
         * Width of the artwork in design units for an overlay of scale 1. The picker uses this to
         * fit a tile exactly instead of guessing at the design-space transform.
         */
        const val ART_SPAN_FRACTION = 0.27f
    }
}
