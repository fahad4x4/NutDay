package com.abufaisal.nutday.domain.timing

/**
 * Every duration that shapes a NutDay lives here. Video timing is measured in milliseconds
 * from the beginning of the one continuous camera recording.
 *
 * Keep this object free of Android dependencies: the JVM tests exercise it directly and the
 * camera, editor and exporter share exactly these values.
 */
object TimingConfig {
    const val SHOT_COUNT = 3

    /** Footage kept before the shutter tap that marks each shot. */
    const val SHOT_PRE_ROLL_MS = 500L

    /** Footage kept after the shutter tap. */
    const val SHOT_HOLD_MS = 2_500L

    /** Extra footage kept after the last shot so the story lands on its target length. */
    const val POST_ROLL_MS = 700L

    /**
     * Minimum time between shutter taps. The ring on the shutter counts this down.
     * 5.1 s matches the reference cadence: 2.5 s of held shot plus ~2.1 s of real travel.
     */
    const val SHUTTER_COOLDOWN_MS = 5_100L

    /** A transition is real footage, but never longer than this. */
    const val TRANSITION_MAX_MS = 3_500L

    /** Hard safety ceiling for a recording; capture stops itself at this point. */
    const val MAX_RECORDING_MS = 20_000L

    /** Intended length of a finished story; used for copy and sanity checks, not a hard cut. */
    const val TARGET_TOTAL_MS = 14_000L

    /** The last shot's overlays fade out during this final window. */
    const val LAST_SHOT_FADE_MS = 500L

    const val LABEL_ENTER_DELAY_MS = 100L
    const val LABEL_ENTER_MS = 150L
    const val LABEL_EXIT_MS = 250L
    const val LABEL_EXIT_SLIDE_FRACTION = 0.18f
    const val LABEL_ROTATION_RANGE_DEG = 3f

    const val STICKER_DRAW_ON_MIN_MS = 500L
    const val STICKER_DRAW_ON_MAX_MS = 1_000L
    const val STICKER_DRAW_ON_MS = 750L
    const val STICKER_WIGGLE_PERIOD_MS = 1_800L

    const val WATERMARK_START_VISIBLE_MS = 700L
    const val WATERMARK_START_FADE_MS = 250L
    const val WATERMARK_END_VISIBLE_MS = 2_500L
    const val WATERMARK_END_FADE_IN_MS = 200L

    const val EXPORT_FRAME_RATE = 30
    const val EXPORT_VIDEO_MIME = "video/avc"
    const val EXPORT_AUDIO_MIME = "audio/mp4a-latm"
    const val EXPORT_VIDEO_BITRATE_720 = 5_000_000
    const val EXPORT_VIDEO_BITRATE_1080 = 10_000_000

    const val MIN_USABLE_SHOT_MS = 300L
    const val MIN_FREE_STORAGE_BYTES = 120L * 1024L * 1024L
    const val CACHE_MAX_BYTES = 500L * 1024L * 1024L
}
