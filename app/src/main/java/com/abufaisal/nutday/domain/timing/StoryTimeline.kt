package com.abufaisal.nutday.domain.timing

import com.abufaisal.nutday.domain.model.Overlay
import kotlin.math.roundToLong

enum class SegmentType { SHOT, HOLD, TRANSITION }

/**
 * A piece of the final composition.
 *
 * A [SegmentType.SHOT] is live footage: the pre-roll, the shot itself and any tail the recording
 * still holds after its marker, played at 1x. This is the shipped model.
 *
 * A [SegmentType.HOLD] is only produced when `TimingConfig.FREEZE_HOLDS_ENABLED` is on. It is a
 * still of the single source frame at its marker: [sourceStartMs] and [sourceEndMs] are both the
 * marker time, so its source length is zero while it occupies `TimingConfig.HOLD_MS` of the movie.
 *
 * A [SegmentType.TRANSITION] is the real footage between two shots, played at [speed]: its
 * composition length is its source length divided by [speed]. At the shipped default the speed is
 * always 1, so the movie is exactly as long as the recording it uses.
 */
data class TimelineSegment(
    val type: SegmentType,
    val shotIndex: Int,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val compositionStartMs: Long,
    val compositionEndMs: Long,
    val speed: Float = 1f,
) {
    /** Source footage consumed by this segment; zero for a frozen hold. */
    val sourceDurationMs: Long get() = sourceEndMs - sourceStartMs
    val compositionDurationMs: Long get() = compositionEndMs - compositionStartMs
}

/**
 * One of the three shots.
 *
 * [startMs]/[endMs] are the source window the editor previews for this shot and, in the live model,
 * exactly the footage the exported shot plays. In the frozen model the export ignores that window
 * and freezes the single frame at [markerMs] for the whole
 * [compositionStartMs]..[compositionEndMs] hold instead.
 */
data class ShotWindow(
    val index: Int,
    val markerMs: Long,
    val startMs: Long,
    val endMs: Long,
    /** Where this keyframe's frozen hold begins in the exported composition. */
    val compositionStartMs: Long = 0L,
    val compositionEndMs: Long = 0L,
) {
    val compositionDurationMs: Long get() = compositionEndMs - compositionStartMs
}

/**
 * Immutable mapping between the continuous recording and the short composition made from it.
 *
 * Live model (default): SHOT(1) -> TRANSITION -> SHOT(2) -> TRANSITION -> SHOT(3), every segment at
 * 1x, so the movie is the recording played back unchanged from the first pre-roll to the end of the
 * last shot. This is what the reference app does.
 *
 * Frozen model (`FREEZE_HOLDS_ENABLED` = true): HOLD(1) -> TRANSITION(1->2) -> HOLD(2) -> ... and
 * the movie ends on the third hold, with no live footage before the first marker or after the last
 * one. A transition then keeps the real motion that happens after the freeze wait of the previous
 * shot ends (`marker + MIN_TAP_GAP_MS`) up to the next marker, compressed by
 * [TimingConfig.TRANSITION_TARGET_MS] when [TimingConfig.TIMELAPSE_ENABLED] is on.
 */
