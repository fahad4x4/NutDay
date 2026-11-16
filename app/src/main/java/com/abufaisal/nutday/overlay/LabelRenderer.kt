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
        val layout = android.text.StaticLayout.Builder.obtain(
            label.text.ifBlank { " " },
            0,
            label.text.ifBlank { " " }.length,
            paint,
            maxWidth,
        )
            .setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
            .setTextDirection(android.text.TextDirectionHeuristics.FIRSTSTRONG_RTL)
            .setIncludePad(false)
            .setLineSpacing(0f, 0.96f)
            .build()
        var width = 0f
        for (line in 0 until layout.lineCount) {
            width = max(width, layout.getLineWidth(line))
        }
        val padX = textSize * TimingConfig.LABEL_PAD_X_FRACTION
        // The box height is derived from the font size rather than the font's own metrics so every
        // bundled font (Anton, Tajawal, Caveat) produces the same caption height on screen.
        val boxHeight = textSize * TimingConfig.LABEL_BOX_HEIGHT_FACTOR
        val boxWidth = width + padX * 2f
        return CachedLabel(
            label = label,
            layout = layout,
            paint = paint,
            width = boxWidth.coerceAtMost(DESIGN * 0.9f),
            height = boxHeight,
            rotation = OverlayTiming.labelRotation(id),
        )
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
                setBox(cached, centerX, centerY)
                canvas.drawRect(box, boxPaint)
                drawLayout(canvas, cached, box)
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

    data class CachedLabel(
        val label: LabelData,
        val layout: android.text.StaticLayout,
        val paint: android.text.TextPaint,
        val width: Float,
        val height: Float,
        val rotation: Float,
    )

    companion object {
        const val DESIGN = 1080f
    }
}
