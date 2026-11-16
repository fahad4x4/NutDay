package com.abufaisal.nutday.media

import android.content.Context
import android.util.Log
import com.abufaisal.nutday.data.project.ProjectRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Runs camera-path analysis on an application-scoped worker.
 *
 * The work must outlive the capture screen: navigating to the editor pops the capture destination
 * and clears its ViewModel, which would cancel a `viewModelScope` job (observed as a
 * `JobCancellationException` after ~20 s of analysis).
 */
@Singleton
class CameraPathAnalyzer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val extractor: CameraPathExtractor,
    private val repository: ProjectRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Fire-and-forget: stores the path as soon as it is ready. */
    fun enqueue(projectId: Long, video: File) {
        scope.launch {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            try {
                val path = extractor.extract(video)
                if (path != null) {
                    repository.saveCameraPath(projectId, path)
                    Log.i(
                        TAG,
                        "Saved camera path for project $projectId " +
                            "(${path.frameCount} frames) in " +
                            "${android.os.SystemClock.elapsedRealtime() - startedAt} ms",
                    )
                } else {
                    Log.w(TAG, "No camera path for project $projectId")
                }
            } catch (throwable: Throwable) {
                Log.w(TAG, "Camera path analysis failed for project $projectId", throwable)
            }
        }
    }

    private companion object {
        const val TAG = "CameraPathAnalyzer"
    }
}