data class StoryTimeline(
    val recordingDurationMs: Long,
    val shots: List<ShotWindow>,
    val segments: List<TimelineSegment>,
) {
    val durationMs: Long = segments.lastOrNull()?.compositionEndMs ?: 0L

    fun shotAt(index: Int): ShotWindow? = shots.getOrNull(index)

    fun shotForCompositionTime(timeMs: Long): ShotWindow? = shots.firstOrNull {
        timeMs >= it.compositionStartMs && timeMs < it.compositionEndMs
    }

    /** Local playback time inside a keyframe's hold (0 at the first frame of the hold). */
    fun localShotTime(shotIndex: Int, compositionTimeMs: Long): Long {
        val shot = shots.getOrNull(shotIndex) ?: return 0L
        return (compositionTimeMs - shot.compositionStartMs)
            .coerceIn(0L, shot.compositionDurationMs)
    }

    fun compositionStartOfShot(index: Int): Long =
        shots.getOrNull(index)?.compositionStartMs ?: 0L

    fun compositionEndOfShot(index: Int): Long =
        shots.getOrNull(index)?.compositionEndMs ?: 0L

    companion object {
        /** Presentation length of [sourceDurationMs] of footage played at [speed]. */
        fun compositionDurationMs(sourceDurationMs: Long, speed: Float): Long {
            if (sourceDurationMs <= 0L || speed <= 0f) return sourceDurationMs.coerceAtLeast(0L)
            return (sourceDurationMs / speed).roundToLong()
        }

        /** Playback rate that turns a raw gap into roughly [TimingConfig.TRANSITION_TARGET_MS]. */
        fun transitionSpeed(
            rawGapMs: Long,
            timeLapse: Boolean = TimingConfig.TIMELAPSE_ENABLED,
        ): Float {
            if (!timeLapse) return 1f
            return (rawGapMs.toFloat() / TimingConfig.TRANSITION_TARGET_MS)
                .coerceIn(1f, TimingConfig.MAX_SPEED)
        }

        /**
         * Builds the composition from the shutter markers.
         *
         * With [freezeHolds] off (the default) every marker becomes a live [SegmentType.SHOT] that
         * keeps its pre-roll and its hold of real footage, and the gaps in between become 1x
         * transitions: the movie is the recording, unchanged.
         *
         * With [freezeHolds] on, every marker becomes a frozen hold, and the footage between "the
         * camera starts moving again" (`marker + MIN_TAP_GAP_MS`) and the next marker becomes a
         * transition. The two never overlap, so when two taps land closer together than the freeze
         * wait the transition is dropped instead of reusing footage that the hold already covers.
         */
        fun fromMarkers(
            markers: List<Long>,
            recordingDurationMs: Long,
            timeLapse: Boolean = TimingConfig.TIMELAPSE_ENABLED,
            freezeHolds: Boolean = TimingConfig.FREEZE_HOLDS_ENABLED,
        ): StoryTimeline {
            val duration = recordingDurationMs.coerceAtLeast(0L)
            val sorted = markers
                .map { it.coerceIn(0L, duration) }
                .sorted()
                .take(TimingConfig.SHOT_COUNT)
            return if (freezeHolds) {
                frozenFromMarkers(sorted, duration, timeLapse)
            } else {
                liveFromMarkers(sorted, duration)
            }
        }

        /**
         * The shipped model: one continuous recording, played at 1x.
         *
         * Each shot owns `[marker - SHOT_PRE_ROLL_MS, marker + SHOT_HOLD_MS]` of real footage, but it
         * never reaches into the next shot's pre-roll, and the last shot never runs past the end of
         * the recording. Everything between two shots is a 1x transition, so the movie is exactly
         * the span of the recording it uses.
         */
        private fun liveFromMarkers(sorted: List<Long>, duration: Long): StoryTimeline {
            val segments = mutableListOf<TimelineSegment>()
            val shots = mutableListOf<ShotWindow>()
            if (sorted.isEmpty()) return StoryTimeline(duration, shots, segments)

            // Every shot claims the same amount of footage, so every shot is SHOT_SCREEN_MS long on
            // screen no matter where the user tapped. The last one also decides where the movie ends.
            val shotSpan = (TimingConfig.SHOT_SCREEN_MS * TimingConfig.SHOT_PLAYBACK_SPEED).roundToLong()
            val tailEnd = (sorted.last() + shotSpan).coerceAtMost(duration)
            var compositionCursor = 0L
            var sourceCursor = 0L

            sorted.forEachIndexed { index, marker ->
                val nextMarker = sorted.getOrNull(index + 1)
                val shotStart = (marker - TimingConfig.SHOT_PRE_ROLL_MS)
                    .coerceIn(sourceCursor, tailEnd)
                // The next shot's pre-roll is where this shot has to stop.
                val shotLimit = if (nextMarker == null) {
                    tailEnd
                } else {
                    (nextMarker - TimingConfig.SHOT_PRE_ROLL_MS).coerceAtLeast(shotStart)
                }
                val shotEnd = (shotStart + shotSpan)
                    .coerceAtMost(shotLimit)
                    .coerceAtMost(tailEnd)

                val shotDuration = shotEnd - shotStart
                val shotSpeed = TimingConfig.SHOT_PLAYBACK_SPEED
                val shotComposition = compositionDurationMs(shotDuration, shotSpeed)
                if (shotDuration > 0L) {
                    segments += TimelineSegment(
                        type = SegmentType.SHOT,
                        shotIndex = index,
                        sourceStartMs = shotStart,
                        sourceEndMs = shotEnd,
                        compositionStartMs = compositionCursor,
                        compositionEndMs = compositionCursor + shotComposition,
                        speed = shotSpeed,
                    )
                }
                shots += ShotWindow(
                    index = index,
                    markerMs = marker,
                    startMs = shotStart,
                    endMs = shotEnd,
                    compositionStartMs = compositionCursor,
                    compositionEndMs = compositionCursor + shotComposition,
                )
                compositionCursor += shotComposition
                sourceCursor = shotEnd

                if (nextMarker != null) {
                    val gapEnd = (nextMarker - TimingConfig.SHOT_PRE_ROLL_MS)
                        .coerceIn(sourceCursor, tailEnd)
                    val gapDuration = gapEnd - sourceCursor
                    val gapSpeed = TimingConfig.TRANSITION_PLAYBACK_SPEED
                    val gapComposition = compositionDurationMs(gapDuration, gapSpeed)
                    if (gapDuration > 0L) {
                        segments += TimelineSegment(
                            type = SegmentType.TRANSITION,
                            shotIndex = index,
                            sourceStartMs = sourceCursor,
                            sourceEndMs = gapEnd,
                            compositionStartMs = compositionCursor,
                            compositionEndMs = compositionCursor + gapComposition,
                            speed = gapSpeed,
                        )
                        compositionCursor += gapComposition
                        sourceCursor = gapEnd
                    }
                }
            }
            return StoryTimeline(duration, shots, segments)
        }

        /** The frozen-keyframe model, kept behind `TimingConfig.FREEZE_HOLDS_ENABLED`. */
        private fun frozenFromMarkers(
            sorted: List<Long>,
            duration: Long,
            timeLapse: Boolean,
        ): StoryTimeline {
            val segments = mutableListOf<TimelineSegment>()
            val shots = mutableListOf<ShotWindow>()
            var compositionCursor = 0L

            sorted.forEachIndexed { index, marker ->
                val holdStart = compositionCursor
                val holdEnd = holdStart + TimingConfig.HOLD_MS
                segments += TimelineSegment(
                    type = SegmentType.HOLD,
                    shotIndex = index,
                    // A hold is a single frozen frame, so its source range has no length.
                    sourceStartMs = marker,
                    sourceEndMs = marker,
                    compositionStartMs = holdStart,
                    compositionEndMs = holdEnd,
                    speed = 1f,
                )
                val previewStart = (marker - TimingConfig.SHOT_PRE_ROLL_MS).coerceIn(0L, duration)
                shots += ShotWindow(
                    index = index,
                    markerMs = marker,
                    startMs = previewStart,
                    endMs = (marker + TimingConfig.SHOT_HOLD_MS).coerceIn(previewStart, duration),
                    compositionStartMs = holdStart,
                    compositionEndMs = holdEnd,
                )
                compositionCursor = holdEnd

                val next = sorted.getOrNull(index + 1) ?: return@forEachIndexed
                // The camera only starts moving again once the freeze wait is over; a tap that
                // lands earlier leaves nothing between the two markers.
                val transitionStart = (marker + TimingConfig.MIN_TAP_GAP_MS).coerceAtMost(next)
                if (next > transitionStart) {
                    val rawGapMs = next - transitionStart
                    val speed = transitionSpeed(rawGapMs, timeLapse)
                    val transitionDuration = compositionDurationMs(rawGapMs, speed)
                    if (transitionDuration > 0L) {
                        segments += TimelineSegment(
                            type = SegmentType.TRANSITION,
                            shotIndex = index,
                            sourceStartMs = transitionStart,
                            sourceEndMs = next,
                            compositionStartMs = compositionCursor,
                            compositionEndMs = compositionCursor + transitionDuration,
                            speed = speed,
                        )
                        compositionCursor += transitionDuration
                    }
                }
            }
            return StoryTimeline(duration, shots, segments)
        }
    }
}

