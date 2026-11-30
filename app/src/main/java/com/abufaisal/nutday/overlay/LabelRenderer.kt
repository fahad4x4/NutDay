package com.abufaisal.nutday.overlay

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import com.abufaisal.nutday.domain.model.LabelColor
import com.abufaisal.nutday.domain.model.LabelData
import com.abufaisal.nutday.domain.model.LabelFont
import com.abufaisal.nutday.domain.model.LabelStyle
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.timing.OverlayTiming
import com.abufaisal.nutday.domain.timing.TimingConfig
import kotlin.math.max

/**
 * Draws every label on an android.graphics.Canvas. The same instance is used by Compose previews
 * and by the Media3 export. Layouts are built once per overlay/text and scaled with a canvas
 * transform, so steady-state drawing allocates nothing.
 */
@SuppressLint("UseKtx")
class LabelRenderer(private val fonts: FontProvider) {
    private val cache = HashMap<String, CachedLabel>()
    private val textPaint = android.text.TextPaint(android.text.TextPaint.ANTI_ALIAS_FLAG)
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val postPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = android.graphics.RectF()
    private val shadowBox = android.graphics.RectF()
    private val matrix = android.graphics.Matrix()

    fun invalidate(overlayId: String) {
        cache.remove(overlayId)
    }

    fun clear() {
        cache.clear()
    }

    fun getOrCreate(overlay: Overlay): CachedLabel {
        val label = overlay.label ?: LabelData()
        val key = overlay.id
        val existing = cache[key]
        if (existing != null && existing.label == label) return existing
        val created = build(overlay.id, label)
        cache[key] = created
        return created
    }

    private fun typefaceFor(font: LabelFont): Typeface = when (font) {
        LabelFont.LATIN -> fonts.latin
        LabelFont.ARABIC -> fonts.arabic
        LabelFont.SCRIPT -> fonts.script
    }

    private fun build(id: String, label: LabelData): CachedLabel {
        val textSize = DESIGN * TimingConfig.LABEL_BASE_TEXT_FRACTION *
            label.fontSize.coerceIn(0.55f, 2.2f)
        val paint = android.text.TextPaint(android.text.TextPaint.ANTI_ALIAS_FLAG).apply {
            typeface = typefaceFor(label.font)
            this.textSize = textSize
            color = textColorFor(label.color)
            isSubpixelText = true
            letterSpacing = if (label.font == LabelFont.LATIN) 0.02f else 0f
        }
        val maxWidth = (DESIGN * TimingConfig.LABEL_MAX_WIDTH_FRACTION).toInt().coerceAtLeast(1)
        // One marker stroke per line needs a fixed stroke height and a gap, so the line advance is
        // computed from the stroke instead of from the font's own line box (League Gothic's natural
        // leading is smaller than the stroke and the boxes would overlap).
        val boxHeight = textSize * TimingConfig.LABEL_SOLID_BOX_FACTOR
        val lineGap = textSize * TimingConfig.LABEL_SOLID_LINE_GAP_FACTOR
        val probe = layoutOf(label, paint, maxWidth, 0f)
        val naturalAdvance = if (probe.lineCount > 1) {
            (probe.getLineBottom(1) - probe.getLineBottom(0)).toFloat()
        } else {
            0f
        }
        val extraSpacing = (boxHeight + lineGap - naturalAdvance).coerceAtLeast(0f)
        val layout = layoutOf(label, paint, maxWidth, extraSpacing)
        var width = 0f
        for (line in 0 until layout.lineCount) {
            width = max(width, layout.getLineWidth(line))
        }
        val padX = textSize * TimingConfig.LABEL_PAD_X_FRACTION
        val boxWidth = width + padX * 2f
        // Centre the stroke on the capital letters rather than on the font's line box: League Gothic
        // carries a lot of descender space, which otherwise leaves the text sitting high in the box.
        val capBounds = android.graphics.Rect()
        paint.getTextBounds("H", 0, 1, capBounds)
        val capCenterOffset = if (capBounds.height() > 0) {
            (capBounds.top + capBounds.bottom) / 2f
        } else {
            null
        }
        val lineBoxes = ArrayList<LineBox>(layout.lineCount)
        var top = Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (line in 0 until layout.lineCount) {
            val lineCenter = capCenterOffset?.let { layout.getLineBaseline(line) + it }
                ?: ((layout.getLineTop(line) + layout.getLineBottom(line)) / 2f)
            val lineTop = lineCenter - boxHeight / 2f
            val lineBottom = lineCenter + boxHeight / 2f
            // Each line leans a little on its own, deterministic per overlay so the preview never
            // jitters between frames. The reference captions are hand-set per line like this.
            val angle = OverlayTiming.labelRotation("$id#$line") * TimingConfig.LABEL_LINE_ROTATION_SCALE
            lineBoxes += LineBox(
                left = layout.getLineLeft(line) - padX,
                top = lineTop,
                right = layout.getLineRight(line) + padX,
                bottom = lineBottom,
                angleDeg = angle,
            )
            top = minOf(top, lineTop)
            bottom = maxOf(bottom, lineBottom)
        }
        return CachedLabel(
            label = label,
            layout = layout,
            paint = paint,
            width = boxWidth.coerceAtMost(DESIGN * 0.9f),
            height = if (lineBoxes.isEmpty()) 0f else bottom - top,
            rotation = OverlayTiming.labelRotation(id),
            lineBoxes = lineBoxes,
            lineTop = if (lineBoxes.isEmpty()) 0f else top,
            padX = padX,
        )
    }

