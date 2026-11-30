# NutDay

NutDay turns three quick camera moments into a short, shareable square mini-movie. You record one
continuous clip, tap the shutter three times to mark the shots, and NutDay keeps the real motion
between them. Labels and hand-drawn-style stickers are composited by one renderer in both the editor
and the Media3 export, then encoded to an MP4 with hardware codecs.

## Download

**[⬇ Download the latest APK](https://github.com/fahad4x4/NutDay/releases/latest)** — free, works
offline, no account needed. Android 8.0 (API 26) or newer.

- **Package:** `com.abufaisal.nutday`
- **Minimum SDK:** 26
- **Compile / target SDK:** 37
- **UI:** Kotlin, Jetpack Compose, Material 3, dark-first warm-yellow brand theme
- **Capture:** CameraX Preview + VideoCapture only (shots are timestamp markers, not ImageCapture)
- **Export:** AndroidX Media3 Transformer + Effect (no FFmpeg, no internet)
- **Storage:** Room for stories, DataStore for settings, WorkManager for export
- **Credit:** NutDay — designed and developed by AbuFaisal

## Features

- One continuous recording with three shot markers, a shutter cooldown ring, torch/front-camera
  controls, permission rationale screens, microphone-optional recording, and safe discard/background
  handling.
- A single `OverlayRenderer` drives labels, built-in stickers, imported stickers, and the
  `MADE WITH / NutDay` watermark in both the editor preview and the encoded video.
- Editor with shot tabs, live video preview, scrubbing, gestures (drag, pinch, two-finger rotate,
  drag-to-trash), label styles/fonts, sticker picker, tint, undo/redo, autosave, and animated
  long-press sticker previews.
- Export through WorkManager so it survives navigation, with determinate progress, cancel, share via
  `FileProvider`, and save to `Movies/NutDay` through scoped storage.
- Home history, Settings, About, offline privacy statement, original adaptive/monochrome icon, and
  SplashScreen API entry.
- Optional runtime import of a personal SVG sticker pack (ZIP, SAF folder, or adb push) with
  category tabs, tag search, recently-used row, tint, and a disk/in-memory path cache.

## Build

Requirements: JDK 17+ (JDK 21 tested), Android SDK platform/build-tools 37, Gradle wrapper 9.9.1.

```bash
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
./gradlew :app:assembleRelease
```

The release build is minified and resource-shrunk. If `keystore.properties` exists and contains
`storeFile`, `storePassword`, `keyAlias`, and `keyPassword`, release builds are signed with that key;
otherwise the release APK is unsigned rather than being debug-signed. `keystore.properties` and
keystores are gitignored.

> This repository was developed in a Flatpak document-portal workspace where the JVM's native
> `getcwd` fails if a process starts inside the workspace path. Local builds used the Gradle binary
> from `/tmp` with `JAVA_HOME` outside the portal. On a normal checkout, use `./gradlew` as usual.

## Timing — the only place to tune the movie

All shot/transition/overlay timings are in
`app/src/main/java/com/abufaisal/nutday/domain/timing/TimingConfig.kt`:

| Constant | Default | Meaning |
|---|---:|---|
| `SHOT_PRE_ROLL_MS` | 500 | Footage kept before each shutter marker |
| `SHOT_HOLD_MS` | 2500 | Footage kept after each marker |
| `SHUTTER_COOLDOWN_MS` | 4000 | Shutter lockout / move-to-next-subject ring |
| `TRANSITION_MAX_MS` | 3500 | A real transition keeps only its last 3.5 s |
| `MAX_RECORDING_MS` | 20000 | Hard ceiling; capture auto-stops |
| `TARGET_TOTAL_MS` | 14000 | Intended finished-story length |
| `LABEL_ENTER_DELAY_MS` | 100 | Label pop/fade start |
| `LABEL_ENTER_MS` | 150 | Label pop/fade duration |
| `LABEL_EXIT_MS` | 250 | Slide-right + fade after a shot ends |
| `LAST_SHOT_FADE_MS` | 500 | Final-shot overlays fade over the last 500 ms |
| `WATERMARK_*` | 700 / 250 / 2500 / 200 | Start badge, start fade, end visible window, end fade-in |

`StoryTimeline.fromMarkers(markers, recordingDuration)` is a pure mapping from recorded footage to
the composition. It clamps the first shot at time zero, caps the last shot at the recording length,
keeps a long approach as its last 3.5 seconds, and produces a source-to-composition mapping used by
the editor and exporter. The JVM tests cover shot windows, transition capping, empty input, clamping,
overlay enter/exit, final fade, watermark timing, and sticker draw-on math.

With the default 4 s cooldown, a user who taps as soon as the ring unlocks records approximately
10.5 s. Taking a little longer to move the camera naturally extends the real transitions and brings
the story toward the 14 s target. The app never exceeds 20 s.

## Capture

`CaptureViewModel` owns timing and marker state. `CameraController` owns the CameraX binding:

- `Preview` + `VideoCapture<Recorder>` only.
- The first shutter tap starts a single continuous MP4; the marker is time 0.
- Each subsequent allowed tap records elapsed-realtime milliseconds.
- After the third marker, the recorder keeps rolling until `marker3 + SHOT_HOLD_MS`.
- A ticker updates the cooldown ring, auto-stops at the third hold or the 20 s cap, and cancels at
  `ON_STOP` with a discard.
- The square preview is a visual crop (`FILL_CENTER`); the export applies a true square
  `Presentation` crop, so preview and export framing match.
- Microphone permission is optional. If denied, no audio track is written.
- No front camera and no torch are handled as disabled controls.

## Overlay system

`overlay/OverlayRenderer` is the single source of truth. It draws in a 1080-unit design space onto an
`android.graphics.Canvas`; Compose scales that canvas to the preview and Media3 draws it into a
720/1080 bitmap for each encoded frame.

- Labels use `StaticLayout` + `TextPaint`, `TextDirectionHeuristics.FIRSTSTRONG_RTL`, and bundled
  offline fonts (Anton, Tajawal, Caveat) so Arabic shaping, Latin text, stacked labels, and signposts
  work.
- Built-in stickers are original vector artwork drawn by `StickerRenderer`; line art uses
  `PathMeasure` trimming. Imported stickers are parsed SVG paths and use the same draw/pop/animation
  contract.
- Imported sticker classes:
  - `stroke` — sequential `PathMeasure` trim.
  - `outline-fill` — artwork drawn into a save layer and revealed by a thick skeleton-mask stroke
    using `PorterDuff.DST_IN`; a directional wipe is the fallback.
  - `color` — overshoot pop plus fade and a gentle idle wiggle.
- Tintable imported art defaults to white with a dark offset shadow. The tint selector writes
  `Overlay.tintArgb`.
- Caches and reusable Paints/Paths/PathMeasures keep the steady-state render path allocation-light.
- Reduced-motion mode (system animator scale off) shortens the editor preview animations; export
  keeps its authored timing.

## Export

`media/VideoExporter` builds a Media3 `Composition` from the timeline segments:

1. For each story segment, a clipped `EditedMediaItem` with a square `Presentation` crop.
2. A composition-level `OverlayEffect` containing a dynamic `BitmapOverlay`.
3. The bitmap overlay repaints the same `OverlayRenderer` at the composition timestamp for every
   frame.
4. Hardware H.264 (`video/avc`) encoding at 5/10 Mbps; AAC audio is kept when a source audio track
   exists and the setting is on.

The export runs in `work/ExportWorker` (`@HiltWorker`) with a media-processing foreground
notification. Progress is reported through WorkManager `Data` and shown with a determinate ring and
cancel action. A successful export is recorded in Room, then the result screen offers share and
scoped-storage save.

## Personal sticker pack

The `shutterstock/` source folder and `stickerpack/` output are **not part of the APK** and are
gitignored. The pack is a personal, offline asset pipeline; no third-party sticker artwork is shipped
inside the app. The built-in starter stickers are original NutDay artwork.

The 13 licensed EPS files are converted and split by reproducible scripts in `tools/`:

```bash
tools/rebuild_pack.sh          # install deps, EPS -> PDF -> SVG, cluster, normalize, report
tools/push_stickers.sh         # push to the device inbox and trigger the in-app import receiver
```

Pipeline highlights:

- Ghostscript 10.08 is downloaded as an official self-contained snap and extracted locally by
  `tools/setup_tools.sh`; the original EPS files are only read.
- Every EPS goes Ghostscript → PDF → SVG. PyMuPDF is the built-in route; `pdftocairo` and Inkscape are
  optional fallbacks. The SVG is rasterized and compared with a direct Ghostscript render; all 13
  files currently pass below 1.5% pixel difference.
- Drawings are split with raster connected components after background/checkerboard removal.
  Compound-path holes are preserved. Per-file `tools/overrides.json` handles single-drawing merges,
  satellite marks, and a 7×4 burst grid.
- Each sticker gets a tight 512-unit viewBox, 4% padding, absolute coordinates rounded to two
  decimals, an original English id, tags, a category, a class, a tintable flag, source file ID, and
  license-traceable source index.
- A skeleton reveal path is appended as an extra invisible `class="reveal"` path for outline-fill
  stickers. The app parses it separately and never draws it as artwork.
- Duplicate silhouettes are detected with dHash + IoU and listed in
  `stickerpack/REPORT.md`.
- The generated pack contains 132 stickers from 13 files. `stickerpack/REPORT.md` has the per-source
  table, category/class totals, validation notes, and exact commands.

### Import in the app

Open **Add Sticker → Import sticker pack** and choose **Import from ZIP** or **Import from folder**.
For adb, run `tools/push_stickers.sh`; it writes to the app-specific external inbox and broadcasts:

```bash
adb shell am broadcast \
  -a com.abufaisal.nutday.IMPORT_STICKERS \
  -n com.abufaisal.nutday/.stickers.ImportStickersReceiver
```

The app copies the pack into internal storage, validates `manifest.json`, clears the parsed-path
cache, and makes it available to the picker. The receiver only reads the app's own external-files
inbox. Pack import is optional; the app works fully without it.

## Project layout

```
app/src/main/java/com/abufaisal/nutday/
├── NutDayApp.kt, MainActivity.kt, RootViewModel.kt
├── domain/        timing, models, pure timeline math
├── data/          Room, DataStore, repositories, storage, autosave
├── overlay/       shared Canvas label/sticker renderer and built-in artwork
├── stickers/      SVG parser/loader, imported pack repository, renderer, import receiver
├── media/         Media3 composition exporter, gallery saver
├── work/          WorkManager export worker
├── ui/            capture, editor, export/result, home, settings, about
├── navigation/    type-safe Compose routes
└── di/            Hilt modules
tools/             reproducible EPS conversion and pack scripts (source/pack gitignored)
stickerpack/       local generated pack and REPORT.md (gitignored)
```

## Tests and checks

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug          # configured with warningsAsErrors = true
./gradlew :app:assembleRelease
./gradlew :app:connectedDebugAndroidTest   # requires a device/emulator
python3 -m unittest discover -s tools/tests   # offline pack classification tests
```

- JVM tests cover timeline math, transition capping, overlay timing, watermark timing, sticker draw-on
  progress, SVG path commands/arcs/transforms, and manifest parsing.
- Instrumented tests cover a real Media3 export producing a square 720×720 MP4 with audio and a
  duration in the expected range, SVG import/lazy path caching, and rendering one imported sticker of
  each class at multiple animation ages.
- The sticker renderer test intentionally uses synthetic test SVGs; the licensed pack is never put
  in the APK or androidTest assets.

## Privacy

**Works fully offline. No data leaves your device.**

There is no `INTERNET` permission, no analytics, no ads, and no account. Camera and microphone
permissions are used only while recording. The app stores drafts, exports, and imported sticker files
locally. Android backup is disabled. Sharing is an explicit `ACTION_SEND` initiated by the user.

## Assumptions / known limitations

- The app is designed and laid out portrait-first. The capture/editor visual language is square;
  rotation is locked to portrait in the manifest.
- The 14 s target is content-dependent (see Timing). Real footage is never synthesized or frozen.
- If the microphone is denied, the output has no audio track rather than a silent one.
- CameraX output is a standard camera aspect; the preview and export both crop to 1:1.
- Imported SVG support targets the pack format produced by `tools/`: paths, groups, transforms, basic
  styles, and arcs. Gradients, filters, embedded images, and external references are intentionally
  ignored.
- Front camera/torch depend on hardware capabilities and are disabled when absent.
- The development environment had no KVM/accelerated emulator or physical device attached, so
  device-only checks (CameraX capture and `connectedDebugAndroidTest`) are included but were not
  executed here. JVM tests, lint, debug builds, and the release build are verified by Gradle.
- The personal sticker pack is licensed material and is intentionally excluded from git and from the
  distributed APK.

## Credits and licenses

NutDay — designed and developed by AbuFaisal. Released under the [MIT License](LICENSE).

Built with Jetpack Compose, CameraX, Media3, Hilt/Dagger, Room, DataStore, WorkManager, Coil, Kotlin
and Kotlin Coroutines. Fonts are bundled offline under the SIL Open Font License: Anton, Tajawal, and
Caveat. The app's icon, logo, watermark, and built-in stickers are original artwork. The optional
personal pack is derived from the owner's licensed Shutterstock EPS files and is not redistributed
with the app.
