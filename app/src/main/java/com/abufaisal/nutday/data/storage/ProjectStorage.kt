package com.abufaisal.nutday.data.storage

import android.annotation.SuppressLint
import android.content.Context
import android.os.storage.StorageManager
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import com.abufaisal.nutday.domain.timing.TimingConfig
import java.io.File
import java.util.UUID
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@SuppressLint("UseKtx")
@Singleton
class ProjectStorage @Inject constructor(@ApplicationContext private val context: Context) {
    val recordingsDir: File get() = File(context.filesDir, "recordings").apply { mkdirs() }
    val thumbnailsDir: File get() = File(context.filesDir, "thumbnails").apply { mkdirs() }
    val exportsDir: File get() = File(context.cacheDir, "exports").apply { mkdirs() }

    fun newRecordingFile(): File = File(recordingsDir, "story_${UUID.randomUUID()}.mp4")
    fun newExportFile(): File = File(exportsDir, "nutday_${System.currentTimeMillis()}.mp4")
    fun newShareFile(): File = File(context.cacheDir, "shared").apply { mkdirs() }
        .let { File(it, "nutday_${System.currentTimeMillis()}.mp4") }

    fun thumbnailFileFor(video: File): File =
        File(thumbnailsDir, "${video.nameWithoutExtension}_thumb.jpg")

    suspend fun createThumbnail(video: File, target: File = thumbnailFileFor(video)): Boolean =
        withContext(Dispatchers.IO) {
            if (!video.exists()) return@withContext false
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(video.absolutePath)
                val durationMs = retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val frameTimeUs = (durationMs / 4L).coerceAtLeast(0L) * 1_000L
                val frame = retriever.getFrameAtTime(
                    frameTimeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                ) ?: return@withContext false
                val side = minOf(frame.width, frame.height)
                val cropped = Bitmap.createBitmap(
                    frame,
                    (frame.width - side) / 2,
                    (frame.height - side) / 2,
                    side,
                    side,
                )
                val scaled = Bitmap.createScaledBitmap(cropped, THUMB_SIZE, THUMB_SIZE, true)
                target.parentFile?.mkdirs()
                target.outputStream().use { stream ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 86, stream)
                }
                if (cropped !== frame) cropped.recycle()
                if (scaled !== cropped) scaled.recycle()
                frame.recycle()
                true
            } catch (_: Exception) {
                false
            } finally {
                retriever.release()
            }
        }


    suspend fun frameAt(video: File, timeMs: Long, sizePx: Int = 256): Bitmap? =
        withContext(Dispatchers.IO) {
            if (!video.exists()) return@withContext null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(video.absolutePath)
                val frame = retriever.getFrameAtTime(
                    timeMs.coerceAtLeast(0L) * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                ) ?: return@withContext null
                val side = minOf(frame.width, frame.height)
                val cropped = Bitmap.createBitmap(
                    frame,
                    (frame.width - side) / 2,
                    (frame.height - side) / 2,
                    side,
                    side,
                )
                val scaled = Bitmap.createScaledBitmap(cropped, sizePx, sizePx, true)
                if (cropped !== frame) cropped.recycle()
                if (scaled !== cropped) cropped.recycle()
                frame.recycle()
                scaled
            } catch (_: Exception) {
                null
            } finally {
                retriever.release()
            }
        }

    suspend fun deleteFiles(vararg paths: String?) = withContext(Dispatchers.IO) {
        paths.filterNotNull().forEach { path ->
            runCatching { File(path).delete() }
        }
    }

    suspend fun enforceCacheLimit() = withContext(Dispatchers.IO) {
        val files = exportsDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return@withContext
        var total = files.sumOf { it.length() }
        if (total <= TimingConfig.CACHE_MAX_BYTES) return@withContext
        for (file in files.reversed()) {
            if (total <= TimingConfig.CACHE_MAX_BYTES) break
            total -= file.length()
            file.delete()
        }
    }

    suspend fun cacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        (exportsDir.listFiles()?.sumOf { it.length() } ?: 0L)
    }

    suspend fun clearTemporaryFiles() = withContext(Dispatchers.IO) {
        exportsDir.listFiles()?.forEach { it.delete() }
        File(context.cacheDir, "shared").listFiles()?.forEach { it.delete() }
        val referenced = context.filesDir.walkTopDown().filter { it.isFile }.map { it.absolutePath }.toSet()
        val staleThumbs = thumbnailsDir.listFiles()?.filter { it.absolutePath !in referenced }
        staleThumbs?.forEach { it.delete() }
    }

    @SuppressLint("UsableSpace")
    fun freeBytes(): Long {
        val manager = context.getSystemService(StorageManager::class.java)
        return runCatching {
            manager.getAllocatableBytes(StorageManager.UUID_DEFAULT)
        }.getOrElse { context.filesDir.usableSpace }
    }

    fun hasRoomForRecording(): Boolean = freeBytes() >= TimingConfig.MIN_FREE_STORAGE_BYTES

    fun hasRoomForExport(quality: com.abufaisal.nutday.domain.model.VideoQuality): Boolean {
        val estimate = when (quality) {
            com.abufaisal.nutday.domain.model.VideoQuality.RETRO -> 15L * 1024L * 1024L
            com.abufaisal.nutday.domain.model.VideoQuality.P720 -> 45L * 1024L * 1024L
            com.abufaisal.nutday.domain.model.VideoQuality.P1080 -> 110L * 1024L * 1024L
        }
        return freeBytes() >= max(estimate, TimingConfig.MIN_FREE_STORAGE_BYTES)
    }

    companion object {
        private const val THUMB_SIZE = 384
    }
}
