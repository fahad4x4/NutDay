# NutDay — read-only audit

**Audited revision:** `main` @ `50b3085` (6 modified files, 4 untracked)
**Date:** 2026-11-18
**Package:** `com.abufaisal.nutday` · **minSdk** 26 · **target/compileSdk** 37 · **version** 1.0.0 (1)
**Reference:** Nutshell Camera (Prezi), App Store id `953435157`

No file was modified to produce this audit. Everything below comes from the working tree, from build
artifacts produced against it, and from an emulator run. Where a claim could not be proven, the text
says so instead of guessing.

**Evidence used**

- `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` → BUILD SUCCESSFUL.
- Unit tests: 41 tests, 0 failures (`app/build/test-results/testDebugUnitTest/`); per class
  `ProjectAutoSaverTest` 1, `PhaseCorrelatorTest` 11, `OverlayTimingTest` 8, `StoryTimelineTest` 10,
  `SvgPathDataParserTest` 11. Result XML is newer than every modified source file.
- Lint: `app/build/reports/lint-results-debug.txt` = `No issues found.` with `warningsAsErrors` and
  `abortOnError` enabled.
- Instrumented suite on emulator `nutday_test`: 12 tests, 1 failure
  (`app/build/outputs/androidTest-results/connected/debug/TEST-nutday_test(AVD) - 11.xml`).
- `ffprobe` on a prior export artifact `/tmp/export_check.mp4`.

---

## 1. Tech stack

- **Language:** Kotlin `2.4.21`, JVM target 17, KSP `2.3.14`, AGP `9.5.1`, Gradle wrapper `9.9.1`.
- **UI:** Jetpack Compose (BOM `2026.09.00`), Material 3, `activity-compose 1.13.0`,
  `navigation-compose 2.10.2` with `@Serializable` type-safe routes, `lifecycle 2.11.0`.
- **SDK:** `minSdk 26`, `compileSdk 37`, `targetSdk 37`, `applicationId com.abufaisal.nutday`,
  version `1.0.0 (1)`.
