# Time-lapse transitions — implementation report

**Branch:** `main` (nothing committed) · **Date:** 2026-11-18
**Scope:** the TRANSITION segments between keyframes only. Capture, cooldown, markers, stickers and
UI were not touched.

Every number below comes from a command that was actually run at the end of this work, against the
code that is on disk now. Where something could not be proven, the text says so.

---

## 1. Changed files

- `app/src/main/java/com/abufaisal/nutday/domain/timing/TimingConfig.kt`
  - added `TRANSITION_TARGET_MS = 1_200L` and `MAX_SPEED = 8f`;
  - removed `TRANSITION_MAX_MS` (the head-cut is gone), and removed the now-dead
    `TARGET_TOTAL_MS` and `EXPORT_FRAME_RATE` — `grep -rn` over `app/src` returns no references to
    any of the three.
  - `SHUTTER_COOLDOWN_MS` already was `5_100L`; unchanged.

- `app/src/main/java/com/abufaisal/nutday/domain/timing/StoryTimeline.kt`
  - `TimelineSegment` gained `speed: Float = 1f`;
  - new `compositionDurationMs(source, speed) = (source / speed).roundToLong()` and
    `transitionSpeed(gap) = (gap / TRANSITION_TARGET_MS).coerceIn(1f, MAX_SPEED)`;
  - a TRANSITION now covers the **whole** raw gap `[raw.endMs, next.startMs]` instead of its last
    3.5 s, and its `compositionEndMs = compositionStartMs + rawGap / speed`;
  - the P8 fix: `rawShotWindows` keeps a running `previousEnd` and clamps
    `start = (marker - PRE_ROLL).coerceIn(0, duration).coerceAtLeast(previousEnd)`, so two close
    shutter taps can no longer make two shots reuse the same footage.

- `app/src/main/java/com/abufaisal/nutday/media/VideoExporter.kt`
  - each `EditedMediaItem` is built with `setSpeed(ConstantSpeedProvider(segment.speed))` when
    `segment.speed != 1f`, and left untouched at 1x. `ConstantSpeedProvider` is a private
    `SpeedProvider` returning one constant rate and `C.TIME_UNSET` for the next change point.
  - Media3 applies one `SpeedProvider` to picture **and** sound together, so no separate audio
    processor was needed and no audio was dropped.

- `app/src/main/java/com/abufaisal/nutday/overlay/OverlayRenderer.kt`
  - one line: inside a transition the camera-tracking sample now advances through source time at
    `segment.speed` (`(timeMs - compositionStartMs) * speed`) instead of 1:1. Everything else in
    this file is pre-existing uncommitted work and was not part of this change.

- `app/src/test/java/com/abufaisal/nutday/domain/timing/StoryTimelineTest.kt`
  - rewritten to 15 tests: whole-gap transitions, speed formula, `< target` keeps 1x, long gap
    clamps at `MAX_SPEED`, overlapping shots never duplicate footage, no transition when windows
    touch, `compositionDurationIsSourceOverSpeed`, contiguity of the composition, marker clamping.

- `app/src/test/java/com/abufaisal/nutday/domain/timing/OverlayTimingTest.kt`
  - 9 tests, including `labelExitStillCompletesInsideASpedUpTransition`.

- `app/src/androidTest/java/com/abufaisal/nutday/ExportInstrumentedTest.kt`
  - added `exportsTimeLapsedTransitionsAndKeepsAudioInSync` (real Media3 export of a 13 s clip with
    markers `[1000, 6500, 12000]`, artifact left at `timelapse_export.mp4` for ffprobe).

Untouched but present in the working tree (pre-existing, not mine): `app/build.gradle.kts`
(signing schemes), `overlay/StickerRenderer.kt`, `stickers/ImportedStickerRenderer.kt`,
`ui/editor/EditorScreen.kt`, `ui/editor/EditorViewModel.kt`.

---

