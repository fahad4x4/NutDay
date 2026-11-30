package com.abufaisal.nutday.stickers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class PackSticker(
    val id: String,
    val name: String,
    val category: String,
    val tags: List<String> = emptyList(),
    @SerialName("class") val stickerClass: String,
    val tintable: Boolean = false,
    @SerialName("source_file_id") val sourceFileId: String = "",
    @SerialName("source_index") val sourceIndex: Int = 0,
    val bbox: List<Float> = emptyList(),
    @SerialName("path_count") val pathCount: Int = 0,
    @SerialName("total_length") val totalLength: Float = 0f,
    @SerialName("recommended_draw_ms") val recommendedDrawMs: Long = 700,
    @SerialName("reveal_mode") val revealMode: String = "none",
    @SerialName("mask_stroke_width") val maskStrokeWidth: Float = 0f,
    val svg: String = "",
    val thumb: String = "",
    /** Flipbook frames, relative to the pack root. Empty for a vector sticker. */
    val frames: List<String> = emptyList(),
    /** Playback rate of [frames]. */
    val fps: Int = 12,
    /** False plays the sequence once and holds the last frame. */
    val loop: Boolean = true,
    /** Render size multiplier baked into the source artwork. */
    val scale: Float = 1f,
) {
    val isFlipbook: Boolean get() = frames.isNotEmpty()
}

@Serializable
data class PackSource(
    @SerialName("source_file_id") val sourceFileId: String,
    @SerialName("source_file") val sourceFile: String = "",
    val sha256: String = "",
    @SerialName("sticker_count") val stickerCount: Int = 0,
    @SerialName("unique_sticker_count") val uniqueStickerCount: Int = 0,
)

@Serializable
data class StickerPackManifest(
    @SerialName("pack_version") val packVersion: Int = 1,
    val name: String = "",
    @SerialName("coordinate_size") val coordinateSize: Int = 512,
    val sources: List<PackSource> = emptyList(),
    @SerialName("total_stickers") val totalStickers: Int = 0,
    val stickers: List<PackSticker> = emptyList(),
)

data class ImportedSticker(
    val data: PackSticker,
    val svgFile: File?,
    val thumbFile: File?,
    val frameFiles: List<File> = emptyList(),
) {
    val id: String get() = data.id
    val name: String get() = data.name
    val category: String get() = data.category
    val tags: List<String> get() = data.tags
    val tintable: Boolean get() = data.tintable && !data.isFlipbook
}

data class ImportedPack(
    val manifest: StickerPackManifest,
    val stickers: List<ImportedSticker>,
    val folder: File,
)
