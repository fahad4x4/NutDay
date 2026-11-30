package com.abufaisal.nutday.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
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
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.effect.BitmapOverlay
import androidx.media3.transformer.Effects
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.AudioEncoderSettings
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
import com.abufaisal.nutday.domain.timing.SegmentType
import com.abufaisal.nutday.domain.timing.StoryTimeline
import com.abufaisal.nutday.domain.timing.TimingConfig
import com.abufaisal.nutday.overlay.OverlayRenderer
import com.abufaisal.nutday.stickers.ImportedStickerRepository
import java.io.File
import java.io.FileOutputStream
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
    /** Retime the gaps between shots; defaults to the measured reference behaviour. */
    val timeLapse: Boolean = TimingConfig.TIMELAPSE_ENABLED,
    /** Freeze each shot into a still instead of playing its live footage. */
    val freezeHolds: Boolean = TimingConfig.FREEZE_HOLDS_ENABLED,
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

    private companion object {
        /**
         * Frame rate of a frozen hold. Media3's image item needs a rate to turn the still into a
         * constant stream of picture frames; 30 matches the camera and the transitions.
         */
        const val STILL_FRAME_RATE = 30
    }

    suspend fun export(
        request: ExportRequest,
        onProgress: (ExportProgress) -> Unit = {},
    ): ExportOutcome {
        val output = File(request.outputPath)
        val timeline = StoryTimeline.fromMarkers(
            markers = request.project.markersMs,
            recordingDurationMs = request.project.videoDurationMs,
            timeLapse = request.timeLapse,
            freezeHolds = request.freezeHolds,
        )
        check(timeline.durationMs > 0) { "Nothing to export" }
        val source = File(request.project.videoPath)
        check(source.exists()) { "Recorded video is missing" }

        // Blocking I/O (file setup, media probing, still extraction, sticker artwork loading) runs
        // off the main thread.
        val stillDirectory = File(context.cacheDir, "export-stills")
        val (sourceHasAudio, stills) = withContext(Dispatchers.IO) {
            output.parentFile?.mkdirs()
            if (output.exists()) output.delete()
            stillDirectory.deleteRecursively()
            stillDirectory.mkdirs()
            val audio = hasAudioTrack(source)
            val frames = timeline.segments.mapIndexedNotNull { index, segment ->
                if (segment.type == SegmentType.HOLD) {
                    index to extractStill(source, segment.sourceStartMs, File(stillDirectory, "hold_$index.png"))
                } else {
                    null
                }
            }.toMap()
            audio to frames
        }
        withContext(Dispatchers.IO) {
            importedStickers?.preload(request.project.overlays.mapNotNull { it.stickerId })
        }

        val renderer = OverlayRenderer(
            context = context,
            importedProvider = importedStickers?.let { repository -> repository::cachedArtwork },
            importedFrameProvider = importedStickers?.let { repository -> repository::cachedFlipbook },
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
        val items = timeline.segments.mapIndexed { index, segment ->
            when (segment.type) {
                SegmentType.HOLD -> {
                    // A hold is a frozen still of the exact frame at its marker, not live footage.
                    val still = stills[index] ?: error("Missing still frame for hold $index")
                    val image = MediaItem.Builder()
                        .setUri(Uri.fromFile(still))
                        .setMimeType(MimeTypes.IMAGE_PNG)
                        // DefaultAssetLoaderFactory only hands an item to ImageAssetLoader when the
                        // MediaItem itself carries an image duration; EditedMediaItem.durationUs
                        // alone is not enough and the still would be parsed by ExoPlayer instead.
                        .setImageDurationMs(segment.compositionDurationMs)
                        .build()
                    EditedMediaItem.Builder(image)
                        .setDurationUs(segment.compositionDurationMs * 1_000L)
                        .setFrameRate(STILL_FRAME_RATE)
                        .setEffects(Effects(emptyList(), listOf(presentation)))
                        .build()
                }

                SegmentType.SHOT,
                SegmentType.TRANSITION,
                -> {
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
                    val itemBuilder = EditedMediaItem.Builder(clip)
                        .setRemoveAudio(!keepSegmentAudio)
                        .setEffects(Effects(emptyList(), listOf(presentation)))
                    // Shots play slightly slow and transitions play fast; the frozen model can
                    // also time-lapse a gap. Media3 applies one SpeedProvider to picture and sound
                    // together, so audio stays in sync without a separate pass.
                    if (segment.speed != 1f) {
                        itemBuilder.setSpeed(ConstantSpeedProvider(segment.speed))
                    }
                    itemBuilder.build()
                }
            }
        }
        // Builder(List) starts from the default track set {TRACK_TYPE_NONE}, which is the only
        // state in which the experimental force flags are legal. Builder(Set<Int>) instead takes
        // the concrete required tracks ({AUDIO}/{VIDEO}) and rejects the force flags outright.
        val sequenceBuilder = EditedMediaItemSequence.Builder(items)
        if (request.keepAudio && sourceHasAudio) {
            // The movie opens on a still, so the audio track must be forced: Transformer 1.11.1
            // rejects a sequence that starts with an item without audio followed by items with
            // audio. Forced silence covers every hold, and the transitions keep their own sound.
            sequenceBuilder.experimentalSetForceAudioTrack(true)
        }
        val sequence = sequenceBuilder.build()
        val composition = Composition.Builder(sequence)
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf<TextureOverlay>(overlay)))))
            .build()

        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder()
                    .setBitrate(videoBitrateFor(request.quality))
                    .build(),
            )
            .apply {
                // Only the reference profile pins the audio rate; the default AAC rate is kept
                // unchanged for 720p and 1080p.
                audioBitrateFor(request.quality)?.let { bitrate ->
                    setRequestedAudioEncoderSettings(
                        AudioEncoderSettings.Builder().setBitrate(bitrate).build(),
                    )
                }
            }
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
                withContext(Dispatchers.IO) { stillDirectory.deleteRecursively() }
            }
        }
    }

    private fun videoBitrateFor(quality: VideoQuality): Int = when (quality) {
        VideoQuality.RETRO -> TimingConfig.EXPORT_VIDEO_BITRATE_RETRO
        VideoQuality.P720 -> TimingConfig.EXPORT_VIDEO_BITRATE_720
        VideoQuality.P1080 -> TimingConfig.EXPORT_VIDEO_BITRATE_1080
    }

    /** Null keeps Media3's own AAC bitrate, so the existing profiles encode exactly as before. */
    private fun audioBitrateFor(quality: VideoQuality): Int? = when (quality) {
        VideoQuality.RETRO -> TimingConfig.EXPORT_AUDIO_BITRATE_RETRO
        VideoQuality.P720, VideoQuality.P1080 -> null
    }

    /**
     * One constant playback rate for a single [EditedMediaItem]. Media3 applies it to video and
     * audio together, so a sped-up transition keeps picture and sound in sync.
     */
    private class ConstantSpeedProvider(private val speed: Float) : SpeedProvider {
        override fun getSpeed(positionUs: Long): Float = speed
        override fun getNextSpeedChangeTimeUs(positionUs: Long): Long = C.TIME_UNSET
    }

    /**
     * Writes the exact source frame at [markerMs] to [outFile] as a PNG.
     *
     * [MediaMetadataRetriever.OPTION_CLOSEST] decodes forward from the previous sync frame instead of
     * snapping to it, so the hold shows the frame the user actually saw under the shutter.
     */
    private fun extractStill(source: File, markerMs: Long, outFile: File): File {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(source.absolutePath)
            val markerUs = markerMs * 1_000L
            val frame = retriever.getFrameAtTime(markerUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(markerUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("Could not read the frame at ${markerMs}ms")
            try {
                FileOutputStream(outFile).use { stream ->
                    check(frame.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                        "Could not encode the frame at ${markerMs}ms"
                    }
                }
            } finally {
                frame.recycle()
            }
            outFile
        } finally {
            retriever.release()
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