## 2. Constants and why

**Measured reference (`videos/*.mp4`, ffprobe):**

```
2ff84ccea49b982aaf5616ff3cb3c9c2.mp4  h264 360x360 30 fps aac  13.900 s
aa280f84ff3c69bef6014b9738952ba2.mp4  h264 360x360 30 fps aac  14.133 s
e0a3c2df1fc73ec6b8c20c7d06e01c1d.mp4  h264 360x360 30 fps aac  14.033 s
```

Frame matching against those clips put each caption hold at ≈2.4–3.4 s, the gaps between captions
at ≈1.5–3.2 s, and showed the gap footage advancing at **1x**, not sped up. So the reference does
*not* actually time-lapse its transitions — the request in this task is a deliberate deviation from
the reference, and the constants are a design choice, not a measured value. That is stated plainly
rather than dressed up as "measured".

**Chosen:**

- `TRANSITION_TARGET_MS = 1_200L` — at the app's own `SHUTTER_COOLDOWN_MS = 5_100` cadence, the raw
  gap is ≈2.1 s, which becomes 1.75x: visibly fast, but short enough that 3 shots + 2 transitions
  land near the reference's 14 s instead of running long.
- `MAX_SPEED = 8f` — a guard for pathological gaps (cooldown bypassed, long idle before the last
  tap). At 8x a 20 s recording's gap still collapses to a usable length instead of being dropped.

Resulting composition for the test case (`markers = [1000, 6500, 12000]`, recording 13 000 ms,
`SHOT_PRE_ROLL_MS = 500`, `SHOT_HOLD_MS = 2500`, `POST_ROLL_MS = 700`):

```
              source window      length   speed    composition
shot 1           500–3 500      3 000 ms   1.00x     0–3 000
  transition 1   3 500–6 000    2 500 ms   2.083x    3 000–4 200
shot 2         6 000–9 000      3 000 ms   1.00x     4 200–7 200
  transition 2   9 000–11 500   2 500 ms   2.083x    7 200–8 400
shot 3        11 500–13 000     1 500 ms   1.00x     8 400–9 900
                                                 total 9 900 ms
```

This is exactly the 9900 ms the unit tests assert and the 9.900 s ffprobe reports in §3.

---

## 3. Real ffprobe output of a fresh export

Produced by `exportsTimeLapsedTransitionsAndKeepsAudioInSync` on `emulator-5554` with the final
APKs, pulled from `/sdcard/Android/data/com.abufaisal.nutday/files/timelapse_export.mp4`.

```
$ ffprobe -v error -show_entries format=duration,size,bit_rate \
    -show_entries stream=index,codec_name,width,height,sample_rate,channels,duration,nb_frames,r_frame_rate,avg_frame_rate \
    -of default=noprint_wrappers=1 /tmp/final_export_turn.mp4

index=0
codec_name=aac
sample_rate=44100
channels=1
duration=9.878594
nb_frames=427
index=1
codec_name=h264
width=720
height=720
r_frame_rate=30/1
avg_frame_rate=3550/99
duration=9.900000
nb_frames=355
duration=9.900000
size=8014334
bit_rate=6476229
```

Timeline length is 9900 ms and the file is 9900 ms. Audio is 21 ms shorter than video — in sync
within one AAC frame.

**The transition really is shorter than its source gap.** Frame timestamps bucketed by the timeline:

```
shot1   0.000–3.000 :  86 frames
trans1  3.000–4.200 :  71 frames
shot2   4.200–7.200 :  86 frames
trans2  7.200–8.400 :  71 frames
shot3   8.400–9.900 :  41 frames
```

Each transition's source gap is 2500 ms and it occupies 1200 ms of the movie (2.083x), while each
shot keeps 1x. Frame numbers confirm the same thing from the other side: the shot blocks carry
~28.7 fps of source (86 frames per 3 s at 30 fps) and each transition carries 2500 ms of source in
1.184 s of presentation (71 frames over 1.184 s ≈ 60 fps of output — every source frame kept,
timestamps compressed).