/** Pure timing helpers shared by the renderer and by tests. */
object OverlayTiming {
    /**
     * Returns the overlay alpha and horizontal exit offset for a shot at [compositionTimeMs]
     * relative to the shot's own start. The exit begins at the end of the hold and continues over
     * the following transition, which is why this can exceed the hold duration.
     */
    fun shotOverlayState(
        localTimeMs: Long,
        shotDurationMs: Long,
        isLastShot: Boolean,
        storyDurationMs: Long,
        compositionTimeMs: Long,
    ): OverlayState {
        val enterStart = TimingConfig.LABEL_ENTER_DELAY_MS
        val enterEnd = enterStart + TimingConfig.LABEL_ENTER_MS
        val enterProgress = when {
            localTimeMs <= enterStart -> 0f
            localTimeMs >= enterEnd -> 1f
            else -> (localTimeMs - enterStart).toFloat() / TimingConfig.LABEL_ENTER_MS
        }

        if (isLastShot && storyDurationMs > 0) {
            val fadeStart = storyDurationMs - TimingConfig.LAST_SHOT_FADE_MS
            if (compositionTimeMs >= fadeStart) {
                val fade = ((storyDurationMs - compositionTimeMs).toFloat() /
                    TimingConfig.LAST_SHOT_FADE_MS).coerceIn(0f, 1f)
                return OverlayState(alpha = fade, enterProgress = 1f, exitProgress = 0f)
            }
        }

        val exitStart = shotDurationMs
        if (localTimeMs >= exitStart) {
            val progress = ((localTimeMs - exitStart).toFloat() /
                TimingConfig.LABEL_EXIT_MS).coerceIn(0f, 1f)
            // In-place fade: no translation and no extra scaling while leaving.
            return OverlayState(
                alpha = (1f - progress) * enterProgress,
                enterProgress = 1f,
                exitProgress = progress,
            )
        }
        return OverlayState(alpha = enterProgress, enterProgress = enterProgress, exitProgress = 0f)
    }

