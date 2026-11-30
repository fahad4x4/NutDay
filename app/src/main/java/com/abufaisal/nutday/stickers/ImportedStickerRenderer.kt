package com.abufaisal.nutday.stickers

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.overlay.OverlayRenderer
import kotlin.math.sin

/**
 * Draws user-imported SVG stickers with the same canvas contract as the built-in sticker set.
 * Reveal modes: true stroke trim, skeleton-mask reveal, and directional wipe fallback. Tintable
 * artwork defaults to white with a dark offset shadow, matching the NutDay house style.
 */
@SuppressLint("UseKtx")
class ImportedStickerRenderer(
    private val provider: (String) -> SvgArtwork?,
    private val frameProvider: ((String) -> FlipbookArt?) = { null },
) {
    /** Frames of a flipbook sticker plus the playback settings that came with them. */
    data class FlipbookArt(
        val frames: List<android.graphics.Bitmap>,
        val fps: Int,
        val loop: Boolean,
        val scale: Float,
    )
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(46, 0, 0, 0)
    }
    private val shadowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(42, 0, 0, 0)
    }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val measure = PathMeasure()
    private val destination = Path()
    private val clipPath = Path()
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val frameRect = android.graphics.Rect()
    private val target = android.graphics.RectF()

    fun draw(canvas: Canvas, overlay: Overlay, ageMs: Long, alpha: Float) {
        if (alpha <= 0.001f) return
        val id = overlay.stickerId?.removePrefix(ImportedStickerRepository.PREFIX) ?: return
        // A flipbook takes priority: it is the only art the sticker has.
        val flipbook = frameProvider(id)
        if (flipbook != null && flipbook.frames.isNotEmpty()) {
            drawFlipbook(canvas, overlay, ageMs, alpha, flipbook)
            return
        }
        val artwork = provider(id)
        if (artwork == null) {
            // A placeholder keeps the overlay selectable until parsing completes.
            return
        }
        val drawMs = artwork.recommendedDrawMs.coerceAtLeast(1L)
        val progress = (ageMs.toFloat() / drawMs).coerceIn(0f, 1f)
        val pop = if (artwork.kind == StickerKind.COLOR) popScale(ageMs) else 1f
        val fade = if (artwork.kind == StickerKind.COLOR) {
            (ageMs / 220f).coerceIn(0f, 1f)
        } else {
            1f
        }
        val wiggle = sin(ageMs / 620f) * 1.6f
        val baseSize = OverlayRenderer.DESIGN * ART_SPAN_FRACTION * overlay.scale.coerceIn(0.3f, 4f)

        canvas.save()
        canvas.translate(
            overlay.x * OverlayRenderer.DESIGN,
            overlay.y * OverlayRenderer.DESIGN,
        )
        canvas.rotate(overlay.rotationDeg + wiggle)
        canvas.scale(pop, pop)
        canvas.translate(-baseSize / 2f, -baseSize / 2f)
        canvas.scale(baseSize / 512f, baseSize / 512f)

        val tint = overlay.tintArgb ?: Color.WHITE
        when (artwork.kind) {
            StickerKind.STROKE -> drawStrokeArtwork(canvas, artwork, tint, alpha * fade, progress)
            StickerKind.COLOR -> drawColorArtwork(canvas, artwork, alpha * fade)
            StickerKind.OUTLINE_FILL -> {
                when {
                    artwork.revealMode == RevealMode.MASK && artwork.revealContours.isNotEmpty() ->
                        drawMaskedArtwork(canvas, artwork, tint, alpha, progress)
                    artwork.revealMode == RevealMode.WIPE ||
                        artwork.revealContours.isEmpty() ->
                        drawWipeArtwork(canvas, artwork, tint, alpha * fade, progress)
                    else -> drawColorArtwork(canvas, artwork, alpha * fade)
                }
            }
        }
        canvas.restore()
    }

    private fun drawFlipbook(
        canvas: Canvas,
        overlay: Overlay,
        ageMs: Long,
        alpha: Float,
        art: FlipbookArt,
    ) {
        val index = FlipbookTiming.frameIndex(ageMs, art.frames.size, art.fps, art.loop)
        val bitmap = art.frames[index.coerceIn(0, art.frames.lastIndex)]
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        val pop = popScale(ageMs)
        val fade = (ageMs / 180f).coerceIn(0f, 1f)
        val wiggle = sin(ageMs / 620f) * 1.2f
        val span = OverlayRenderer.DESIGN * ART_SPAN_FRACTION *
            overlay.scale.coerceIn(0.3f, 4f) * art.scale.coerceIn(0.5f, 3f)
        canvas.save()
        canvas.translate(overlay.x * OverlayRenderer.DESIGN, overlay.y * OverlayRenderer.DESIGN)
        canvas.rotate(overlay.rotationDeg + wiggle)
        canvas.scale(pop, pop)
        target.set(-span / 2f, -span / 2f, span / 2f, span / 2f)
        frameRect.set(0, 0, bitmap.width, bitmap.height)
        framePaint.alpha = (255 * alpha * fade).toInt().coerceIn(0, 255)
        canvas.drawBitmap(bitmap, frameRect, target, framePaint)
        canvas.restore()
    }

    private fun drawStrokeArtwork(
        canvas: Canvas,
        artwork: SvgArtwork,
        tint: Int,
        alpha: Float,
        progress: Float,
    ) {
        val total = artwork.totalLength.coerceAtLeast(1f)
        var remaining = total * progress
        for (shape in artwork.shapes) {
            if (remaining <= 0f) break
            if (shape.strokeColor == null) continue
            val shapeProgress = (remaining / shape.length.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val path = trim(shape.path, shapeProgress)
            shadowStroke.strokeWidth = shape.strokeWidth.coerceAtLeast(1f)
            shadowStroke.alpha = (alpha * 190).toInt().coerceIn(0, 255)
            canvas.save()
            canvas.translate(2.5f, 3.5f)
            canvas.drawPath(path, shadowStroke)
            canvas.restore()
            strokePaint.color = if (artwork.tintable) tint else shape.strokeColor
            strokePaint.strokeWidth = shape.strokeWidth.coerceAtLeast(1f)
            strokePaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
            canvas.drawPath(path, strokePaint)
            remaining -= shape.length
        }
    }

    private fun drawColorArtwork(canvas: Canvas, artwork: SvgArtwork, alpha: Float) {
        drawShapeShadow(canvas, artwork, alpha)
        drawShapes(canvas, artwork, Color.WHITE, alpha, tintable = false)
    }

    private fun drawMaskedArtwork(
        canvas: Canvas,
        artwork: SvgArtwork,
        tint: Int,
        alpha: Float,
        progress: Float,
    ) {
        // The layer must cover the whole design square; drawing happens in OverlayRenderer.DESIGN
        // units, so a 512-unit layer would clip outline art placed away from the top-left corner.
        val layer = canvas.saveLayer(
            0f,
            0f,
            OverlayRenderer.DESIGN,
            OverlayRenderer.DESIGN,
            null,
        )
        drawShapeShadow(canvas, artwork, alpha)
        drawShapes(canvas, artwork, tint, alpha, artwork.tintable)

        val revealTotal = artwork.revealLength.coerceAtLeast(1f)
        var remaining = revealTotal * progress
        val scale = 1f
        maskPaint.strokeWidth = (artwork.maskStrokeWidth * scale).coerceAtLeast(1f)
        maskPaint.alpha = 255
        for (contour in artwork.revealContours) {
            if (remaining <= 0f) break
            measure.setPath(contour, false)
            val length = measure.length
            if (length <= 0f) continue
            val fraction = (remaining / length).coerceIn(0f, 1f)
            destination.reset()
            measure.getSegment(0f, length * fraction, destination, true)
            canvas.drawPath(destination, maskPaint)
            remaining -= length
        }
        canvas.restoreToCount(layer)
    }

    private fun drawWipeArtwork(
        canvas: Canvas,
        artwork: SvgArtwork,
        tint: Int,
        alpha: Float,
        progress: Float,
    ) {
        val horizontal = artwork.bounds.width() >= artwork.bounds.height()
        canvas.save()
        if (horizontal) {
            canvas.clipRect(
                artwork.bounds.left,
                artwork.bounds.top,
                artwork.bounds.left + artwork.bounds.width() * progress,
                artwork.bounds.bottom,
            )
        } else {
            canvas.clipRect(
                artwork.bounds.left,
                artwork.bounds.top,
                artwork.bounds.right,
                artwork.bounds.top + artwork.bounds.height() * progress,
            )
        }
        drawShapeShadow(canvas, artwork, alpha)
        drawShapes(canvas, artwork, tint, alpha, artwork.tintable)
        canvas.restore()
    }

    private fun drawShapes(
        canvas: Canvas,
        artwork: SvgArtwork,
        tint: Int,
        alpha: Float,
        tintable: Boolean,
    ) {
        for (shape in artwork.shapes) {
            if (shape.fillColor != null) {
                fillPaint.color = if (tintable) tint else shape.fillColor
                fillPaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
                shape.path.fillType = shape.fillType
                canvas.drawPath(shape.path, fillPaint)
            }
            if (shape.strokeColor != null) {
                strokePaint.color = if (tintable) tint else shape.strokeColor
                strokePaint.strokeWidth = shape.strokeWidth
                strokePaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
                canvas.drawPath(shape.path, strokePaint)
            }
        }
    }

    private fun drawShapeShadow(canvas: Canvas, artwork: SvgArtwork, alpha: Float) {
        canvas.save()
        canvas.translate(2.5f, 3.5f)
        for (shape in artwork.shapes) {
            val wasStroke = shape.strokeColor != null
            if (wasStroke) {
                shadowStroke.strokeWidth = shape.strokeWidth
                shadowStroke.alpha = (alpha * 190).toInt().coerceIn(0, 255)
                canvas.drawPath(shape.path, shadowStroke)
            } else {
                shadowPaint.alpha = (alpha * 150).toInt().coerceIn(0, 255)
                canvas.drawPath(shape.path, shadowPaint)
            }
        }
        canvas.restore()
    }

    private fun trim(path: Path, fraction: Float): Path {
        if (fraction >= 0.999f) return path
        measure.setPath(path, false)
        val length = measure.length
        destination.reset()
        measure.getSegment(0f, length * fraction.coerceIn(0f, 1f), destination, true)
        return destination
    }

    private fun popScale(ageMs: Long): Float {
        val t = (ageMs / 260f).coerceIn(0f, 1f)
        val c1 = 1.9f
        val c3 = c1 + 1f
        val u = t - 1f
        val eased = 1f + c3 * u * u * u + c1 * u * u
        return 0.45f + 0.65f * eased
    }

    companion object {
        /** Width of the artwork in design units for an overlay of scale 1; used by picker tiles. */
        const val ART_SPAN_FRACTION = 0.30f
    }
}
