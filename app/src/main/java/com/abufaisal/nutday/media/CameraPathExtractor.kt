package com.abufaisal.nutday.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.util.Log
import com.abufaisal.nutday.domain.motion.CameraMotionAccumulator
import com.abufaisal.nutday.domain.motion.CameraPath
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Measures the per-frame global camera translation of a recorded clip.
 *
 * Two decode strategies, in order:
 *
 * 1. **MediaCodec with ByteBuffer output.** One sequential pass, so the whole clip is analysed at
 *    hardware speed. Frames are read through [MediaCodec.getOutputImage], which exposes the luma
 *    plane of a `COLOR_FormatYUV420Flexible` buffer.
 * 2. **MediaMetadataRetriever sampling.** Slower, used only when a codec refuses ByteBuffer output.
 *
 * A third option was rejected: driving the decoder into an `android.media.ImageReader` aborts the
 * whole process on some devices (Motorola/Qualcomm Android 13 raised
 * `JNI DETECTED ERROR: non-zero capacity for nullptr pointer` inside
 * `SurfaceImage.nativeCreatePlanes`), and a native abort cannot be caught in Java.
 *
 * Both strategies produce one path entry per frame of the clip.
 */
@Singleton
@SuppressLint("UseKtx")
class CameraPathExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun extract(video: File): CameraPath? = withContext(Dispatchers.IO) {
        if (!video.exists()) return@withContext null
        val fromCodec = runCatching { decodeWithCodec(video) }
            .onFailure { Log.w(TAG, "Codec decode unavailable, falling back", it) }
            .getOrNull()
        if (fromCodec != null && fromCodec.frameCount >= 2) {
            Log.i(TAG, "Camera path (codec): ${fromCodec.frameCount} frames @ ${fromCodec.frameRateHz}fps")
            return@withContext fromCodec
        }
        val fromRetriever = runCatching { decodeWithRetriever(video) }
            .onFailure { Log.w(TAG, "Retriever decode failed", it) }
            .getOrNull()
        Log.i(
            TAG,
            "Camera path (retriever): ${fromRetriever?.frameCount ?: 0} frames " +
                "@ ${fromRetriever?.frameRateHz ?: 0f}fps",
        )
        fromRetriever?.takeIf { it.frameCount >= 2 }
    }

    // ---------------------------------------------------------------- codec path

    private fun decodeWithCodec(video: File): CameraPath? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(video.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            } ?: return null
            val format = extractor.getTrackFormat(trackIndex)
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val frameRate = frameRateOf(format)
            val expected = expectedFramesOf(format, video, frameRate)

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            // null surface == ByteBuffer output; this is what avoids ImageReader.
            decoder.configure(format, null, null, 0)
            decoder.start()

            val accumulator = CameraMotionAccumulator(
                size = CameraMotionAccumulator.DEFAULT_SIZE,
                frameRateHz = frameRate,
                expectedFrames = expected,
            )
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var spins = 0

            while (!outputDone && spins < MAX_SPINS) {
                spins++
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(INPUT_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inputIndex)
                        val size = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
                        if (size == null || size < 0) {
                            decoder.queueInputBuffer(
                                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex, 0, size,
                                extractor.sampleTime.coerceAtLeast(0L), 0,
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = decoder.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER, MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    else -> if (outputIndex >= 0) {
                        val endOfStream = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0) {
                            val frame = runCatching { decoder.getOutputImage(outputIndex) }
                                .getOrNull()
                                ?.let { image ->
                                    try {
                                        readLuma(image)
                                    } finally {
                                        runCatching { image.close() }
                                    }
                                }
                            if (frame != null) {
                                val index = ((info.presentationTimeUs / 1_000_000.0) * frameRate)
                                    .roundToInt()
                                accumulator.addFrame(frame, index)
                            }
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if (endOfStream) outputDone = true
                    }
                }
            }
            return accumulator.build()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    // ------------------------------------------------------------ retriever path

    private fun decodeWithRetriever(video: File): CameraPath? {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return null
            if (durationMs <= 0L) return null
            val frameRate = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)
                ?.toFloatOrNull()
                ?.takeIf { it in 1f..120f }
                ?: 30f
            val accumulator = CameraMotionAccumulator(
                size = CameraMotionAccumulator.DEFAULT_SIZE,
                frameRateHz = frameRate,
                expectedFrames = ((durationMs / 1000.0) * frameRate)
                    .roundToInt()
                    .coerceIn(1, CameraPath.MAX_FRAMES),
            )
            val stepMs = (1_000L / SAMPLE_HZ).coerceAtLeast(1L)
            var timeMs = 0L
            var failures = 0
            while (timeMs < durationMs) {
                val bitmap = retriever.getFrameAtTime(
                    timeMs * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST,
                )
                if (bitmap == null) {
                    failures++
                    if (failures > MAX_CONSECUTIVE_FAILURES) break
                } else {
                    failures = 0
                    try {
                        lumaOf(bitmap)?.let { frame ->
                            accumulator.addFrame(
                                frame,
                                ((timeMs / 1000.0) * frameRate).roundToInt(),
                            )
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                timeMs += stepMs
            }
            return accumulator.build()
        } finally {
            runCatching { retriever.release() }
        }
    }

    // ------------------------------------------------------------------- luma

    /** Center square of the luma plane, reduced to the analyzer's square. */
    private fun readLuma(image: Image): FloatArray? {
        // planes[0] is the luma plane for every YUV layout a video decoder produces.
        val plane = image.planes.firstOrNull() ?: return null
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        if (rowStride <= 0 || pixelStride <= 0) return null
        val crop = image.cropRect
        val side = min(crop.width(), crop.height())
        if (side <= 0) return null
        val left = crop.left + (crop.width() - side) / 2
        val top = crop.top + (crop.height() - side) / 2

        val size = CameraMotionAccumulator.DEFAULT_SIZE
        val frame = FloatArray(size * size)
        val capacity = buffer.capacity()
        for (oy in 0 until size) {
            val rowBase = (top + (oy * side) / size) * rowStride
            for (ox in 0 until size) {
                val index = rowBase + (left + (ox * side) / size) * pixelStride
                frame[oy * size + ox] = if (index in 0 until capacity) {
                    (buffer.get(index).toInt() and 0xFF).toFloat()
                } else {
                    0f
                }
            }
        }
        return frame
    }

    private fun lumaOf(bitmap: android.graphics.Bitmap): FloatArray? {
        val side = min(bitmap.width, bitmap.height)
        if (side <= 0) return null
        val cropped = android.graphics.Bitmap.createBitmap(
            bitmap,
            (bitmap.width - side) / 2,
            (bitmap.height - side) / 2,
            side,
            side,
        )
        var scaled: android.graphics.Bitmap? = null
        return try {
            val size = CameraMotionAccumulator.DEFAULT_SIZE
            scaled = android.graphics.Bitmap.createScaledBitmap(cropped, size, size, true)
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            FloatArray(size * size) { index ->
                val pixel = pixels[index]
                0.299f * ((pixel shr 16) and 0xFF) +
                    0.587f * ((pixel shr 8) and 0xFF) +
                    0.114f * (pixel and 0xFF)
            }
        } catch (throwable: Throwable) {
            Log.w(TAG, "Could not convert frame", throwable)
            null
        } finally {
            if (scaled != null && scaled !== cropped) scaled.recycle()
            if (cropped !== bitmap) cropped.recycle()
        }
    }

    private fun frameRateOf(format: MediaFormat): Float =
        if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
            format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat().coerceIn(1f, 120f)
        } else {
            30f
        }

    private fun expectedFramesOf(format: MediaFormat, video: File, frameRate: Float): Int {
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
            format.getLong(MediaFormat.KEY_DURATION)
        } else {
            0L
        }
        val fromDuration = ((durationUs / 1_000_000.0) * frameRate).roundToInt()
        return if (fromDuration > 0) {
            fromDuration.coerceIn(1, CameraPath.MAX_FRAMES)
        } else {
            video.length().coerceAtLeast(1L).coerceIn(1, CameraPath.MAX_FRAMES.toLong()).toInt()
        }
    }

    private companion object {
        const val TAG = "CameraPathExtractor"
        const val INPUT_TIMEOUT_US = 10_000L
        const val OUTPUT_TIMEOUT_US = 10_000L
        const val MAX_SPINS = 400_000

        /** Retriever fallback sampling rate. */
        const val SAMPLE_HZ = 12L
        const val MAX_CONSECUTIVE_FAILURES = 5
    }
}
