package com.abufaisal.nutday.domain.model

import kotlinx.serialization.Serializable

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class VideoQuality(val sizePx: Int, val label: String) {
    P720(720, "720p"),
    P1080(1080, "1080p"),
}

enum class OverlayType { LABEL, STICKER }

enum class LabelStyle { SOLID, STACKED, SIGNPOST }

enum class LabelFont { LATIN, ARABIC, SCRIPT }

enum class LabelColor { YELLOW, WHITE, INK }

@Serializable
data class LabelData(
    val text: String = "today",
    val style: LabelStyle = LabelStyle.SOLID,
    val font: LabelFont = LabelFont.LATIN,
    val color: LabelColor = LabelColor.YELLOW,
    val fontSize: Float = 1f,
)

@Serializable
data class Overlay(
    val id: String,
    val type: OverlayType,
    val shotIndex: Int,
    /** Center of the overlay, normalized to the square canvas (0..1). */
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f,
    val label: LabelData? = null,
    val stickerId: String? = null,
    /** ARGB tint for imported monochrome stickers; null uses the artwork's own colors. */
    val tintArgb: Int? = null,
)

@Serializable
enum class ProjectStatus { DRAFT, EXPORTED }

@Serializable
data class Project(
    val id: Long = 0L,
    val title: String = "",
    val createdAt: Long,
    val updatedAt: Long,
    val videoPath: String,
    val videoDurationMs: Long,
    val markersMs: List<Long>,
    val thumbnailPath: String? = null,
    val overlays: List<Overlay> = emptyList(),
    val status: ProjectStatus = ProjectStatus.DRAFT,
    val lastExportPath: String? = null,
) {
    val shotCount: Int get() = markersMs.size.coerceAtMost(TOTAL_SHOTS)
}

const val TOTAL_SHOTS = 3
