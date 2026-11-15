package com.abufaisal.nutday.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.abufaisal.nutday.R
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.OverlayType
import com.abufaisal.nutday.domain.timing.OverlayTiming
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimelineSegment
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.stickers.ImportedStickerRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import com.abufaisal.nutday.stickers.SvgArtwork

/**
 * The one and only overlay compositor. It renders labels, stickers and the MADE WITH badge into
 * an android.graphics.Canvas. Compose preview, editor scrub and Media3 export all call this class
 * with the same story timeline, so what you see is what gets encoded.
 */
class OverlayRenderer(
    context: Context,
    importedProvider: ((String) -> SvgArtwork?)? = null,
) {
    private val fonts = FontProvider(context)
    private val labels = LabelRenderer(fonts)
    private val stickers = StickerRenderer(fonts)
    private val imported = importedProvider?.let { ImportedStickerRenderer(it) }
    private val watermarkMadeWith = context.getString(R.string.watermark_made_with).uppercase()
    private val watermarkName = context.getString(R.string.app_name)

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 48, 48, 48)
    }
    private val badgeSmallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f
        letterSpacing = 0.14f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgeNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 35f
        typeface = fonts.latin
    }
    private val badgeRect = RectF()

    private var timeline: StoryTimeline? = null
    private var overlays: List<Overlay> = emptyList()
    private var storyDurationMs: Long = 0L
    private var watermarkEnabled: Boolean = true
    private var reducedMotion: Boolean = false
    private var lastWidth = 0
    private var lastHeight = 0

    fun setStory(
        timeline: StoryTimeline?,
        overlays: List<Overlay>,
        storyDurationMs: Long = timeline?.durationMs ?: 0L,
        watermarkEnabled: Boolean = true,
        reducedMotion: Boolean = false,
    ) {
        this.timeline = timeline
        this.overlays = overlays
        this.storyDurationMs = storyDurationMs
        this.watermarkEnabled = watermarkEnabled
        this.reducedMotion = reducedMotion
    }

    fun invalidateOverlay(overlayId: String) {
        labels.invalidate(overlayId)
    }

    fun clearCaches() {
        labels.clear()
    }

    /**
     * Draws the complete composition frame. [timeMs] is on the exported timeline.
     * The caller is responsible for clearing its canvas.
     */
    fun drawComposition(canvas: Canvas, timeMs: Long, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        prepareCanvas(canvas, width, height)
        val segment = segmentAt(timeMs)
        if (segment != null) {
            val shot = timeline?.shotAt(segment.shotIndex)
            if (shot != null) {
                val shotDuration = shot.endMs - shot.startMs
                val localTime = when (segment.type) {
                    SegmentType.SHOT -> timeMs - shot.compositionStartMs
                    SegmentType.TRANSITION ->
                        shotDuration + (timeMs - shot.compositionEndMs)
                }
                drawShotOverlays(
                    canvas = canvas,
                    shotIndex = shot.index,
                    localTimeMs = localTime,
                    compositionTimeMs = timeMs,
                    shotDurationMs = shotDuration,
                    allowExit = true,
                )
            }
        }
        if (watermarkEnabled) drawWatermark(canvas, timeMs)
        canvas.restore()
    }

    /**
     * Draws a single shot as used by the editor preview. No exit animation is applied until the
     * playhead reaches the end of the shot.
     */
    fun drawShotPreview(
        canvas: Canvas,
        shotIndex: Int,
        localTimeMs: Long,
        width: Int,
        height: Int,
    ) {
        if (width <= 0 || height <= 0) return
        prepareCanvas(canvas, width, height)
        val shot = timeline?.shotAt(shotIndex)
        if (shot != null) {
            drawShotOverlays(
                canvas = canvas,
                shotIndex = shotIndex,
                localTimeMs = localTimeMs,
                compositionTimeMs = localTimeMs,
                shotDurationMs = shot.endMs - shot.startMs,
                allowExit = false,
            )
        }
        canvas.restore()
    }

    fun drawWatermarkOnly(canvas: Canvas, timeMs: Long, width: Int, height: Int) {
        if (!watermarkEnabled || width <= 0 || height <= 0) return
        prepareCanvas(canvas, width, height)
        drawWatermark(canvas, timeMs)
        canvas.restore()
    }

    private fun prepareCanvas(canvas: Canvas, width: Int, height: Int) {
        if (width != lastWidth || height != lastHeight) {
            lastWidth = width
            lastHeight = height
            labels.clear()
        }
        canvas.save()
        canvas.scale(width / DESIGN, height / DESIGN)
    }

    private fun segmentAt(timeMs: Long): TimelineSegment? {
        val segments = timeline?.segments ?: return null
        for (segment in segments) {
            if (timeMs >= segment.compositionStartMs && timeMs < segment.compositionEndMs) {
                return segment
            }
        }
        return null
    }

    private fun drawShotOverlays(
        canvas: Canvas,
        shotIndex: Int,
        localTimeMs: Long,
        compositionTimeMs: Long,
        shotDurationMs: Long,
        allowExit: Boolean,
    ) {
        val isLast = shotIndex == (timeline?.shots?.size ?: 0) - 1
        val effectiveStoryDuration = if (allowExit) {
            storyDurationMs
        } else if (isLast) {
            shotDurationMs
        } else {
            0L
        }
        val state = OverlayTiming.shotOverlayState(
            localTimeMs = localTimeMs,
            shotDurationMs = shotDurationMs,
            isLastShot = isLast,
            storyDurationMs = effectiveStoryDuration,
            compositionTimeMs = compositionTimeMs,
        )
        val alpha = if (reducedMotion) 1f else state.alpha
        if (alpha <= 0.001f) return
        val enter = if (reducedMotion) 1f else OverlayTiming.enterScale(alpha)
        val exitProgress = if (allowExit && !reducedMotion) state.exitProgress else 0f
        val exitOffset = exitProgress * TimingConfig.LABEL_EXIT_SLIDE_FRACTION
        for (overlay in overlays) {
            if (overlay.shotIndex != shotIndex) continue
            when (overlay.type) {
                OverlayType.LABEL -> labels.draw(canvas, overlay, alpha, enter, exitOffset)
                OverlayType.STICKER -> {
                    val age = if (reducedMotion) {
                        10_000L
                    } else {
                        (localTimeMs - TimingConfig.LABEL_ENTER_DELAY_MS).coerceAtLeast(0L)
                    }
                    val stickerId = overlay.stickerId
                    if (stickerId != null && stickerId.startsWith(ImportedStickerRepository.PREFIX)) {
                        imported?.draw(canvas, overlay, age, alpha)
                    } else {
                        stickers.draw(canvas, overlay, age, alpha)
                    }
                }
            }
        }
    }

    private fun drawWatermark(canvas: Canvas, compositionTimeMs: Long) {
        val alpha = OverlayTiming.watermarkAlpha(compositionTimeMs, storyDurationMs)
        if (alpha <= 0.001f) return
        val margin = DESIGN * 0.024f
        val width = DESIGN * 0.18f
        val height = DESIGN * 0.066f
        val left = margin
        val top = DESIGN - margin - height
        badgeRect.set(left, top, left + width, top + height)
        badgePaint.alpha = (150 * alpha).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(badgeRect, DESIGN * 0.011f, DESIGN * 0.011f, badgePaint)

        badgeSmallPaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
        badgeNamePaint.alpha = badgeSmallPaint.alpha
        val textLeft = left + DESIGN * 0.016f
        canvas.drawText(watermarkMadeWith, textLeft, top + DESIGN * 0.023f, badgeSmallPaint)
        canvas.drawText(watermarkName, textLeft, top + DESIGN * 0.056f, badgeNamePaint)
    }

    /** Returns normalized hit areas for editor gestures in a square canvas of [sizePx]. */
    fun overlayBounds(overlay: Overlay): FloatArray {
        if (overlay.type == OverlayType.LABEL) {
            val b = labels.approximateBounds(overlay)
            return floatArrayOf(
                (b[0] / DESIGN).coerceIn(-1f, 2f),
                (b[1] / DESIGN).coerceIn(-1f, 2f),
                b[2] / DESIGN,
                b[3] / DESIGN,
            )
        }
        val size = if (overlay.stickerId?.startsWith(ImportedStickerRepository.PREFIX) == true) {
            IMPORTED_STICKER_HIT_FRACTION * overlay.scale
        } else {
            STICKER_HIT_FRACTION * overlay.scale
        }
        return floatArrayOf(
            overlay.x - size / 2f,
            overlay.y - size / 2f,
            size,
            size,
        )
    }

    companion object {
        const val DESIGN = 1080f
        private const val STICKER_HIT_FRACTION = 0.22f
        private const val IMPORTED_STICKER_HIT_FRACTION = 0.26f
    }
}
