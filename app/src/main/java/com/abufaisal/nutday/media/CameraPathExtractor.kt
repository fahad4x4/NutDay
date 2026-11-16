package com.abufaisal.nutday.media

import android.content.Context
import android.graphics.ImageFormat
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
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
 * Decodes a recorded clip and measures the per-frame global camera translation.
 *
 * The decoder is driven into an [ImageReader] so only the luma plane is read, downsampled to the
 * analyzer's 128 px square. That is a few milliseconds per frame, which keeps the whole 14 s story
 * under a second on a mid-range device, far cheaper than seeking with MediaMetadataRetriever.
 *
 * The square center crop matches the export's true square framing, so the resulting offsets can be
 * applied to the overlay design space without a second conversion.
 */
@Singleton
class CameraPathExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    suspend fun extract(video: File): CameraPath? = withContext(Dispatchers.IO) {
        if (!video.exists()) return@withContext null
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var reader: ImageReader? = null
        try {
            extractor.setDataSource(video.absolutePath)
            val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            } ?: return@withContext null
            val format = extractor.getTrackFormat(trackIndex)
            extractor.selectTrack(trackIndex)

            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            if (width <= 0 || height <= 0) return@withContext null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            val frameRate = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat().coerceIn(1f, 120f)
            } else {
                30f
            }
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                video.length().coerceAtLeast(1L)
            }
            val expectedFrames = ((durationUs / 1_000_000.0) * frameRate)
                .roundToInt()
                .coerceIn(1, CameraPath.MAX_FRAMES)

            val imageReader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 3)
            reader = imageReader
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, imageReader.surface, null, 0)
            decoder.start()

            val accumulator = CameraMotionAccumulator(
                size = CameraMotionAccumulator.DEFAULT_SIZE,
                frameRateHz = frameRate,
                expectedFrames = expectedFrames,
            )
            decodeLoop(extractor, decoder, imageReader, frameRate, accumulator)
            val path = accumulator.build()
            Log.i(
                TAG,
                "Camera path: ${path.frameCount} frames at ${path.frameRateHz}fps, " +
                    "${accumulator.rejectedFrames} rejected",
            )
            if (path.frameCount < 2) null else path
        } catch (throwable: Throwable) {
            Log.w(TAG, "Camera path extraction failed", throwable)
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { reader?.close() }
            runCatching { extractor.release() }
        }
    }

    private fun decodeLoop(
        extractor: MediaExtractor,
        decoder: MediaCodec,
        reader: ImageReader,
        frameRate: Float,
        accumulator: CameraMotionAccumulator,
    ) {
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
                            inputIndex,
                            0,
                            0,
                            0L,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(
                            inputIndex,
                            0,
                            size,
                            extractor.sampleTime.coerceAtLeast(0L),
                            0,
                        )
                        extractor.advance()
                    }
                }
            }

            when (val outputIndex = decoder.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                else -> {
                    if (outputIndex >= 0) {
                        val endOfStream =
                            info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0) {
                            decoder.releaseOutputBuffer(outputIndex, true)
                            val frame = readLuma(reader)
                            if (frame != null) {
                                val index = ((info.presentationTimeUs / 1_000_000.0) * frameRate)
                                    .roundToInt()
                                accumulator.addFrame(frame, index)
                            }
                        } else {
                            decoder.releaseOutputBuffer(outputIndex, false)
                        }
                        if (endOfStream) outputDone = true
                    }
                }
            }
        }
    }

    /** Copies the center square of the luma plane into a [size]x[size] float frame. */
    private fun readLuma(reader: ImageReader): FloatArray? {
        var image: Image? = null
        try {
            // The surface image is published asynchronously; give it a moment before giving up.
            val deadline = SystemClock.elapsedRealtime() + FRAME_WAIT_MS
            while (image == null && SystemClock.elapsedRealtime() < deadline) {
                image = reader.acquireLatestImage()
            }
            val current = image ?: return null
            val plane = current.planes[0]
            val buffer = plane.buffer
            val rowStride = plane.rowStride
            val pixelStride = plane.pixelStride
            val crop = current.cropRect
            val side = min(crop.width(), crop.height())
            if (side <= 0) return null
            val left = crop.left + (crop.width() - side) / 2
            val top = crop.top + (crop.height() - side) / 2

            val size = CameraMotionAccumulator.DEFAULT_SIZE
            val frame = FloatArray(size * size)
            val capacity = buffer.capacity()
            for (oy in 0 until size) {
                val sy = top + (oy * side) / size
                val rowBase = sy * rowStride
                for (ox in 0 until size) {
                    val sx = left + (ox * side) / size
                    val index = rowBase + sx * pixelStride
                    frame[oy * size + ox] = if (index in 0 until capacity) {
                        (buffer.get(index).toInt() and 0xFF).toFloat()
                    } else {
                        0f
                    }
                }
            }
            return frame
        } catch (throwable: Throwable) {
            Log.w(TAG, "Could not read luma frame", throwable)
            return null
        } finally {
            runCatching { image?.close() }
        }
    }

    private companion object {
        const val TAG = "CameraPathExtractor"
        const val INPUT_TIMEOUT_US = 10_000L
        const val OUTPUT_TIMEOUT_US = 10_000L
        const val FRAME_WAIT_MS = 120L
        const val MAX_SPINS = 400_000
    }
}
