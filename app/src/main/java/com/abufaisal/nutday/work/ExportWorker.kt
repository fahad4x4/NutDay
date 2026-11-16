package com.abufaisal.nutday.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.abufaisal.nutday.MainActivity
import com.abufaisal.nutday.R
import com.abufaisal.nutday.data.project.ProjectRepository
import com.abufaisal.nutday.data.storage.ProjectStorage
import com.abufaisal.nutday.domain.model.VideoQuality
import com.abufaisal.nutday.media.ExportProgress
import com.abufaisal.nutday.media.ExportRequest
import com.abufaisal.nutday.media.VideoExporter
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException

/**
 * Export runs in WorkManager with a media-processing foreground notification, so navigating away
 * or leaving the app does not cancel a nearly-finished render.
 */
@HiltWorker
class ExportWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val repository: ProjectRepository,
    private val storage: ProjectStorage,
    private val exporter: VideoExporter,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val projectId = inputData.getLong(KEY_PROJECT_ID, -1L)
        if (projectId <= 0) return Result.failure(errorData("missing project"))
        val project = repository.getProject(projectId)
            ?: return Result.failure(errorData("project not found"))
        val quality = runCatching {
            VideoQuality.valueOf(inputData.getString(KEY_QUALITY) ?: VideoQuality.P720.name)
        }.getOrDefault(VideoQuality.P720)
        if (!storage.hasRoomForExport(quality)) {
            return Result.failure(
                workDataOf(KEY_ERROR to "space", KEY_ERROR_RES to R.string.export_not_enough_space),
            )
        }
        val output = storage.newExportFile()
        return try {
            setForeground(createForegroundInfo(0))
            val outcome = exporter.export(
                ExportRequest(
                    project = project,
                    quality = quality,
                    keepAudio = inputData.getBoolean(KEY_KEEP_AUDIO, true),
                    outputPath = output.absolutePath,
                    watermarkEnabled = inputData.getBoolean(KEY_WATERMARK, true),
                ),
            ) { progress ->
                if (progress is ExportProgress.Rendering) {
                    setProgressAsync(workDataOf(KEY_PROGRESS to progress.percent))
                } else {
                    setProgressAsync(workDataOf(KEY_PROGRESS to 100))
                }
            }
            repository.recordExport(
                projectId = projectId,
                filePath = outcome.outputPath,
                durationMs = outcome.durationMs,
                width = outcome.width,
                height = outcome.height,
                fileSizeBytes = outcome.fileSizeBytes,
            )
            setProgressAsync(workDataOf(KEY_PROGRESS to 100))
            Result.success(
                workDataOf(
                    KEY_OUTPUT_PATH to outcome.outputPath,
                    KEY_DURATION to outcome.durationMs,
                    KEY_WIDTH to outcome.width,
                    KEY_HEIGHT to outcome.height,
                ),
            )
        } catch (cancellation: CancellationException) {
            output.delete()
            throw cancellation
        } catch (throwable: Throwable) {
            output.delete()
            Result.failure(
                workDataOf(
                    KEY_ERROR to (throwable.message ?: "export failed"),
                    KEY_ERROR_RES to R.string.export_failed_body,
                ),
            )
        }
    }

    private fun createForegroundInfo(progress: Int): ForegroundInfo {
        ensureChannel()
        val intent = Intent(applicationContext, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            applicationContext,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(R.string.export_notification_title))
            .setContentText(
                if (progress >= 100) {
                    applicationContext.getString(R.string.export_notification_done)
                } else {
                    applicationContext.getString(R.string.export_notification_text)
                },
            )
            .setContentIntent(pending)
            .setOngoing(progress < 100)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        // FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING is API 35+. On API 34 the manifest-declared
        // type (mediaProcessing) applies instead; verify FGS behavior on an Android 14 device.
        return if (Build.VERSION.SDK_INT >= 35) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.export_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = applicationContext.getString(R.string.export_notification_text)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun errorData(message: String): Data = workDataOf(
        KEY_ERROR to message,
        KEY_ERROR_RES to R.string.export_failed_body,
    )

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_QUALITY = "quality"
        const val KEY_KEEP_AUDIO = "keep_audio"
        const val KEY_WATERMARK = "watermark"
        const val KEY_PROGRESS = "progress"
        const val KEY_OUTPUT_PATH = "output_path"
        const val KEY_DURATION = "duration"
        const val KEY_WIDTH = "width"
        const val KEY_HEIGHT = "height"
        const val KEY_ERROR = "error"
        const val KEY_ERROR_RES = "error_res"
        private const val CHANNEL_ID = "nutday_exports"
        private const val NOTIFICATION_ID = 4102

        fun uniqueName(projectId: Long): String = "export_$projectId"

        fun enqueue(
            context: Context,
            projectId: Long,
            quality: VideoQuality,
            keepAudio: Boolean,
            watermark: Boolean,
        ) {
            val request = androidx.work.OneTimeWorkRequestBuilder<ExportWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_QUALITY to quality.name,
                        KEY_KEEP_AUDIO to keepAudio,
                        KEY_WATERMARK to watermark,
                    ),
                )
                .addTag("export")
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(uniqueName(projectId), androidx.work.ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context, projectId: Long) {
            WorkManager.getInstance(context).cancelUniqueWork(uniqueName(projectId))
        }
    }
}
