package com.abufaisal.nutday.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val videoPath: String,
    val videoDurationMs: Long,
    val markersCsv: String,
    val overlaysJson: String,
    val thumbnailPath: String?,
    val status: String,
    val lastExportPath: String?,
    /** Serialized camera path; null when the clip has not been analyzed yet. */
    val cameraPathBlob: ByteArray? = null,
)

@Entity(
    tableName = "exports",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("projectId")],
)
data class ExportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val projectId: Long,
    val filePath: String,
    val createdAt: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
)