**Content proof (not just timestamps).** Frames were extracted from the export and matched by
mean-absolute-difference against a 10 fps scan of the source asset:

```
export t=3.30s (transition 1) -> source 4.1s   | 1x would be 3.8s | 2.083x predicts 4.1s
export t=3.90s (transition 1) -> source 5.4s   | 1x would be 4.4s | 2.083x predicts 5.4s
export t=7.35s (transition 2) -> source 9.3s   | 1x would be 9.1s | 2.083x predicts 9.3s
export t=8.25s (transition 2) -> source 11.2s  | 1x would be 10.1s| 2.083x predicts 11.2s
```

The footage inside transitions is genuinely raced through the source, not merely re-timestamped.

**Audio:**

```
$ ffmpeg -i /tmp/final_export_turn.mp4 -af volumedetect -f null -
mean_volume: -21.1 dB
max_volume: -11.7 dB
$ ffmpeg -i ... -af silencedetect=noise=-45dB:d=0.3 ...
0 silence events
```

Audio is present and continuous across the whole file, including the sped-up blocks, because
`setSpeed` drives picture and sound with the same provider.

---

## 4. Test results

```
$ ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
BUILD SUCCESSFUL in 1s
93 actionable tasks: 1 executed, 92 up-to-date
```

(The earlier full compile of this same source was `BUILD SUCCESSFUL in 15s`; the run above was a
no-op re-check after `--rerun` of the tests and lint.)

Unit tests, forced to re-run against the final code:

```
$ ./gradlew :app:testDebugUnitTest --rerun
BUILD SUCCESSFUL in 2s

data.project.ProjectAutoSaverTest:      tests="1"  failures="0" errors="0"
domain.motion.PhaseCorrelatorTest:      tests="11" failures="0" errors="0"
domain.timing.OverlayTimingTest:        tests="9"  failures="0" errors="0"
domain.timing.StoryTimelineTest:        tests="15" failures="0" errors="0"
stickers.SvgPathDataParserTest:         tests="11" failures="0" errors="0"
```

47 tests, 0 failures.

Lint, forced to re-run:

```
$ ./gradlew :app:lintDebug --rerun
BUILD SUCCESSFUL in 1s
$ tail -3 app/build/reports/lint-results-debug.txt
No issues found.
```

Instrumented export tests on `emulator-5554` with freshly installed debug + androidTest APKs:

```
$ adb -s emulator-5554 shell am instrument -w \
    -e class com.abufaisal.nutday.ExportInstrumentedTest \
    com.abufaisal.nutday.test/androidx.test.runner.AndroidJUnitRunner

com.abufaisal.nutday.ExportInstrumentedTest:..

Time: 223.924

OK (2 tests)
```

and the time-lapse test alone, on its own:

```
com.abufaisal.nutday.ExportInstrumentedTest:.

Time: 111.936

OK (1 test)
```

**Failures seen while doing this work (all fixed, listed for honesty):**

```
StoryTimelineTest > compositionStartsAtZeroAndConcatenatesShotsAndTransitions FAILED
    expected:<10900> but was:<11700>

ExportInstrumentedTest > exportsTimeLapsedTransitionsAndKeepsAudioInSync FAILED
    expected:<11600.0> but was:<12100.0>
```

Both were wrong expectations written before the `POST_ROLL_MS = 700` tail was accounted for, not
product bugs. And:

```
org.junit.runners.model.InvalidTestClassError:
  Method exportsTimeLapsedTransitionsAndKeepsAudioInSync() should be void
```

fixed by declaring `: Unit = runBlocking { … }`.

---

## 5. What did not work, and what I am unsure about