- **Camera:** CameraX `1.6.2` (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-video`,
  `camera-view`).
- **Video processing:** Media3 `1.11.1` (`transformer`, `effect`, `exoplayer`, `common`, `ui`).
  No FFmpeg, no NDK, no native libraries.
- **DI:** Hilt `2.60.1` + `hilt-navigation-compose 1.4.0` + `hilt-work 1.4.0`.
- **Persistence:** Room `2.8.5` (schema exported to `app/schemas`), DataStore Preferences `1.3.0`.
- **Background work:** WorkManager `2.12.0`, `CoroutineWorker` with
  `FOREGROUND_SERVICE_TYPE_DATA_SYNC`.
- **Images:** Coil `3.6.3` (`coil-compose`, `coil-video`) for thumbnails; `documentfile 1.1.0` for
  SAF folder import.
- **Serialization:** `kotlinx-serialization-json 1.13.0`; coroutines `1.11.0`; splashscreen `1.2.0`.
- **Declared but unused:** `lottie-compose 6.7.1` — `app/build.gradle.kts:154`, zero references in
  Kotlin source.
- **Tests:** JUnit `4.13.2`, `kotlin-test-junit`, androidx.test `junit 1.3.0` / `runner 1.7.0` /
  `core 1.7.0` / `rules 1.7.0`, `media3-test-utils`.

---

## 2. Project structure

```
NutDay/
├── app/
│   ├── build.gradle.kts            SDK 37/26, release signing from keystore.properties, lint-as-error
│   ├── schemas/…                   exported Room schema
│   └── src/
│       ├── main/AndroidManifest.xml  CAMERA, RECORD_AUDIO, POST_NOTIFICATIONS, FGS dataSync; portrait; FileProvider
│       ├── main/java/com/abufaisal/nutday/
│       │   ├── MainActivity.kt       single activity: splash, edge-to-edge, theme, NavHost
│       │   ├── NutDayApp.kt          @HiltAndroidApp + WorkManager Configuration.Provider
│       │   ├── RootViewModel.kt      exposes AppSettings (theme) to the activity
│       │   ├── navigation/           Routes.kt (type-safe routes), NutDayNavHost.kt
│       │   ├── ui/capture/           CaptureScreen, CaptureViewModel (state machine), CameraController (CameraX)
│       │   ├── ui/editor/            EditorScreen + EditorViewModel: shot tabs, labels, stickers, gestures, undo/redo
│       │   ├── ui/export/            ExportScreen/VM (WorkManager observer), ResultScreen/VM (share/save)
│       │   ├── ui/home/              story history grid
│       │   ├── ui/settings|about|theme|components
│       │   ├── domain/timing/        TimingConfig (all timings), StoryTimeline (+ OverlayTiming)
│       │   ├── domain/model/         Project, Overlay, LabelData, VideoQuality
│       │   ├── domain/motion/        CameraPath, PhaseCorrelator, CameraMotionAccumulator
│       │   ├── overlay/              OverlayRenderer (single compositor), LabelRenderer, StickerRenderer, FontProvider
│       │   ├── stickers/             SVG parser, sticker-pack import, ImportedStickerRenderer/Repository
│       │   ├── media/                VideoExporter (Media3), GallerySaver, CameraPathAnalyzer/Extractor
│       │   ├── work/ExportWorker.kt  CoroutineWorker + foreground notification
│       │   ├── data/                 Room DB, ProjectRepository, ProjectAutoSaver, ProjectStorage, SettingsRepository
│       │   └── di/AppModule.kt       Hilt bindings
│       ├── test/                     5 JVM test files (41 tests)
│       └── androidTest/              5 instrumented files (12 tests)
├── tools/                            Python SVG/EPS pipeline, pack builder, push scripts
├── stickerpack/                      200+ SVG stickers (built-in pack source + manifest.json)
├── site/                             PHP promo/download site (untracked)
├── videos/                           3 reference Nutshell MP4s (untracked)
├── NUTSHELL_ANALYSIS.md              frame-level measurement of those reference videos
├── REVIEW_REPORT.md                  earlier review — partly stale (see P10)
└── README.md                         product, architecture and timing documentation
```

---

## 3. Feature status table

| Feature | Status | How it works today |
|---|---|---|
| Camera preview | ✅ Working | `PreviewView` (`COMPATIBLE`, `FILL_CENTER`) is bound to `ProcessCameraProvider` in `CameraController.bind()` alongside a single `VideoCapture<Recorder>`. |
| Continuous video recording | ✅ Working | One `Recording` per take via `Recorder` + `FileOutputOptions`; shots are timestamps, never separate files. No `ImageCapture` is bound at all. |
| Capturing 3 keyframes | ⚠️ Partially | `CaptureViewModel.addMarker()` stores `SystemClock.elapsedRealtime() - startElapsedMs`. But shot 1 is injected automatically at 500 ms in `onRecordingStarted()`, so the user taps only twice for 3 keyframes. |
| Cutting recording into segments | ✅ Working | `StoryTimeline.fromMarkers()` produces `TimelineSegment`s; `VideoExporter` applies one `ClippingConfiguration(start,end)` per segment on the same source file. |
| Speeding up segments between keyframes | ❌ Not implemented | No `SpeedChange`, `setSpeed`, `setFrameRate` or `PlaybackParameters` anywhere in `app/src/main` (grep returns nothing). Segments play at 1×; only a gap longer than 3.5 s has its head dropped (`TRANSITION_MAX_MS`). |
| Text overlay per keyframe | ✅ Working | `EditorViewModel.addLabel()/updateLabel()` create `Overlay(type=LABEL, shotIndex=n)`; `LabelRenderer.draw()` renders them, and `shotIndex` gates them to their shot. |
| Animated stickers per keyframe | ⚠️ Partially | Built-in stickers animate correctly (`StickerRenderer`: pop, draw-on, wiggle). Imported SVG stickers work, except the `OUTLINE_FILL` + `MASK` reveal, whose instrumented assertion fails (P2). |
| Overlay timing / sync with timeline | ✅ Working | `OverlayTiming` derives alpha/enter/exit from composition time; the same `OverlayRenderer.drawComposition(timeMs)` runs in the editor player and inside the export `BitmapOverlay.getBitmap(presentationTimeUs)`. |
| Final export / rendering | ✅ Working | Media3 `Transformer` + `Composition` of `EditedMediaItemSequence`, hardware H.264/AAC, 720² or 1080² crop. Verified by `ExportInstrumentedTest` (720×720, audio present). |
| Sharing | ✅ Working | `FileProvider.getUriForFile` + `ACTION_SEND` / `video/mp4` / `EXTRA_STREAM` / `FLAG_GRANT_READ_URI_PERMISSION` + `Intent.createChooser`; plus MediaStore save to `Movies/NutDay`. |
| Permissions handling | ⚠️ Mostly | Camera/mic runtime request via `RequestMultiplePermissions`, rationale + settings deep-link, storage only on API ≤ 28. `POST_NOTIFICATIONS` is declared but never requested (P3). |

---

## 4. Pipeline walkthrough

1. **App open.** `MainActivity.onCreate` installs the splash screen, enables edge-to-edge, collects
   `RootViewModel.settings`, and composes `NutDayNavHost`. Home shows Room-backed projects
   (`HomeViewModel`).
2. **Enter capture.** `CaptureRoute` → `CaptureScreen`. It checks `CAMERA`/`RECORD_AUDIO` with
   `checkSelfPermission`, reports to `CaptureViewModel.onPermissionsChecked`, and on Allow calls
   `permissionLauncher.launch(...)`.
3. **Bind camera.** A `DisposableEffect` calls `CaptureViewModel.attachPreview()` →
   `CameraController.bind()` → `ProcessCameraProvider.getInstance().await()`, `Preview.Builder()`,
   `Recorder.Builder().setQualitySelector(Quality.HD, fallback)`, `VideoCapture.withOutput(recorder)`,
   `bindToLifecycle(owner, selector, preview, capture)`. `CameraEvent.Bound` flips the state machine
   to `IDLE`.
4. **First shutter.** `CaptureViewModel.onShutter()` → `startRecording()`: storage check
   (`ProjectStorage.hasRoomForRecording`), new file under `filesDir/recordings`, then
   `CameraController.startRecording(file, withAudio)` → `prepareRecording(context, FileOutputOptions)`
   (+ `withAudioEnabled()` only if mic granted) → `pending.start(mainExecutor, listener)`.
5. **Recording starts.** `VideoRecordEvent.Start` → `CameraEvent.RecordingStarted` →
   `onRecordingStarted()` records `startElapsedMs`, **injects marker 1 at 500 ms**, sets
   `SHUTTER_COOLDOWN_MS` (5100 ms), emits `ShotMarked(1)`, and starts the 50 ms ticker.
6. **Shutter 2 and 3.** `onShutter()` requires `cooldownRemainingMs == 0`; `addMarker()` appends
   `elapsedRealtime() - startElapsedMs`. No bytes are written here — only a `Long`.
7. **Auto-stop.** The ticker (`CaptureViewModel.startTicker`) stops when
   `elapsed >= lastMarker + SHOT_HOLD_MS + POST_ROLL_MS` (2500 + 700 ms), hard-capped at
   `MAX_RECORDING_MS` (20 s). `stopAndFinalize()` → `CameraController.stopRecording()` →
   `Recording.stop()`, plus a 5 s timeout guard.
8. **Finalize.** `VideoRecordEvent.Finalize` → `CameraEvent.Finalized(file, durationMs, hasAudio)` →
   `onRecordingFinalized()`: discard checks, marker clamping to real duration, duplicate check, then
   `ProjectRepository.createProject(file, duration, markers)` (Room) and
   `CameraPathAnalyzer.enqueue(id, file)`.
9. **Editor.** `CaptureEvent.OpenEditor(id)` → `EditorRoute` → `EditorViewModel.load()` reads the
   project, builds `StoryTimeline.fromMarkers`, loads thumbnails, and `OverlayRenderer.drawShotPreview()`
   draws labels/stickers over a Media3 player. Every edit goes through `ProjectAutoSaver.enqueue()` →
   `ProjectRepository.saveOverlays()`.
10. **Export.** `requestExport()` → `ExportRoute` → `ExportViewModel.init` enqueues `ExportWorker`
    immediately (no options screen) with the values from `SettingsRepository`. `ExportWorker.doWork()`
    → `setForeground(...)` → `VideoExporter.export()`.
11. **Composition and encode.** `VideoExporter.export()` builds one clipped `MediaItem` per
    `TimelineSegment`, wraps each in `EditedMediaItem` with a `Presentation` SCALE_TO_FIT_WITH_CROP,
    sequences them, attaches a composition-level `OverlayEffect(CanvasOverlay)`, and calls
    `Transformer.start(composition, path)`. Progress is polled with `ProgressHolder`. On
    `onCompleted`, metadata is probed off the main thread and `ExportOutcome` returned.
12. **Result.** `ExportWorker` calls `repository.recordExport(...)` (sets `lastExportPath`) and
    returns success. `ResultViewModel` reads `project.lastExportPath`; `ResultScreen` offers Share
    (`ACTION_SEND`), Save (`GallerySaver.save`), and Done.

---

## 5. Known problems

### P1 — No time-lapse / speed-up exists
`app/src/main/java/com/abufaisal/nutday/media/VideoExporter.kt` (segment construction, ~L122–137).
Each segment is a plain `ClippingConfiguration` clip inside `EditedMediaItemSequence`; there is no
`SpeedChange` effect and no frame-rate override. Consequence: the composition lasts as long as the
footage it keeps. With the designed cadence (marker 2 at ≥5.1 s, marker 3 at ≥10.2 s, stop at
~13.4 s) every gap is smaller than `TRANSITION_MAX_MS = 3500`, so **nothing is dropped and nothing is
sped up** — the output is the raw recording at 1×, ~13.4–16 s. Only if the user waits >3.5 s after a
shot does the head of that gap get cut. This is the single largest gap against reference point 3.

### P2 — Imported `OUTLINE_FILL` mask reveal is broken (only failing test)
`app/src/main/java/com/abufaisal/nutday/stickers/ImportedStickerRenderer.kt` (drawMaskedArtwork,
~L131–166). The method draws the full artwork into a `saveLayer`, then strokes the reveal path with
`maskPaint` (`DST_IN`, `Style.STROKE`, `alpha = 255`). `DST_IN` keeps destination pixels *under the
stroke* and discards everything else, so the result is a thin band travelling along the path rather
than the artwork being progressively unmasked. The instrumented assertion at
`ImportedStickerRendererInstrumentedTest.kt:91` fails:

```
java.lang.AssertionError: mask reveal completes
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.assertTrue(Assert.java:42)
	at com.abufaisal.nutday.stickers.ImportedStickerRendererInstrumentedTest.allThreeClassesRenderAndAnimate(ImportedStickerRendererInstrumentedTest.kt:91)
```

Line 90 (`outlineStart < outlineMid`) passes while line 91 (`outlineMid < outlineEnd`) fails, so
coverage saturates before 350 ms. **Cause: not proven.** Two candidates: (a) the `DST_IN`
polarity/alpha described above, so the test measures band coverage rather than reveal progress;
(b) `revealLength` is measured from `PathMeasure` in path units while the stroke is drawn after
`canvas.scale(baseSize/512f)`, so the two length spaces disagree. Do not treat either as confirmed.

### P3 — `POST_NOTIFICATIONS` is declared but never requested
`app/src/main/AndroidManifest.xml:10`; the only permission launcher in the codebase outside capture
is the storage one in `ResultScreen.kt`. `ExportWorker` builds a `NotificationChannel` + foreground
notification, so on API 33+ the export runs but the notification is not visible in the shade. Not a
crash; a silent UX regression on modern devices.

### P4 — `hasAudio` can lie
`CameraController.kt`: `audioEnabled` is set in `bind()` but `startRecording()` decides mic use
independently, and `CameraEvent.Finalized.hasAudio = audioEnabled` reads the bind-time value. If the
mic permission is granted after binding (or audio is disabled in settings after binding), the created
project's audio metadata is wrong. Same source: `bind()` returns early when `recording != null`, so
audio state never refreshes mid-take.

### P5 — Unused dependency
`lottie-compose` is on the runtime classpath (`app/build.gradle.kts:154`) but has zero references in
`app/src/main/java`. Dead weight in the APK.

### P6 — Five dead timing constants
`EXPORT_FRAME_RATE`, `TARGET_TOTAL_MS`, `STICKER_WIGGLE_PERIOD_MS`, `WATERMARK_START_FADE_MS`,
`MIN_USABLE_SHOT_MS` are referenced nowhere outside `TimingConfig.kt` (grep = 0 hits). Practical
effect: the exporter never pins 30 fps — it inherits the source rate; `TARGET_TOTAL_MS = 14000` is
documentation only.

### P7 — Finalize timeout can race the recorder
`CaptureViewModel.stopAndFinalize()` (L271) fires `onCameraFailure` after
`FINALIZE_TIMEOUT_MS = 5000`, which calls `cleanupFile()` → `storage.deleteFiles(...)` while CameraX
may still be writing the file. Conversely, a late real `Finalize` is ignored because
`onRecordingFinalized()` early-returns when the phase is no longer `FINALIZING`. Suspected
orphan/partial-file window; not reproduced.

### P8 — Overlapping shots duplicate footage (latent)
`StoryTimeline.fromMarkers` only emits a transition when `next.startMs > raw.endMs`; if two markers
are closer than `SHOT_HOLD_MS + SHOT_PRE_ROLL_MS` (3 s), shot *n+1* re-plays footage already shown at
the end of shot *n*. The 5.1 s UI cooldown makes this unreachable through normal tapping, but it is
reachable from a hand-edited/imported project.

### P9 — Export bitmap churn
`VideoExporter.CanvasOverlay.configure()` allocates a new full-size ARGB bitmap when the video size
changes and never recycles the old one; `sizePx` is a `var` assigned only in the constructor. Only
1–2 allocations per export, so memory impact is small, but the code is misleading.

### P10 — `REVIEW_REPORT.md` is stale
It lists H-1 (`ProjectAutoSaver` uncaught exception), M-1 (`ensureArtwork` main-thread I/O), M-2..M-4
(non-null `savedStateHandle`) as open. All four are fixed in the tree: `ProjectAutoSaver.enqueue`
wraps `saveOverlays` in `runCatching` + `Log.e`, `ImportedStickerRepository.ensureArtwork/preload` use
`withContext(Dispatchers.IO)`, and all three ViewModels use nullable `savedStateHandle["projectId"]`.

### P11 — Cosmetic
Empty package directories `domain/repository/` and `permissions/` contain no files. No
`TODO`/`FIXME`/`HACK` markers exist anywhere in `app/src/main/java` (only one
`@Suppress("DEPRECATION")` at `GallerySaver.kt:57`).

### What is green
`assembleDebug` succeeds; 41/41 JVM tests pass; lint reports `No issues found.` with
`warningsAsErrors`/`abortOnError`; 11/12 instrumented tests pass, including the full export test. No
crash or ANR appears in the emulator logcat for the instrumented run.

---

## 6. Differences from the reference

1. **Input model — important conflict.** The user's spec says one continuous recording with 3 taps.
   The App Store listing for Nutshell (`id953435157`, v2.0) says the opposite: *"Just snap 3 photos…
   You never actually have to shoot a video. Simply take three snaps… Nutshell automagically creates
   a video with these three images as the beginning, middle, and end."* and *"it's a way of injecting
   motion into photos."* `NUTSHELL_ANALYSIS.md` measured the three reference files as 360×360, 30 fps,
   ~14 s, zero cuts, no duplicate frames — which is consistent with synthesized motion between stills.
   NutDay implements the continuous-recording model, not the photo-interpolation model the listing
   describes. Which one the current iOS build actually ships cannot be verified from this repository;
   this needs confirmation before more work is built on it.
2. **No speed-up.** Reference point 3 (segments between keyframes time-lapsed) is not implemented at
   all (P1). NutDay plays every kept frame at 1× and merely drops the head of gaps longer than 3.5 s.
3. **First keyframe is automatic.** `onRecordingStarted()` injects marker 1 at 500 ms, so the user
   taps twice, not three times. The opening moment is therefore chosen by the app.
4. **Fixed cadence vs. free timing.** `SHUTTER_COOLDOWN_MS = 5100` locks taps; the reference (per the
   stated spec) lets the user choose the three moments freely.
5. **Output duration.** NutDay's composition equals the footage it keeps (~13.4–16 s at the designed
   cadence); the reference files are ~14 s. Close, but by construction, not by speed-up.
6. **Resolution.** NutDay exports square 720² or 1080² H.264/AAC; the measured reference files are
   360×360.
7. **Watermark.** NutDay stamps a `MADE WITH / NutDay` badge by default
   (`AppSettings.watermarkEnabled = true`); the reference has no such badge.
8. **Backgrounding kills the take.** `CaptureViewModel.onBackgrounded()` discards the recording on
   `ON_STOP`. What the reference does here is unknown.
9. **Extra features not in the reference:** camera-motion tracking of overlays (`PhaseCorrelator`,
   `CameraPathAnalyzer`, `overlay.trackCamera`), SVG sticker-pack import (ZIP/SAF/adb), undo/redo,
   autosave, editor thumbnails per shot.
10. **Sharing.** Android share sheet via `FileProvider` covers Instagram/WhatsApp/email; the App Store
    listing mentions Instagram/Facebook/Twitter/email/WhatsApp — platform-dependent, not a
    functional gap.

---

## 7. Key code

The files below are pasted verbatim from the working tree.

### `app/src/main/java/com/abufaisal/nutday/ui/capture/CameraController.kt`

```kotlin
package com.abufaisal.nutday.ui.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class CameraFacing { BACK, FRONT }

sealed interface CameraEvent {
    data class Bound(
        val facing: CameraFacing,
        val hasFrontCamera: Boolean,
        val hasFlash: Boolean,
    ) : CameraEvent

    data object RecordingStarted : CameraEvent

    data class Finalized(
        val file: File,
        val durationMs: Long,
        val hasAudio: Boolean,
    ) : CameraEvent

    data class Failure(val message: String, val cause: Throwable? = null) : CameraEvent
}

/**
 * Owns the CameraX preview/video binding. Only Preview + VideoCapture are bound, so recording is
 * one continuous asset; shots are timestamps, not separate photos.
 */
@Singleton
class CameraController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val _events = MutableSharedFlow<CameraEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CameraEvent> = _events

    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var camera: Camera? = null
    private var recording: Recording? = null
    private var currentFacing = CameraFacing.BACK
    private var audioEnabled = false

    suspend fun bind(
        owner: LifecycleOwner,
        previewView: PreviewView,
        facing: CameraFacing,
        withAudio: Boolean,
    ) {
        if (recording != null) return
        currentFacing = facing
        audioEnabled = withAudio
        val cameraProvider = provider ?: runCatching {
            ProcessCameraProvider.getInstance(context).await()
        }.getOrElse { throwable ->
            _events.tryEmit(CameraEvent.Failure("Camera unavailable", throwable))
            return
        }.also {
            provider = it
        }
        val selector = if (facing == CameraFacing.FRONT) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val hasFront = runCatching { cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }
            .getOrDefault(false)
        try {
            cameraProvider.unbindAll()
            val newPreview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val recorder = Recorder.Builder()
                .setQualitySelector(
                    QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)),
                )
                .build()
            val capture = VideoCapture.withOutput(recorder)
            val boundCamera = cameraProvider.bindToLifecycle(owner, selector, newPreview, capture)
            preview = newPreview
            videoCapture = capture
            camera = boundCamera
            _events.tryEmit(
                CameraEvent.Bound(
                    facing = facing,
                    hasFrontCamera = hasFront,
                    hasFlash = boundCamera.cameraInfo.hasFlashUnit(),
                ),
            )
        } catch (throwable: Throwable) {
            _events.tryEmit(CameraEvent.Failure("Camera unavailable", throwable))
        }
    }

    fun startRecording(file: File, withAudio: Boolean) {
        val capture = videoCapture ?: run {
            _events.tryEmit(CameraEvent.Failure("Camera is not ready"))
            return
        }
        val options = FileOutputOptions.Builder(file).build()
        var pending = capture.output.prepareRecording(context, options)
        if (withAudio && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            pending = runCatching { pending.withAudioEnabled() }.getOrElse { pending }
        }
        recording = runCatching {
            pending.start(mainExecutor) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> _events.tryEmit(CameraEvent.RecordingStarted)
                    is VideoRecordEvent.Finalize -> {
                        recording = null
                        val durationMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                        if (event.hasError()) {
                            _events.tryEmit(
                                CameraEvent.Failure(
                                    "Recording stopped with error ${event.error}",
                                    event.cause,
                                ),
                            )
                        } else {
                            _events.tryEmit(
                                CameraEvent.Finalized(
                                    file = file,
                                    durationMs = durationMs,
                                    hasAudio = audioEnabled,
                                ),
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }.getOrElse { throwable ->
            _events.tryEmit(CameraEvent.Failure("Failed to start recording", throwable))
            null
        }
    }

    fun stopRecording() {
        recording?.stop()
    }

    fun setTorch(enabled: Boolean): Boolean {
        val camera = camera ?: return false
        if (!camera.cameraInfo.hasFlashUnit()) return false
        camera.cameraControl.enableTorch(enabled)
        return true
    }

    fun release() {
        recording?.stop()
        recording = null
        provider?.unbindAll()
        provider = null
        preview = null
        videoCapture = null
        camera = null
    }

    private suspend fun <T> com.google.common.util.concurrent.ListenableFuture<T>.await(): T =
        suspendCancellableCoroutine { continuation ->
            addListener(
                {
                    try {
                        continuation.resume(get())
                    } catch (throwable: Throwable) {
                        continuation.resumeWithException(throwable)
                    }
                },
                mainExecutor,
            )
            continuation.invokeOnCancellation { cancel(true) }
        }
}
```

### `app/src/main/java/com/abufaisal/nutday/ui/capture/CaptureViewModel.kt`

```kotlin
package com.abufaisal.nutday.ui.capture

import android.annotation.SuppressLint
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.camera.view.PreviewView
import com.abufaisal.nutday.R
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.data.settings.SettingsRepository
import com.abufaisal.nutday.data.storage.ProjectStorage
import com.abufaisal.nutday.domain.timing.TimingConfig
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CapturePhase { PERMISSION, IDLE, STARTING, RECORDING, FINALIZING, SAVING, ERROR }

data class CaptureUiState(
    val phase: CapturePhase = CapturePhase.PERMISSION,
    val cameraPermission: Boolean = false,
    val microphonePermission: Boolean = false,
    val microphoneDenied: Boolean = false,
    val permanentlyDenied: Boolean = false,
    val facing: CameraFacing = CameraFacing.BACK,
    val hasFrontCamera: Boolean = true,
    val hasFlash: Boolean = false,
    val torchOn: Boolean = false,
    val markers: List<Long> = emptyList(),
    val elapsedMs: Long = 0L,
    val cooldownRemainingMs: Long = 0L,
    val errorRes: Int? = null,
    val isFinalizing: Boolean = false,
) {
    val shotCount: Int get() = markers.size
    val nextShot: Int get() = (markers.size + 1).coerceAtMost(3)
    val canTapShutter: Boolean
        get() = phase == CapturePhase.IDLE ||
            (phase == CapturePhase.RECORDING && shotCount < 3 && cooldownRemainingMs == 0L)
    val progress: Float get() = shotCount / 3f
}

sealed interface CaptureEvent {
    data class OpenEditor(val projectId: Long) : CaptureEvent
    data object Closed : CaptureEvent
    data class Message(val resId: Int) : CaptureEvent
    data class ShotMarked(val shot: Int) : CaptureEvent
}

@SuppressLint("StaticFieldLeak")
@HiltViewModel
class CaptureViewModel @Inject constructor(
    private val cameraController: CameraController,
    private val repository: ProjectRepository,
    private val storage: ProjectStorage,
    private val settingsRepository: SettingsRepository,
    private val cameraPaths: com.abufaisal.nutday.media.CameraPathAnalyzer,
) : ViewModel() {

    private val _state = MutableStateFlow(CaptureUiState())
    val state: StateFlow<CaptureUiState> = _state.asStateFlow()

    private val _events = Channel<CaptureEvent>(capacity = Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var lifecycleOwner: LifecycleOwner? = null
    private var previewView: PreviewView? = null
    private var previewAttached = false
    private var recordingFile: File? = null
    private var startElapsedMs = 0L
    private var ticker: Job? = null
    private var stopRequested = false
    private var pendingDiscard = false
    private var keepAudio = true

    init {
        viewModelScope.launch {
            keepAudio = settingsRepository.settings.first().keepAudio
        }
        viewModelScope.launch {
            cameraController.events.collect { event ->
                when (event) {
                    is CameraEvent.Bound -> _state.update {
                        it.copy(
                            facing = event.facing,
                            hasFrontCamera = event.hasFrontCamera,
                            hasFlash = event.hasFlash,
                            phase = if (it.cameraPermission) CapturePhase.IDLE else CapturePhase.PERMISSION,
                        )
                    }
                    CameraEvent.RecordingStarted -> onRecordingStarted()
                    is CameraEvent.Finalized -> onRecordingFinalized(event)
                    is CameraEvent.Failure -> onCameraFailure(event)
                }
            }
        }
    }

    fun onPermissionsChecked(
        cameraGranted: Boolean,
        microphoneGranted: Boolean,
        permanentlyDenied: Boolean,
    ) {
        _state.update {
            it.copy(
                cameraPermission = cameraGranted,
                microphonePermission = microphoneGranted,
                microphoneDenied = !microphoneGranted,
                permanentlyDenied = permanentlyDenied && !cameraGranted,
                phase = if (cameraGranted) {
                    if (it.phase == CapturePhase.PERMISSION) CapturePhase.IDLE else it.phase
                } else {
                    CapturePhase.PERMISSION
                },
            )
        }
    }

    fun attachPreview(owner: LifecycleOwner, view: PreviewView) {
        lifecycleOwner = owner
        previewView = view
        if (!_state.value.cameraPermission) return
        if (previewAttached && _state.value.phase != CapturePhase.ERROR) return
        bindCamera()
    }

    fun detachPreview() {
        previewAttached = false
        previewView = null
        lifecycleOwner = null
        if (_state.value.phase != CapturePhase.RECORDING &&
            _state.value.phase != CapturePhase.STARTING &&
            _state.value.phase != CapturePhase.FINALIZING
        ) {
            cameraController.release()
        }
    }

    private fun bindCamera() {
        val owner = lifecycleOwner ?: return
        val view = previewView ?: return
        previewAttached = true
        viewModelScope.launch {
            cameraController.bind(
                owner = owner,
                previewView = view,
                facing = _state.value.facing,
                withAudio = _state.value.microphonePermission && keepAudio,
            )
        }
    }

    fun onShutter() {
        val current = _state.value
        when {
            current.phase == CapturePhase.IDLE -> startRecording()
            current.phase == CapturePhase.RECORDING &&
                current.shotCount < 3 &&
                current.cooldownRemainingMs == 0L -> addMarker()
            current.phase == CapturePhase.RECORDING && current.cooldownRemainingMs > 0L -> Unit
        }
    }

    private fun startRecording() {
        if (!storage.hasRoomForRecording()) {
            _state.update { it.copy(errorRes = R.string.capture_storage_low) }
            _events.trySend(CaptureEvent.Message(R.string.capture_storage_low))
            return
        }
        val file = storage.newRecordingFile()
        recordingFile = file
        stopRequested = false
        pendingDiscard = false
        _state.update {
            it.copy(
                phase = CapturePhase.STARTING,
                markers = emptyList(),
                elapsedMs = 0,
                cooldownRemainingMs = 0,
                errorRes = null,
                isFinalizing = false,
                torchOn = false,
            )
        }
        cameraController.setTorch(false)
        cameraController.startRecording(
            file = file,
            withAudio = _state.value.microphonePermission && keepAudio,
        )
    }

    private fun onRecordingStarted() {
        if (_state.value.phase != CapturePhase.STARTING) return
        startElapsedMs = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                phase = CapturePhase.RECORDING,
                // The first shot keeps SHOT_PRE_ROLL_MS of footage before its marked moment so the
                // story opens on real footage like the reference app, and so a full-cadence capture
                // composes to ~14 s (pre-roll + 2 x cooldown + hold + post-roll).
                markers = listOf(TimingConfig.SHOT_PRE_ROLL_MS),
                elapsedMs = 0L,
                cooldownRemainingMs = TimingConfig.SHUTTER_COOLDOWN_MS,
            )
        }
        _events.trySend(CaptureEvent.ShotMarked(1))
        startTicker()
    }

    private fun addMarker() {
        val elapsed = SystemClock.elapsedRealtime() - startElapsedMs
        val current = _state.value
        val markers = (current.markers + elapsed).take(3)
        val cooldown = if (markers.size >= 3) 0L else TimingConfig.SHUTTER_COOLDOWN_MS
        _state.update {
            it.copy(
                markers = markers,
                cooldownRemainingMs = cooldown,
                elapsedMs = elapsed,
            )
        }
        _events.trySend(CaptureEvent.ShotMarked(markers.size))
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = viewModelScope.launch {
            while (true) {
                val current = _state.value
                if (current.phase != CapturePhase.RECORDING) break
                val elapsed = SystemClock.elapsedRealtime() - startElapsedMs
                val lastMarker = current.markers.lastOrNull()
                val cooldown = if (current.markers.size >= 3 || lastMarker == null) {
                    0L
                } else {
                    (lastMarker + TimingConfig.SHUTTER_COOLDOWN_MS - elapsed).coerceAtLeast(0L)
                }
                _state.update { it.copy(elapsedMs = elapsed, cooldownRemainingMs = cooldown) }
                if (current.markers.size >= 3 &&
                    elapsed >= current.markers.last() + TimingConfig.SHOT_HOLD_MS +
                    TimingConfig.POST_ROLL_MS
                ) {
                    stopAndFinalize()
                    break
                }
                if (elapsed >= TimingConfig.MAX_RECORDING_MS) {
                    if (current.markers.size < 3) {
                        pendingDiscard = true
                        _events.trySend(CaptureEvent.Message(R.string.capture_too_short))
                    }
                    stopAndFinalize()
                    break
                }
                delay(50)
            }
        }
    }

    private fun stopAndFinalize() {
        if (stopRequested) return
        stopRequested = true
        ticker?.cancel()
        ticker = null
        _state.update { it.copy(phase = CapturePhase.FINALIZING, isFinalizing = true) }
        cameraController.stopRecording()
        viewModelScope.launch {
            delay(FINALIZE_TIMEOUT_MS)
            if (_state.value.phase == CapturePhase.FINALIZING) {
                onCameraFailure(CameraEvent.Failure("Recording finalize timed out"))
            }
        }
    }

    fun discard() {
        if (_state.value.phase == CapturePhase.SAVING) return
        pendingDiscard = true
        if (_state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING
        ) {
            stopAndFinalize()
        } else {
            cleanupFile()
            _events.trySend(CaptureEvent.Closed)
        }
    }

    fun onBackgrounded() {
        if (_state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING
        ) {
            pendingDiscard = true
            _events.trySend(CaptureEvent.Message(R.string.capture_backgrounded))
            stopAndFinalize()
        }
    }

    fun toggleTorch() {
        if (_state.value.phase == CapturePhase.RECORDING) return
        if (!_state.value.hasFlash) return
        val next = !_state.value.torchOn
        if (cameraController.setTorch(next)) {
            _state.update { it.copy(torchOn = next) }
        }
    }

    fun switchCamera() {
        if (!_state.value.hasFrontCamera) {
            _events.trySend(CaptureEvent.Message(R.string.capture_no_front_camera))
            return
        }
        if (_state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING ||
            _state.value.phase == CapturePhase.FINALIZING ||
            _state.value.phase == CapturePhase.SAVING
        ) {
            return
        }
        _state.update {
            it.copy(
                facing = if (it.facing == CameraFacing.BACK) CameraFacing.FRONT else CameraFacing.BACK,
                torchOn = false,
                phase = CapturePhase.IDLE,
            )
        }
        previewAttached = false
        cameraController.setTorch(false)
        bindCamera()
    }

    fun retryCamera() {
        if (!_state.value.cameraPermission) return
        _state.update { it.copy(errorRes = null, phase = CapturePhase.IDLE) }
        previewAttached = false
        bindCamera()
    }

    private fun onRecordingFinalized(event: CameraEvent.Finalized) {
        if (_state.value.phase != CapturePhase.FINALIZING) return
        recordingFile = event.file
        if (pendingDiscard) {
            cleanupFile()
            resetAfterRecording()
            _events.trySend(CaptureEvent.Closed)
            return
        }
        val current = _state.value
        if (current.markers.size < 3) {
            cleanupFile()
            resetAfterRecording()
            _events.trySend(CaptureEvent.Message(R.string.capture_too_short))
            return
        }
        val duration = if (event.durationMs > 0) event.durationMs else current.elapsedMs
        val markers = current.markers.map { it.coerceIn(0L, duration) }
        if (markers.distinct().size < 3) {
            cleanupFile()
            resetAfterRecording()
            _events.trySend(CaptureEvent.Message(R.string.capture_too_short))
            return
        }
        _state.update { it.copy(phase = CapturePhase.SAVING, isFinalizing = true) }
        viewModelScope.launch {
            val id = runCatching {
                repository.createProject(event.file, duration, markers)
            }.getOrNull()
            if (id == null) {
                cleanupFile()
                resetAfterRecording()
                _events.trySend(CaptureEvent.Message(R.string.error_generic))
            } else {
                // Analysis runs on an application-scoped worker because this ViewModel is cleared
                // when the capture destination is popped on the way to the editor.
                cameraPaths.enqueue(id, event.file)
                _events.trySend(CaptureEvent.OpenEditor(id))
            }
        }
    }

    private fun onCameraFailure(event: CameraEvent.Failure) {
        val wasRecording = _state.value.phase == CapturePhase.RECORDING ||
            _state.value.phase == CapturePhase.STARTING ||
            _state.value.phase == CapturePhase.FINALIZING
        if (wasRecording) {
            cleanupFile()
        }
        _state.update {
            it.copy(
                phase = CapturePhase.ERROR,
                errorRes = R.string.capture_failed,
                isFinalizing = false,
            )
        }
        _events.trySend(CaptureEvent.Message(R.string.capture_failed))
    }

    private fun resetAfterRecording() {
        ticker?.cancel()
        ticker = null
        stopRequested = false
        pendingDiscard = false
        recordingFile = null
        _state.update {
            it.copy(
                phase = if (it.cameraPermission) CapturePhase.IDLE else CapturePhase.PERMISSION,
                markers = emptyList(),
                elapsedMs = 0,
                cooldownRemainingMs = 0,
                isFinalizing = false,
            )
        }
        previewAttached = false
        bindCamera()
    }

    private fun cleanupFile() {
        recordingFile?.let { file ->
            viewModelScope.launch { storage.deleteFiles(file.absolutePath) }
        }
        recordingFile = null
        stopRequested = false
        pendingDiscard = false
        _state.update {
            it.copy(phase = CapturePhase.IDLE, markers = emptyList(), elapsedMs = 0, cooldownRemainingMs = 0)
        }
    }

    override fun onCleared() {
        ticker?.cancel()
        cameraController.release()
    }

    private companion object {
        const val FINALIZE_TIMEOUT_MS = 5_000L
        const val TAG = "CaptureViewModel"
    }
}
```

### `app/src/main/java/com/abufaisal/nutday/domain/timing/StoryTimeline.kt`

```kotlin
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
```

### `app/src/main/java/com/abufaisal/nutday/overlay/OverlayRenderer.kt`

```kotlin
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
                    anchorSourceMs = shot.startMs,
                    sourceTimeMs = segment.sourceStartMs + (timeMs - segment.compositionStartMs),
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
            drawShotOverlays(
                canvas = canvas,
                shotIndex = shotIndex,
                localTimeMs = localTimeMs,
                compositionTimeMs = localTimeMs,
                shotDurationMs = shot.endMs - shot.startMs,
                allowExit = false,
                anchorSourceMs = shot.startMs,
                sourceTimeMs = shot.startMs + localTimeMs.coerceAtLeast(0L),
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
    }

    /** Camera displacement for editor hit-testing at a given preview time. */
    fun cameraOffsetAt(shotIndex: Int, localTimeMs: Long, overlay: Overlay): CameraOffset {
        val shot = timeline?.shotAt(shotIndex) ?: return CameraOffset.ZERO
        return cameraOffsetFor(
            overlay = overlay,
            anchorSourceMs = shot.startMs,
            sourceTimeMs = shot.startMs + localTimeMs.coerceAtLeast(0L),
        )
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
```

### `app/src/main/java/com/abufaisal/nutday/media/VideoExporter.kt`

```kotlin
package com.abufaisal.nutday.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.transformer.Effects
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.abufaisal.nutday.domain.model.Project
import com.abufaisal.nutday.domain.model.VideoQuality
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.overlay.OverlayRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ExportRequest(
    val project: Project,
    val quality: VideoQuality,
    val keepAudio: Boolean,
    val outputPath: String,
    val watermarkEnabled: Boolean = true,
    val cameraTrackingEnabled: Boolean = true,
)

data class ExportOutcome(
    val outputPath: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val hasAudio: Boolean,
)

sealed interface ExportProgress {
    data class Rendering(val percent: Int) : ExportProgress
    data object Finalizing : ExportProgress
}

/**
 * Builds a Media3 Composition from the single continuous recording and renders it with hardware
 * encoders. All visual compositing goes through [OverlayRenderer] so the encoded result is
 * pixel-consistent with the editor.
 */
@OptIn(UnstableApi::class)
class VideoExporter(
    private val context: Context,
    private val importedStickers: ImportedStickerRepository? = null,
) {

    suspend fun export(
        request: ExportRequest,
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportOutcome {
        val output = File(request.outputPath)
        val timeline = StoryTimeline.fromMarkers(
            markers = request.project.markersMs,
            recordingDurationMs = request.project.videoDurationMs,
        )
        check(timeline.durationMs > 0) { "Nothing to export" }
        val source = File(request.project.videoPath)
        check(source.exists()) { "Recorded video is missing" }

        // Blocking I/O (file setup, media probing, sticker artwork loading) runs off the main thread.
        val sourceHasAudio = withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            if (output.exists()) output.delete()
            hasAudioTrack(source)
        }
        withContext(Dispatchers.IO) {
            importedStickers?.preload(request.project.overlays.mapNotNull { it.stickerId })
        }

        val renderer = OverlayRenderer(
            context = context,
            importedProvider = importedStickers?.let { repository -> repository::cachedArtwork },
        )
        renderer.setStory(
            timeline = timeline,
            overlays = request.project.overlays,
            storyDurationMs = timeline.durationMs,
            watermarkEnabled = request.watermarkEnabled,
            cameraPath = request.project.cameraPath,
            cameraTrackingEnabled = request.cameraTrackingEnabled,
        )
        val overlay = CanvasOverlay(renderer, request.quality.sizePx)
        val presentation = Presentation.createForWidthAndHeight(
            request.quality.sizePx,
            request.quality.sizePx,
            Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP,
        )
        val items = timeline.segments.map { segment ->
            val clip = MediaItem.Builder()
                .setUri(Uri.fromFile(source))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(segment.sourceStartMs)
                        .setEndPositionMs(segment.sourceEndMs)
                        .build(),
                )
                .build()
            val keepSegmentAudio = request.keepAudio && sourceHasAudio
            EditedMediaItem.Builder(clip)
                .setRemoveAudio(!keepSegmentAudio)
                .setEffects(Effects(emptyList(), listOf(presentation)))
                .build()
        }
        val trackTypes = buildSet {
            add(C.TRACK_TYPE_VIDEO)
            if (request.keepAudio && sourceHasAudio) add(C.TRACK_TYPE_AUDIO)
        }
        val sequence = EditedMediaItemSequence.Builder(trackTypes)
            .addItems(items)
            .build()
        val composition = Composition.Builder(sequence)
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf<TextureOverlay>(overlay)))))
            .build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(
                        if (request.quality == VideoQuality.P1080) {
                            TimingConfig.EXPORT_VIDEO_BITRATE_1080
                        } else {
                            TimingConfig.EXPORT_VIDEO_BITRATE_720
                        },
                    )
                    .build(),
            )
            .build()

        val completion = CompletableDeferred<ExportOutcome>()
        var completed = false

        // Transformer start and listener delivery stay on the main looper; only the blocking
        // metadata read is dispatched to IO.
        return withContext(Dispatchers.Main.immediate) {
            val exportScope = this
            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (completed) return
                    completed = true
                    exportScope.launch {
                        // Both the metadata probe and the file stat touch the disk.
                        val (metadata, fileSizeBytes) = withContext(Dispatchers.IO) {
                            readMetadata(output) to output.length()
                        }
                        completion.complete(
                            ExportOutcome(
                                outputPath = output.absolutePath,
                                durationMs = metadata?.durationMs ?: exportResult.approximateDurationMs,
                                width = metadata?.width ?: request.quality.sizePx,
                                height = metadata?.height ?: request.quality.sizePx,
                                fileSizeBytes = fileSizeBytes,
                                hasAudio = metadata?.hasAudio ?: (request.keepAudio && sourceHasAudio),
                            ),
                        )
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    if (completed) return
                    completed = true
                    completion.completeExceptionally(exportException)
                }
            }

            val transformerBuilder = Transformer.Builder(context)
                .setVideoMimeType(TimingConfig.EXPORT_VIDEO_MIME)
                .setLooper(Looper.getMainLooper())
                .setEncoderFactory(encoderFactory)
                .addListener(listener)
            if (request.keepAudio && sourceHasAudio) {
                transformerBuilder.setAudioMimeType(TimingConfig.EXPORT_AUDIO_MIME)
            }
            val transformer = transformerBuilder.build()

            val progressJob = launch {
                val holder = ProgressHolder()
                while (!completion.isCompleted) {
                    val state = transformer.getProgress(holder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(ExportProgress.Rendering(holder.progress.coerceIn(0, 100)))
                    }
                    delay(180)
                }
            }

            try {
                transformer.start(composition, output.absolutePath)
                onProgress(ExportProgress.Rendering(0))
                val result = completion.await()
                ensureActive()
                onProgress(ExportProgress.Finalizing)
                result
            } catch (throwable: Throwable) {
                if (!completed) transformer.cancel()
                if (!completed && output.exists()) output.delete()
                throw throwable
            } finally {
                progressJob.cancel()
                renderer.clearCaches()
            }
        }
    }

    private fun hasAudioTrack(file: File): Boolean {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            (0 until extractor.trackCount).any { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            }
        } catch (_: Exception) {
            false
        } finally {
            extractor.release()
        }
    }

    private fun readMetadata(file: File): Metadata? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            Metadata(durationMs = duration, width = width, height = height, hasAudio = hasAudio)
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private data class Metadata(
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val hasAudio: Boolean,
    )

    /**
     * A BitmapOverlay whose bitmap is repainted by [OverlayRenderer] for each presentation frame.
     * The bitmap is reused and every draw bumps its generation id, which tells Media3 to upload
     * a fresh texture.
     */
    @OptIn(UnstableApi::class)
    @SuppressLint("UseKtx")
    private class CanvasOverlay(
        private val renderer: OverlayRenderer,
        private var sizePx: Int,
    ) : BitmapOverlay() {
        private var bitmap = android.graphics.Bitmap.createBitmap(
            sizePx,
            sizePx,
            android.graphics.Bitmap.Config.ARGB_8888,
        )
        private val canvas = Canvas(bitmap)

        override fun configure(videoSize: Size) {
            if (videoSize.width > 0 && videoSize.height > 0 &&
                (videoSize.width != bitmap.width || videoSize.height != bitmap.height)
            ) {
                // Create the new bitmap before swapping so the GL thread never sees a recycled one.
                val newBitmap = android.graphics.Bitmap.createBitmap(
                    videoSize.width,
                    videoSize.height,
                    android.graphics.Bitmap.Config.ARGB_8888,
                )
                bitmap = newBitmap
                canvas.setBitmap(bitmap)
            }
        }

        override fun getBitmap(presentationTimeUs: Long): android.graphics.Bitmap {
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            renderer.drawComposition(
                canvas = canvas,
                timeMs = presentationTimeUs / 1_000L,
                width = bitmap.width,
                height = bitmap.height,
            )
            return bitmap
        }
    }
}
```

