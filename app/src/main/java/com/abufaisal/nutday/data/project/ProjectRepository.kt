package com.abufaisal.nutday.data.project

import com.abufaisal.nutday.data.db.ExportDao
import com.abufaisal.nutday.data.db.ExportEntity
import com.abufaisal.nutday.data.db.ProjectDao
import com.abufaisal.nutday.data.db.ProjectEntity
import com.abufaisal.nutday.data.storage.ProjectStorage
import com.abufaisal.nutday.domain.model.Overlay
import com.abufaisal.nutday.domain.model.Project
import com.abufaisal.nutday.domain.model.ProjectStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

data class ExportRecord(
    val id: Long,
    val projectId: Long,
    val filePath: String,
    val createdAt: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
)

@Singleton
class ProjectRepository @Inject constructor(
    private val projectDao: ProjectDao,
    private val exportDao: ExportDao,
    private val storage: ProjectStorage,
) : OverlaySaver {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "kind"
    }

    val projects: Flow<List<Project>> = projectDao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    val exports: Flow<List<ExportRecord>> = exportDao.observeAll().map { entities ->
        entities.map { it.toRecord() }
    }

    fun observeProject(id: Long): Flow<Project?> = projectDao.observeById(id).map { it?.toDomain() }

    suspend fun getProject(id: Long): Project? = projectDao.getById(id)?.toDomain()

    suspend fun createProject(
        videoFile: File,
        durationMs: Long,
        markersMs: List<Long>,
    ): Long {
        val now = System.currentTimeMillis()
        val thumbnail = storage.thumbnailFileFor(videoFile)
        storage.createThumbnail(videoFile, thumbnail)
        val entity = ProjectEntity(
            title = "NutDay",
            createdAt = now,
            updatedAt = now,
            videoPath = videoFile.absolutePath,
            videoDurationMs = durationMs,
            markersCsv = markersMs.joinToString(","),
            overlaysJson = "[]",
            thumbnailPath = thumbnail.takeIf { it.exists() }?.absolutePath,
            status = ProjectStatus.DRAFT.name,
            lastExportPath = null,
        )
        return projectDao.insert(entity)
    }

    /** Stores the measured camera path for a project; safe to call again after a re-analysis. */
    suspend fun saveCameraPath(id: Long, path: com.abufaisal.nutday.domain.motion.CameraPath) {
        val entity = projectDao.getById(id) ?: return
        projectDao.update(entity.copy(cameraPathBlob = path.toByteArray()))
    }

    suspend fun clearCameraPath(id: Long) {
        val entity = projectDao.getById(id) ?: return
        projectDao.update(entity.copy(cameraPathBlob = null))
    }

    override suspend fun saveOverlays(id: Long, overlays: List<Overlay>): Boolean {
        val entity = projectDao.getById(id) ?: return false
        projectDao.update(
            entity.copy(
                overlaysJson = json.encodeToString(overlays),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return true
    }

    suspend fun saveOverlaysAndStatus(        id: Long,
        overlays: List<Overlay>,
        status: ProjectStatus,
        lastExportPath: String? = null,
    ): Boolean {
        val entity = projectDao.getById(id) ?: return false
        projectDao.update(
            entity.copy(
                overlaysJson = json.encodeToString(overlays),
                updatedAt = System.currentTimeMillis(),
                status = status.name,
                lastExportPath = lastExportPath ?: entity.lastExportPath,
            ),
        )
        return true
    }

    suspend fun recordExport(
        projectId: Long,
        filePath: String,
        durationMs: Long,
        width: Int,
        height: Int,
        fileSizeBytes: Long,
    ) {
        exportDao.insert(
            ExportEntity(
                projectId = projectId,
                filePath = filePath,
                createdAt = System.currentTimeMillis(),
                durationMs = durationMs,
                width = width,
                height = height,
                fileSizeBytes = fileSizeBytes,
            ),
        )
        projectDao.getById(projectId)?.let { entity ->
            projectDao.update(
                entity.copy(
                    status = ProjectStatus.EXPORTED.name,
                    updatedAt = System.currentTimeMillis(),
                    lastExportPath = filePath,
                ),
            )
        }
        storage.enforceCacheLimit()
    }

    suspend fun deleteProject(id: Long) {
        val entity = projectDao.getById(id) ?: return
        val exportFiles = exportDao.forProject(id).map { it.filePath }
        projectDao.delete(id)
        storage.deleteFiles(
            entity.videoPath,
            entity.thumbnailPath,
            entity.lastExportPath,
            *exportFiles.toTypedArray(),
        )
    }

    suspend fun touch(id: Long) {
        val entity = projectDao.getById(id) ?: return
        projectDao.update(entity.copy(updatedAt = System.currentTimeMillis()))
    }

    private fun ProjectEntity.toDomain(): Project = Project(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = updatedAt,
        videoPath = videoPath,
        videoDurationMs = videoDurationMs,
        markersMs = markersCsv.split(',').mapNotNull { it.trim().toLongOrNull() },
        thumbnailPath = thumbnailPath,
        overlays = runCatching {
            json.decodeFromString<List<Overlay>>(overlaysJson)
        }.getOrDefault(emptyList()),
        status = runCatching { ProjectStatus.valueOf(status) }.getOrDefault(ProjectStatus.DRAFT),
        lastExportPath = lastExportPath,
        cameraPath = com.abufaisal.nutday.domain.motion.CameraPath.fromByteArray(cameraPathBlob),
    )

    private fun ExportEntity.toRecord(): ExportRecord = ExportRecord(
        id = id,
        projectId = projectId,
        filePath = filePath,
        createdAt = createdAt,
        durationMs = durationMs,
        width = width,
        height = height,
        fileSizeBytes = fileSizeBytes,
    )
}