    /** Scale is driven by the entrance only, so an exiting label fades at its final size. */
    fun enterScale(enterProgress: Float): Float {
        val p = enterProgress.coerceIn(0f, 1f)
        return TimingConfig.LABEL_ENTER_SCALE_FROM +
            (1f - TimingConfig.LABEL_ENTER_SCALE_FROM) * p
    }

    /**
     * Layout rotation is deterministic per overlay so a preview does not jitter between frames.
     */
    fun labelRotation(overlayId: String): Float {
        if (overlayId.isEmpty()) return 0f
        var hash = 17
        for (char in overlayId) hash = hash * 31 + char.code
        val normalized = ((hash and 0x7fffffff) % 2001) / 1000f - 1f
        return normalized * TimingConfig.LABEL_ROTATION_RANGE_DEG
    }

    fun stickerDrawOnProgress(ageMs: Long, drawOnMs: Long = TimingConfig.STICKER_DRAW_ON_MS): Float {
        if (drawOnMs <= 0) return 1f
        return (ageMs.toFloat() / drawOnMs).coerceIn(0f, 1f)
    }

    fun watermarkAlpha(compositionTimeMs: Long, storyDurationMs: Long): Float {
        val startAlpha = when {
            compositionTimeMs <= 0 -> 1f
            compositionTimeMs >= TimingConfig.WATERMARK_START_VISIBLE_MS -> 0f
            else -> 1f - (compositionTimeMs.toFloat() / TimingConfig.WATERMARK_START_VISIBLE_MS)
        }
        if (storyDurationMs <= 0) return startAlpha
        val endStart = storyDurationMs - TimingConfig.WATERMARK_END_VISIBLE_MS
        if (compositionTimeMs < endStart) return startAlpha
        val fadeInEnd = endStart + TimingConfig.WATERMARK_END_FADE_IN_MS
        return if (compositionTimeMs < fadeInEnd) {
            ((compositionTimeMs - endStart).toFloat() /
                TimingConfig.WATERMARK_END_FADE_IN_MS).coerceIn(0f, 1f)
        } else {
            1f
        }
    }

    fun overlaysForShot(overlays: List<Overlay>, shotIndex: Int): List<Overlay> =
        overlays.filter { it.shotIndex == shotIndex }
}

data class OverlayState(
    val alpha: Float,
    val enterProgress: Float,
    val exitProgress: Float,
)
