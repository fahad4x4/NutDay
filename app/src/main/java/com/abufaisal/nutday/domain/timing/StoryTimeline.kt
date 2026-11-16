package com.abufaisal.nutday.domain.timing

import com.abufaisal.nutday.domain.model.Overlay

enum class SegmentType { SHOT, TRANSITION }

/**
 * A piece of the original recording used by the final composition. All values are relative to
 * the original recording, except [compositionStartMs] which is relative to the exported movie.
 */
data class TimelineSegment(
    val type: SegmentType,
    val shotIndex: Int,
    val sourceStartMs: Long,
    val sourceEndMs: Long,
    val compositionStartMs: Long,
    val compositionEndMs: Long,
) {
    val durationMs: Long get() = sourceEndMs - sourceStartMs
    val compositionDurationMs: Long get() = compositionEndMs - compositionStartMs
}

data class ShotWindow(
    val index: Int,
    val markerMs: Long,
    val startMs: Long,
    val endMs: Long,
    /** Where this shot begins in the exported composition. */
    val compositionStartMs: Long = 0L,
    val compositionEndMs: Long = 0L,
)

/**
 * Immutable mapping between the continuous recording and the short composition made from it.
 * The first shot is never preceded by a transition. A transition is the real motion between the
 * end of a shot and the pre-roll of the next one, keeping only the tail when it is too long.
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

    /** Local playback time inside a shot (0 at the shot's first frame). */
    fun localShotTime(shotIndex: Int, compositionTimeMs: Long): Long {
        val shot = shots.getOrNull(shotIndex) ?: return 0L
        return (compositionTimeMs - shot.compositionStartMs)
            .coerceIn(0L, shot.endMs - shot.startMs)
    }

    fun compositionStartOfShot(index: Int): Long =
        shots.getOrNull(index)?.compositionStartMs ?: 0L

    fun compositionEndOfShot(index: Int): Long =
        shots.getOrNull(index)?.compositionEndMs ?: 0L

    companion object {
        private fun rawShotWindows(markers: List<Long>, recordingDurationMs: Long): List<ShotWindow> {
            val sorted = markers.sorted().take(TimingConfig.SHOT_COUNT)
            return sorted.mapIndexed { index, marker ->
                val start = (marker - TimingConfig.SHOT_PRE_ROLL_MS).coerceIn(0L, recordingDurationMs)
                val tail = if (index == sorted.lastIndex) {
                    TimingConfig.SHOT_HOLD_MS + TimingConfig.POST_ROLL_MS
                } else {
                    TimingConfig.SHOT_HOLD_MS
                }
                val end = (marker + tail).coerceIn(start, recordingDurationMs)
                ShotWindow(index, marker, start, end)
            }
        }

        fun fromMarkers(markers: List<Long>, recordingDurationMs: Long): StoryTimeline {
            val duration = recordingDurationMs.coerceAtLeast(0L)
            val rawShots = rawShotWindows(markers, duration)
            val segments = mutableListOf<TimelineSegment>()
            val shots = mutableListOf<ShotWindow>()
            var compositionCursor = 0L

            rawShots.forEachIndexed { index, raw ->
                val shotStart = compositionCursor
                var shotEnd = shotStart
                if (raw.endMs > raw.startMs) {
                    val shotDuration = raw.endMs - raw.startMs
                    shotEnd = shotStart + shotDuration
                    segments += TimelineSegment(
                        type = SegmentType.SHOT,
                        shotIndex = index,
                        sourceStartMs = raw.startMs,
                        sourceEndMs = raw.endMs,
                        compositionStartMs = shotStart,
                        compositionEndMs = shotEnd,
                    )
                    compositionCursor = shotEnd
                }
                shots += raw.copy(
                    compositionStartMs = shotStart,
                    compositionEndMs = shotEnd,
                )

                val next = rawShots.getOrNull(index + 1) ?: return@forEachIndexed
                if (next.startMs > raw.endMs) {
                    val rawTransitionEnd = next.startMs
                    val transitionStart = maxOf(
                        raw.endMs,
                        rawTransitionEnd - TimingConfig.TRANSITION_MAX_MS,
                    )
                    if (rawTransitionEnd > transitionStart) {
                        val transitionDuration = rawTransitionEnd - transitionStart
                        segments += TimelineSegment(
                            type = SegmentType.TRANSITION,
                            shotIndex = index,
                            sourceStartMs = transitionStart,
                            sourceEndMs = rawTransitionEnd,
                            compositionStartMs = compositionCursor,
                            compositionEndMs = compositionCursor + transitionDuration,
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
     * relative to the shot's own start. The exit begins at the end of the shot and continues over
     * the following transition, which is why this can exceed the shot duration.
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