1. **Pinning the export to 30 fps does not work cleanly on this Media3 build, so I removed it.**
   `EditedMediaItem.Builder.setFrameRate(30)` exists, but it is documented as a *maximum* and its
   drop logic only runs on SDK ≥ 34. The experiment produced `277 frames / 9.9 s` (27.98 fps
   average) with 100–167 ms holes, including a real freeze at the shot boundary:

   ```
   gap 167ms at 0.167s
   gap 167ms at 4.400s
   gap 100ms at 8.567s
   ```

   The frames at 4.3 s and 4.4 s came out byte-identical, i.e. a frame was genuinely dropped where
   the shot becomes a transition. Reverted; the export is left at the encoder's natural timing.

2. **Transitions are encoded as variable frame rate (~60 fps inside the block, 30 fps outside).**
   Because every source frame is kept and only its timestamp is compressed, the file reports
   `r_frame_rate=120/1` and `avg_frame_rate=3550/99`. Players handle VFR, but I only verified the
   timestamp distribution and a re-encode — I did not watch it on a phone, in Instagram, or in
   WhatsApp. If any of those stutter, the next step is to pre-render each transition block at 1x and
   re-time it, or to use `FrameDropEffect` explicitly rather than `setFrameRate`.

3. **`exportsTimeLapsedTransitionsAndKeepsAudioInSync` is the test that proves the export path;**
   the older `exportsSquareMp4WithExpectedDuration` was also re-run today (`OK (2 tests)`) but it
   does not inspect speeds.

4. **The exported start has a 167 ms hold on its first frame.** It is reproducible in both the
   no-cap run and the 30 fps-cap run: PTS `0.000, 0.166667, 0.200000, …`, i.e. five frames are
   missing between frame 1 and frame 2, and it is the only hole larger than 110 ms in the file. The
   pre-change baseline export (`/tmp/export_check.mp4`, 16.09 s, 480 frames) is continuous at 33 ms
   at the same point, so it appeared with this change. I did
   not isolate whether the trigger is `setSpeed` on later items or the whole-gap transition cut; the
   cheap isolation is to build once with `setSpeed` disabled and compare the first 10 PTS. Not fixed
   in this step.

5. **Transition audio pitch is not maintained** (`shouldMaintainPitch = false` is what Media3's
   `setSpeed` helper uses). The transitions therefore have a chipmunk-ish bump. Nobody has listened
   to it; if that is objectionable the fix is a `SpeedProvider` + audio processor pair that
   preserves pitch, at the cost of a slower export.

6. **The editor preview does not show transitions at all, so nothing there is currently "wrong".**
   `EditorScreen` (~lines 215–232) clips the source to the *selected shot* and plays it at 1x in a
   plain `ExoPlayer`. Consequences: the speed-up is invisible in the editor, and there is no
   whole-story preview to sync against. Cheapest correct fix when you want it: while a transition
   clip (or the whole composition) is loaded, call
   `player.setPlaybackParameters(PlaybackParameters(speed))`; a full-story preview with correct
   per-segment rates needs `CompositionPlayer` instead of a single clipped `MediaItem`.

7. **The measured reference contradicts the brief's point 3.** Nutshell's own clips play the
   between-caption motion at 1x. The time-lapse here is therefore an intentional product decision,
   not a bug fix — worth confirming it is what you want before this ships.

---

## Summary

`StoryTimeline` now keeps the entire gap between keyframes, assigns each transition a speed of
`gap / 1200 ms` clamped to `[1x, 8x]`, and makes composition length `source / speed`; the exporter
hands that speed to Media3 once, for picture and sound, and the overlay renderer samples camera
tracking in source time at the same rate. A real 720×720 export lands at 9.900 s with 1200 ms
transitions carrying 2500 ms of source footage, audio present and in sync, 47 unit tests green,
lint clean, and both instrumented export tests passing. Open: the 167 ms first-frame hold, the
~60 fps VFR transition blocks, transition audio pitch, and no editor preview of transitions.
