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
import com.abufaisal.nutday.domain.motion.CameraOffset
import com.abufaisal.nutday.domain.motion.CameraPath
import com.abufaisal.nutday.domain.timing.OverlayTiming
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.ShotWindow
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimelineSegment
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.stickers.ImportedStickerRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import com.abufaisal.nutday.stickers.SvgArtwork
import kotlin.math.roundToLong

/**
 * The one and only overlay compositor. It renders labels, stickers and the MADE WITH badge into
 * an android.graphics.Canvas. Compose preview, editor scrub and Media3 export all call this class
 * with the same story timeline, so what you see is what gets encoded.
 */
class OverlayRenderer(
    context: Context,
    importedProvider: ((String) -> SvgArtwork?)? = null,
    importedFrameProvider: ((String) -> ImportedStickerRenderer.FlipbookArt?)? = null,
) {
    private val fonts = FontProvider(context)
    private val labels = LabelRenderer(fonts)
    private val stickers = StickerRenderer(fonts)
    private val imported = importedProvider?.let {
        ImportedStickerRenderer(it, importedFrameProvider ?: { null })
    }
    private val watermarkMadeWith = context.getString(R.string.watermark_made_with).uppercase()
    private val watermarkName = context.getString(R.string.brand_name)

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
    private var cameraPath: CameraPath? = null
    private var cameraTrackingEnabled: Boolean = true
    private var lastWidth = 0
    private var lastHeight = 0

    fun setStory(
        timeline: StoryTimeline?,
        overlays: List<Overlay>,
        storyDurationMs: Long = timeline?.durationMs ?: 0L,
        watermarkEnabled: Boolean = true,
        reducedMotion: Boolean = false,
        cameraPath: CameraPath? = null,
        cameraTrackingEnabled: Boolean = true,
    ) {
        this.timeline = timeline
        this.overlays = overlays
        this.storyDurationMs = storyDurationMs
        this.watermarkEnabled = watermarkEnabled
        this.reducedMotion = reducedMotion
        this.cameraPath = cameraPath
        this.cameraTrackingEnabled = cameraTrackingEnabled
    }

    /** True when a measured path is available and tracking is enabled globally. */
    val hasCameraPath: Boolean get() = cameraPath != null && cameraTrackingEnabled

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
                // The hold is a still of the marker frame: no local motion, so the overlay is pinned
                // to the marker. A transition keeps the overlay glued to the scene while the source
                // plays at segment.speed, so its camera sample advances at that rate.
                val holdDuration = shot.compositionDurationMs
                val localTime = timeMs - shot.compositionStartMs
                val anchorSourceMs: Long
                val sourceTimeMs: Long
                when (segment.type) {
                    SegmentType.SHOT -> {
                        // A shot plays slightly slower than real time, so the source clock advances
                        // at the segment speed while the overlay lives on the composition clock.
                        anchorSourceMs = segment.sourceStartMs
                        sourceTimeMs = segment.sourceStartMs +
                            ((timeMs - segment.compositionStartMs) * segment.speed).roundToLong()
                    }
                    SegmentType.HOLD -> {
                        anchorSourceMs = shot.markerMs
                        sourceTimeMs = shot.markerMs
                    }
                    SegmentType.TRANSITION -> {
                        anchorSourceMs = segment.sourceStartMs
                        sourceTimeMs = segment.sourceStartMs +
                            ((timeMs - segment.compositionStartMs) * segment.speed).roundToLong()
                    }
                }
                drawShotOverlays(
                    canvas = canvas,
                    shotIndex = shot.index,
                    localTimeMs = localTime,
                    compositionTimeMs = timeMs,
                    shotDurationMs = holdDuration,
                    allowExit = true,
                    anchorSourceMs = anchorSourceMs,
                    sourceTimeMs = sourceTimeMs,
                )
            }
        }
        if (watermarkEnabled) drawWatermark(canvas, timeMs)
        canvas.restore()
    }

    /**
     * Draws a single shot as used by the editor preview.
     *
     * The preview is a design surface, not a playback surface, so while [animate] is false every
     * overlay of the shot is drawn at its authored strength: at playhead zero the entrance alpha and
     * the sticker draw-on progress are both zero, which used to make a freshly added label or sticker
     * invisible exactly while the user was placing it. Pressing play sets [animate] and every overlay
     * runs its real entrance, so the timing can still be judged.
     */
    fun drawShotPreview(
        canvas: Canvas,
        shotIndex: Int,
        localTimeMs: Long,
        width: Int,
        height: Int,
        animate: Boolean = false,
    ) {
        if (width <= 0 || height <= 0) return
        prepareCanvas(canvas, width, height)
        val shot = timeline?.shotAt(shotIndex)
        if (shot != null) {
            // A live shot plays its own footage, so the preview follows the camera exactly like the
            // export does. The frozen model pins the overlay to the marker instead.
            val live = liveSegmentFor(shotIndex)
            val anchorSourceMs = live?.sourceStartMs ?: shot.markerMs
            val sourceTimeMs = if (live == null) {
                shot.markerMs
            } else {
                live.sourceStartMs +
                    (localTimeMs.coerceIn(0L, shot.compositionDurationMs) * live.speed).roundToLong()
            }
            drawShotOverlays(
                canvas = canvas,
                shotIndex = shotIndex,
                localTimeMs = localTimeMs,
                compositionTimeMs = localTimeMs,
                shotDurationMs = shot.compositionDurationMs,
                allowExit = false,
                anchorSourceMs = anchorSourceMs,
                sourceTimeMs = sourceTimeMs,
                designPreview = !animate,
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
        anchorSourceMs: Long,
        sourceTimeMs: Long,
        designPreview: Boolean = false,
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
        val alpha = if (reducedMotion || designPreview) 1f else state.alpha
        if (alpha <= 0.001f) return
        val enter = if (reducedMotion || designPreview) 1f else
            OverlayTiming.enterScale(state.enterProgress)
        for (overlay in overlays) {
            if (overlay.shotIndex != shotIndex) continue
            val offset = cameraOffsetFor(overlay, anchorSourceMs, sourceTimeMs)
            val restore = if (offset.isZero) false else {
                canvas.save()
                canvas.translate(offset.dx * DESIGN, offset.dy * DESIGN)
                true
            }
            when (overlay.type) {
                OverlayType.LABEL -> labels.draw(canvas, overlay, alpha, enter)
                OverlayType.STICKER -> {
                    val age = if (reducedMotion || designPreview) {
                        DESIGN_STICKER_AGE_MS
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
            if (restore) canvas.restore()
        }
    }

    /**
     * Displacement an overlay must follow so it stays glued to the scene. Returns zero when there is
     * no measured path, tracking is off globally, or the overlay opted out.
     */
    private fun cameraOffsetFor(
        overlay: Overlay,
        anchorSourceMs: Long,
        sourceTimeMs: Long,
    ): CameraOffset {
        val path = cameraPath ?: return CameraOffset.ZERO
        if (!cameraTrackingEnabled || !overlay.trackCamera) return CameraOffset.ZERO
        return path.displacement(anchorSourceMs, sourceTimeMs)
            .clampedTo(TimingConfig.TRACK_MAX_OFFSET_FRACTION)
    }

    /**
     * Caps how far tracking may move an overlay.
     *
     * The measured pan can be larger than the frame: the overlay is then dragged past the edge and
     * the viewer sees the sticker or caption disappear mid-shot and slide back in. Capping the
     * length (and keeping the direction) keeps the overlay glued to the scene without ever losing
     * it.
     */
    private fun CameraOffset.clampedTo(maxFraction: Float): CameraOffset {
        val largest = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
        if (largest <= maxFraction || largest == 0f) return this
        val scale = maxFraction / largest
        return CameraOffset(dx * scale, dy * scale)
    }

    /** Camera displacement for editor hit-testing at a given preview time. */
    fun cameraOffsetAt(shotIndex: Int, localTimeMs: Long, overlay: Overlay): CameraOffset {
        val shot = timeline?.shotAt(shotIndex) ?: return CameraOffset.ZERO
        val live = liveSegmentFor(shotIndex)
            ?: // A frozen hold is a single frame, so the overlay never drifts while it is on screen.
            return cameraOffsetFor(
                overlay = overlay,
                anchorSourceMs = shot.markerMs,
                sourceTimeMs = shot.markerMs,
            )
        return cameraOffsetFor(
            overlay = overlay,
            anchorSourceMs = live.sourceStartMs,
            sourceTimeMs = live.sourceStartMs +
                (localTimeMs.coerceIn(0L, shot.compositionDurationMs) * live.speed).roundToLong(),
        )
    }

    /** The live segment of a shot, or null when the frozen model is active. */
    private fun liveSegmentFor(shotIndex: Int): TimelineSegment? =
        timeline?.segments?.firstOrNull {
            it.shotIndex == shotIndex && it.type == SegmentType.SHOT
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
    fun overlayBounds(overlay: Overlay, offset: CameraOffset = CameraOffset.ZERO): FloatArray {
        if (overlay.type == OverlayType.LABEL) {
            val b = labels.approximateBounds(overlay)
            return floatArrayOf(
                ((b[0] / DESIGN) + offset.dx).coerceIn(-1f, 2f),
                ((b[1] / DESIGN) + offset.dy).coerceIn(-1f, 2f),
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
            overlay.x + offset.dx - size / 2f,
            overlay.y + offset.dy - size / 2f,
            size,
            size,
        )
    }

    companion object {
        const val DESIGN = 1080f
        private const val STICKER_HIT_FRACTION = 0.22f
        private const val IMPORTED_STICKER_HIT_FRACTION = 0.26f

        /** Age past every draw-on duration, so the artwork renders at its authored shape. */
        private const val DESIGN_STICKER_AGE_MS = 10_000L
    }
}
