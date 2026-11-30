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

    /** Source footage kept before each marker for the editor's live preview window. */
    const val SHOT_PRE_ROLL_MS = 500L

    /** Source footage kept after each marker for the editor's live preview window. */
    const val SHOT_HOLD_MS = 2_500L

    /**
     * How long one keyframe holds in the finished movie when [FREEZE_HOLDS_ENABLED] is on.
     *
     * The hold is then a frozen still of the frame at the marker, not live footage. 5 000 ms is the
     * product owner's number; the three reference clips hold their captions for 2.1-3.9 s, so the
     * exported hold is deliberately longer and calmer than the reference.
     *
     * With the shipped default ([FREEZE_HOLDS_ENABLED] = false) this constant is not used at all:
     * a shot is [SHOT_PRE_ROLL_MS] + [SHOT_HOLD_MS] of live footage instead.
     */
    const val HOLD_MS = 5_000L

    /**
     * Whether a shot is a frozen still instead of live footage.
     *
     * Off, because the reference app never freezes a frame. A frame-to-frame motion scan of every
     * bundled and user reference clip (ORIGINAL_APP_AUDIT.md section 7.3) puts the minimum motion
     * energy at 1.27 on a 0-255 grey scale and never reaches 0: the whole 14 s movie is one
     * continuous real-time recording. A "shot" is a ~2.5 s window in which the caption is visible
     * over live, calm footage; the ~2.6 s between shots is real camera travel.
     *
     * Turn this on to restore the frozen-keyframe model. The stills, the 5 s hold and every test
     * that covers them are kept and still pass with the flag on.
     */
    const val FREEZE_HOLDS_ENABLED = false

    /**
     * How long the camera keeps rolling after the third tap before capture stops by itself.
     *
     * 2 500 ms, not 1 000: the last shot is live footage and it is the closing beat of the movie.
     * With a 1 s tail the third shot lasted 1.5 s, barely enough for the caption to finish entering
     * before the last-shot fade started. 2 500 ms gives every shot the same ~3 s of screen time and
     * matches the reference, whose movie runs ~2.5 s past its third caption onset.
     */
    const val STOP_AFTER_LAST_MARKER_MS = 2_500L

    /**
     * Minimum time between two shutter taps. The ring on the shutter counts this down.
     *
     * 5 100 ms is the reference cycle measured from the three 2015 exports (ORIGINAL_APP_AUDIT.md
     * §7.2: caption centres 1.8 / 6.9 / 12.2 s, i.e. 5.1 s apart). The extra 800 ms over the older
     * 4 300 ms buys the real camera travel a transition needs: at 4.3 s the pan between two subjects
     * is rushed and visibly shakes, and the caption needs ~2.5 s of calm footage to be read.
     */
    const val MIN_TAP_GAP_MS = 5_100L

    /**
     * Whether the real footage between two shots is retimed into a fast time-lapse.
     *
     * Off, because the reference plays its transitions at 1x: the exported clip is 13.9-14.1 s for
     * a 3-shot take, i.e. exactly the wall-clock length of the recording, and the caption-off gaps
     * measure 1.47-2.70 s in the exported file itself. Retiming those gaps would make the movie
     * shorter than the recording and is only meaningful together with [FREEZE_HOLDS_ENABLED].
     */
    const val TIMELAPSE_ENABLED = false

    /**
     * When [TIMELAPSE_ENABLED], a whole gap between two markers is played so that it lasts about
     * this long in the finished movie.
     *
     * Measured from the three reference clips (2026-11-18, full 30 fps motion scan): the six
     * caption-off gaps run 1.47-2.70 s, mean 2.08 s, median 2.02 s. 2 000 ms sits on the median and
     * keeps a long hand-held gap visibly fast without turning it into a blur.
     */
    const val TRANSITION_TARGET_MS = 2_000L

    /** Upper bound for the time-lapse rate, reached only when the gap is much longer than the target. */
    const val MAX_SPEED = 8f

    /** Hard safety ceiling for a recording; capture stops itself at this point. */
    const val MAX_RECORDING_MS = 20_000L

    /** The last shot's overlays fade out during this final window. */
    const val LAST_SHOT_FADE_MS = 500L

    const val LABEL_ENTER_DELAY_MS = 0L

    /** Fade + scale entrance measured from the reference captions (~0.45 s). */
    const val LABEL_ENTER_MS = 450L
    const val LABEL_ENTER_SCALE_FROM = 0.92f

    /** In-place fade out; the reference never slides or shrinks a caption on exit (~0.35 s). */
    const val LABEL_EXIT_MS = 350L
    const val LABEL_ROTATION_RANGE_DEG = 3f

    /**
     * Each line of a caption leans on its own by this fraction of [LABEL_ROTATION_RANGE_DEG].
     *
     * The reference captions are not one rotated slab: every line is a separate marker stroke with
     * its own slight lean (~1°), which is what stops a stacked caption from looking like a printed
     * box. 0.4 x 3° = ±1.2°.
     */
    const val LABEL_LINE_ROTATION_SCALE = 0.4f

    /**
     * Caption metrics, all relative to the 1080-unit design space.
     *
     * The font size is [LABEL_BASE_TEXT_FRACTION] of the design square (0.0893 x 1080 = 96 units),
     * which puts the cap height at ~7.5% of the frame — the measured reference value with League
     * Gothic, whose cap height is 0.88 x the font size.
     * Horizontal padding is 0.34 x textSize, i.e. ~0.39 x cap height, matching the reference stroke
     * that hugs its letters. The old fixed-height single box ([LABEL_BOX_HEIGHT_FACTOR] and
     * [LABEL_PAD_Y_FRACTION]) is gone: the stroke height now comes from [LABEL_SOLID_BOX_FACTOR].
     */
    const val LABEL_BASE_TEXT_FRACTION = 0.0893f
    const val LABEL_PAD_X_FRACTION = 0.34f

    /**
     * Height of one line's marker stroke as a fraction of the font size.
     *
     * Measured from the reference captions: the yellow stroke is ~1.80x the cap height, and League
     * Gothic's cap height is 0.88 x the font size, so 1.58 x font size reproduces the original
     * proportion. It is a fixed height on purpose so every bundled font gets the same stroke.
     */
    const val LABEL_SOLID_BOX_FACTOR = 1.39f

    /** Gap between two stacked marker strokes, as a fraction of the font size (~2% of the frame). */
    const val LABEL_SOLID_LINE_GAP_FACTOR = 0.36f
    const val LABEL_MAX_WIDTH_FRACTION = 0.78f

    /**
     * How long a shot lasts on screen.
     *
     * Every shot is exactly this long, whatever the camera did: at [SHOT_PLAYBACK_SPEED] it consumes
     * 3.0 x 0.75 = 2 250 ms of recording. This is the window the caption or sticker lives in, so all
     * three overlays get the same three seconds of attention.
     */
    const val SHOT_SCREEN_MS = 3_000L

    /**
     * Playback rate of a live shot inside the movie (slow motion).
     *
     * 0.75 stretches 2 250 ms of footage into the 3 s the shot is on screen.
     */
    const val SHOT_PLAYBACK_SPEED = 0.75f

    /**
     * Playback rate of the footage between two shots.
     *
     * The fast whip-pan that carries the viewer to the next shot: 1.75 shortens the travel so the
     * empty stretch never dominates the movie.
     */
    const val TRANSITION_PLAYBACK_SPEED = 1.75f

    /**
     * How far camera tracking may drag an overlay from where it was placed, as a fraction of the
     * frame. Beyond this the overlay would leave the picture, which reads as "my sticker vanished".
     */
    const val TRACK_MAX_OFFSET_FRACTION = 0.18f

    const val STICKER_DRAW_ON_MIN_MS = 500L
    const val STICKER_DRAW_ON_MAX_MS = 1_000L
    const val STICKER_DRAW_ON_MS = 750L
    const val STICKER_WIGGLE_PERIOD_MS = 1_800L

    const val WATERMARK_START_VISIBLE_MS = 700L
    const val WATERMARK_START_FADE_MS = 250L
    const val WATERMARK_END_VISIBLE_MS = 2_500L
    const val WATERMARK_END_FADE_IN_MS = 200L

    const val EXPORT_VIDEO_MIME = "video/avc"
    const val EXPORT_AUDIO_MIME = "audio/mp4a-latm"
    const val EXPORT_VIDEO_BITRATE_720 = 5_000_000
    const val EXPORT_VIDEO_BITRATE_1080 = 10_000_000

    /**
     * The retro export profile, matched to the coarse look of the 2015 clips.
     *
     * 360x360, 30 fps, H.264 at ~400 kbps and AAC at 64 kbps, ~700 KB for a 14 s story. The coarse
     * texture is part of the product's identity, not a quality regression; the default stays 720p.
     */
    const val EXPORT_VIDEO_BITRATE_RETRO = 400_000
    const val EXPORT_AUDIO_BITRATE_RETRO = 64_000

    const val MIN_USABLE_SHOT_MS = 300L
    const val MIN_FREE_STORAGE_BYTES = 120L * 1024L * 1024L
    const val CACHE_MAX_BYTES = 500L * 1024L * 1024L
}