    private fun layoutOf(
        label: LabelData,
        paint: android.text.TextPaint,
        maxWidth: Int,
        extraSpacing: Float,
    ): android.text.StaticLayout {
        val text = label.text.ifBlank { " " }
        return android.text.StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth)
            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL)
            .setIncludePad(false)
            .setLineSpacing(extraSpacing, 1f)
            .build()
    }

    fun draw(canvas: Canvas, overlay: Overlay, alpha: Float, enterScale: Float) {
        if (alpha <= 0.001f) return
        val label = overlay.label ?: LabelData()
        val cached = getOrCreate(overlay)
        val background = backgroundColorFor(label.color)
        val textColor = textColorFor(label.color)
        cached.paint.color = textColor
        boxPaint.color = background
        postPaint.color = background

        val centerX = overlay.x * DESIGN
        val centerY = overlay.y * DESIGN
        val overallScale = overlay.scale.coerceIn(0.35f, 3.5f) * enterScale
        val rotation = cached.rotation + overlay.rotationDeg

        canvas.save()
        canvas.rotate(rotation, centerX, centerY)
        canvas.scale(overallScale, overallScale, centerX, centerY)
        canvas.translate(0f, 0f)

        when (label.style) {
            LabelStyle.SOLID -> {
                // One marker stroke per line, each leaning on its own, with the line of text rotated
                // with it. Clipping keeps the rest of the layout out of this line's stroke.
                val originX = centerX - cached.width / 2f +
                    (cached.width - cached.layout.width) / 2f
                val originY = centerY - cached.height / 2f - cached.lineTop
                for (line in cached.lineBoxes) {
                    box.set(
                        originX + line.left,
                        originY + line.top,
                        originX + line.right,
                        originY + line.bottom,
                    )
                    val pivotX = box.centerX()
                    val pivotY = box.centerY()
                    canvas.save()
                    canvas.rotate(line.angleDeg, pivotX, pivotY)
                    canvas.drawRect(box, boxPaint)
                    canvas.clipRect(box)
                    canvas.translate(originX, originY)
                    cached.layout.draw(canvas)
                    canvas.restore()
                }
            }
            LabelStyle.STACKED -> {
                val offset = DESIGN * 0.022f
                shadowBox.set(
                    centerX - cached.width / 2f - offset,
                    centerY - cached.height / 2f + offset,
                    centerX + cached.width / 2f - offset,
                    centerY + cached.height / 2f + offset,
                )
                canvas.drawRect(shadowBox, boxPaint)
                setBox(cached, centerX, centerY)
                canvas.drawRect(box, boxPaint)
                drawLayout(canvas, cached, box)
            }
            LabelStyle.SIGNPOST -> {
                val postWidth = DESIGN * 0.032f
                val postHeight = DESIGN * 0.15f
                val postTop = centerY + cached.height / 2f - 1f
                box.set(
                    centerX - postWidth / 2f,
                    postTop,
                    centerX + postWidth / 2f,
                    postTop + postHeight,
                )
                canvas.drawRect(box, postPaint)
                setBox(cached, centerX, centerY)
                canvas.drawRect(box, boxPaint)
                drawLayout(canvas, cached, box)
            }
        }
        canvas.restore()
    }

    private fun setBox(cached: CachedLabel, centerX: Float, centerY: Float) {
        box.set(
            centerX - cached.width / 2f,
            centerY - cached.height / 2f,
            centerX + cached.width / 2f,
            centerY + cached.height / 2f,
        )
    }

    private fun drawLayout(canvas: Canvas, cached: CachedLabel, target: android.graphics.RectF) {
        canvas.save()
        canvas.translate(
            target.left + (target.width() - cached.layout.width) / 2f,
            target.top + (target.height() - cached.layout.height) / 2f,
        )
        cached.layout.draw(canvas)
        canvas.restore()
    }

    fun approximateBounds(overlay: Overlay): FloatArray {
        val cached = getOrCreate(overlay)
        val w = cached.width * overlay.scale
        val h = cached.height * overlay.scale
        return floatArrayOf(overlay.x * DESIGN - w / 2f, overlay.y * DESIGN - h / 2f, w, h)
    }

    private fun textColorFor(color: LabelColor): Int = when (color) {
        LabelColor.YELLOW, LabelColor.WHITE -> Color.BLACK
        LabelColor.INK -> Color.rgb(255, 249, 236)
    }

    private fun backgroundColorFor(color: LabelColor): Int = when (color) {
        LabelColor.YELLOW -> Color.rgb(245, 196, 0)
        LabelColor.WHITE -> Color.rgb(255, 249, 236)
        LabelColor.INK -> Color.rgb(23, 20, 13)
    }

    data class LineBox(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val angleDeg: Float,
    )

    data class CachedLabel(
        val label: LabelData,
        val layout: android.text.StaticLayout,
        val paint: android.text.TextPaint,
        val width: Float,
        val height: Float,
        val rotation: Float,
        val lineBoxes: List<LineBox> = emptyList(),
        val lineTop: Float = 0f,
        val padX: Float = 0f,
    )

    companion object {
        const val DESIGN = 1080f
    }
}
