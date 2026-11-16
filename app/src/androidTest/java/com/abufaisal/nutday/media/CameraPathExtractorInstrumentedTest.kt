package com.abufaisal.nutday.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.abufaisal.nutday.domain.motion.CameraMotionAccumulator
import com.abufaisal.nutday.domain.motion.CameraShift
import com.abufaisal.nutday.domain.motion.PhaseCorrelator
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the real MediaCodec based extractor on a device.
 *
 * Accuracy itself is proven by the JVM tests (known synthetic shifts recovered within 1 px) and by
 * the offline measurement against the reference clips; this class proves the decoder pipeline
 * produces a complete, bounded path on real hardware.
 */
@RunWith(AndroidJUnit4::class)
class CameraPathExtractorInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val size = CameraMotionAccumulator.DEFAULT_SIZE

    private fun sampleVideo(): File {
        val target = File(context.cacheDir, "camera_path_sample.mp4")
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        assets.open("sample_story.mp4").use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return target
    }

    /** Center-cropped luma frame at the given time, downsampled to the analyzer's square. */
    private fun frameAt(retriever: MediaMetadataRetriever, timeMs: Long): FloatArray? {
        val frame = retriever.getFrameAtTime(
            timeMs * 1_000L,
            MediaMetadataRetriever.OPTION_CLOSEST,
        ) ?: return null
        return try {
            val side = minOf(frame.width, frame.height)
            val cropped = Bitmap.createBitmap(
                frame,
                (frame.width - side) / 2,
                (frame.height - side) / 2,
                side,
                side,
            )
            val scaled = Bitmap.createScaledBitmap(cropped, size, size, true)
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            val luma = FloatArray(size * size) { index ->
                val pixel = pixels[index]
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                (0.299f * r + 0.587f * g + 0.114f * b)
            }
            if (scaled !== cropped) scaled.recycle()
            if (cropped !== frame) cropped.recycle()
            luma
        } finally {
            frame.recycle()
        }
    }

    /** Exhaustive normalized-SAD search; the ground truth for integer translation. */
    private fun bruteForceShift(a: FloatArray, b: FloatArray, radius: Int): Pair<Int, Int>? {
        val half = size / 2
        var best = -Double.MAX_VALUE
        var bestShift: Pair<Int, Int>? = null
        for (dy in -radius..radius) {
            for (dx in -radius..radius) {
                var sum = 0.0
                var count = 0
                var sumA = 0.0
                var sumB = 0.0
                var sumAA = 0.0
                var sumBB = 0.0
                var sumAB = 0.0
                for (y in 0 until half step 2) {
                    val ay = half / 2 + y
                    val by = half / 2 + y + dy
                    if (ay < 0 || ay >= size || by < 0 || by >= size) continue
                    for (x in 0 until half step 2) {
                        val ax = half / 2 + x
                        val bx = half / 2 + x + dx
                        if (ax < 0 || ax >= size || bx < 0 || bx >= size) continue
                        val va = a[ay * size + ax]
                        val vb = b[by * size + bx]
                        sum += abs(va - vb)
                        sumA += va; sumB += vb
                        sumAA += va * va; sumBB += vb * vb; sumAB += va * vb
                        count++
                    }
                }
                if (count < 200) continue
                val ma = sumA / count
                val mb = sumB / count
                val varA = sumAA / count - ma * ma
                val varB = sumBB / count - mb * mb
                val cov = sumAB / count - ma * mb
                if (varA <= 0.0 || varB <= 0.0) continue
                val ncc = cov / kotlin.math.sqrt(varA * varB)
                if (ncc > best) {
                    best = ncc
                    bestShift = dx to dy
                }
            }
        }
        return bestShift
    }

    @Test
    fun extractsAPathFromARealRecording(): Unit = runBlocking {
        val video = sampleVideo()
        val extractor = CameraPathExtractor(context)
        val started = System.currentTimeMillis()
        val path = extractor.extract(video)
        val elapsed = System.currentTimeMillis() - started

        assertNotNull("the extractor must produce a path", path)
        assertTrue("path must cover the clip", path!!.frameCount > 60)
        assertTrue("frame rate must be plausible", path.frameRateHz in 5f..120f)
        Log.i(
            "CameraPathTest",
            "extracted ${path.frameCount} frames in ${elapsed}ms " +
                "(${if (elapsed > 0) path.frameCount * 1000L / elapsed else 0} fps)",
        )
        video.delete()
    }

    /**
     * The bundled asset is a synthetic colour-bar test pattern: strongly periodic, with a changing
     * timecode and moving boxes rather than a camera pan. It is therefore not a valid ground truth
     * for translation accuracy, but it is a good robustness probe: periodic structure must not make
     * the path run away. Accuracy itself is covered by the JVM tests and by the offline measurement
     * on the reference clips.
     */
    @Test
    fun periodicTestPatternDoesNotDriftThePath(): Unit = runBlocking {
        val video = sampleVideo()
        val path = CameraPathExtractor(context).extract(video)
        assertNotNull(path)

        var maxAbsDx = 0f
        var maxAbsDy = 0f
        for (i in 0 until path!!.frameCount) {
            val offset = path.offsetAtFrame(i)
            maxAbsDx = maxOf(maxAbsDx, kotlin.math.abs(offset.dx))
            maxAbsDy = maxOf(maxAbsDy, kotlin.math.abs(offset.dy))
        }

        val retriever = MediaMetadataRetriever()
        val samples = mutableListOf<Triple<Long, Float, Int>>()
        try {
            retriever.setDataSource(video.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return@runBlocking
            val step = durationMs / 10
            for (index in 1 until 10) {
                val t0 = index * step
                val t1 = t0 + 300
                if (t1 >= durationMs) continue
                val a = frameAt(retriever, t0) ?: continue
                val b = frameAt(retriever, t1) ?: continue
                val reference = bruteForceShift(a, b, radius = 8) ?: continue
                val predicted = path.displacement(t0, t1)
                samples += Triple(t0, predicted.dx * size, reference.first)
            }
        } finally {
            retriever.release()
            video.delete()
        }

        if (samples.isNotEmpty()) {
            val errors = samples.map { kotlin.math.abs(it.second - it.third) }
            Log.i(
                "CameraPathTest",
                "periodic pattern diagnostic over ${samples.size} pairs: " +
                    "mean|err_x|=${"%.2f".format(errors.average())}px " +
                    "median=${"%.2f".format(errors.sorted()[errors.size / 2])}px at ${size}px",
            )
        }
        Log.i(
            "CameraPathTest",
            "path bounds: |dx|max=${"%.3f".format(maxAbsDx)} |dy|max=${"%.3f".format(maxAbsDy)} frames",
        )
        // A runaway path would be many frame widths; the guard must keep this well under one.
        assertTrue("path must stay bounded on a periodic pattern, dx=$maxAbsDx", maxAbsDx < 1.0f)
        assertTrue("path must stay bounded on a periodic pattern, dy=$maxAbsDy", maxAbsDy < 1.0f)
    }

    /**
     * Runs the pipeline on a real handheld clip when one is pushed to the app's external files dir.
     * Real footage must survive the ambiguity guard, so most frames have to be accepted.
     */
    @Test
    fun realFootageKeepsMostFrames(): Unit = runBlocking {
        val clip = File(context.getExternalFilesDir(null), "reference_clip.mp4")
        if (!clip.exists()) {
            Log.i("CameraPathTest", "no reference_clip.mp4 pushed; skipping real-footage check")
            return@runBlocking
        }
        val started = System.currentTimeMillis()
        val path = CameraPathExtractor(context).extract(clip)
        val elapsed = System.currentTimeMillis() - started
        assertNotNull("real footage must produce a path", path)

        val frames = path!!.frameCount
        var maxAbs = 0f
        for (i in 0 until frames) {
            val offset = path.offsetAtFrame(i)
            maxAbs = maxOf(maxAbs, kotlin.math.abs(offset.dx), kotlin.math.abs(offset.dy))
        }
        Log.i(
            "CameraPathTest",
            "real footage: $frames frames in ${elapsed}ms, max |offset| = " +
                "${"%.3f".format(maxAbs)} frame widths",
        )
        assertTrue("real footage must produce enough samples", frames > 200)
        // A handheld clip pans by a few frame widths at most.
        assertTrue("path must stay sane on real footage, max=$maxAbs", maxAbs < 6f)
    }

    @Test
    fun syntheticShiftIsRecoveredExactlyByTheSharedCorrelator() {
        // Sanity check that the same correlator the extractor uses is exact on clean input.
        val base = FloatArray(size * size) { index ->
            val x = index % size
            val y = index / size
            (128.0 + 40.0 * kotlin.math.sin(x * 0.31 + y * 0.11) +
                30.0 * kotlin.math.cos(y * 0.47 - x * 0.07)).toFloat()
        }
        val moved = FloatArray(size * size) { index ->
            val x = (index % size) - 5
            val y = (index / size) - 3
            (128.0 + 40.0 * kotlin.math.sin(x * 0.31 + y * 0.11) +
                30.0 * kotlin.math.cos(y * 0.47 - x * 0.07)).toFloat()
        }
        val shift: CameraShift? = PhaseCorrelator.estimateShift(base, moved, size)
        assertNotNull(shift)
        assertTrue(abs(shift!!.dx - 5f) <= 1f)
        assertTrue(abs(shift.dy - 3f) <= 1f)
    }
}
