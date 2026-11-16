package com.abufaisal.nutday.stickers

import android.content.Context
import android.graphics.Path
import android.graphics.PathMeasure
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

@Singleton
class ImportedStickerRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val loader = SvgStickerLoader()
    private val artworkCache = ConcurrentHashMap<String, SvgArtwork>()
    private val importMutex = Mutex()
    private val artworkMutex = Mutex()

    private val _pack = MutableStateFlow<ImportedPack?>(null)
    val pack: StateFlow<ImportedPack?> = _pack.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _artworkVersion = MutableStateFlow(0)
    val artworkVersion: StateFlow<Int> = _artworkVersion.asStateFlow()

    private val packDir: File get() = File(context.filesDir, "stickers")
    private val cacheDir: File get() = File(context.cacheDir, "sticker_paths").apply { mkdirs() }
    private val importDir: File get() = File(context.filesDir, "stickers_import")

    fun sticker(id: String): ImportedSticker? = _pack.value?.stickers?.firstOrNull { it.id == id }

    fun stickers(): List<ImportedSticker> = _pack.value?.stickers.orEmpty()

    fun cachedArtwork(id: String): SvgArtwork? = artworkCache[id]

    fun clearArtworkCache() {
        artworkCache.clear()
    }

    suspend fun load(): ImportedPack? = withContext(Dispatchers.IO) {
        val manifestFile = File(packDir, "manifest.json")
        if (!manifestFile.exists()) {
            _pack.value = null
            return@withContext null
        }
        try {
            val manifest = json.decodeFromString<StickerPackManifest>(manifestFile.readText())
            val stickers = manifest.stickers.mapNotNull { sticker ->
                val svg = File(packDir, sticker.svg)
                if (!svg.exists()) return@mapNotNull null
                val thumb = File(packDir, sticker.thumb).takeIf { it.exists() }
                ImportedSticker(sticker, svg, thumb)
            }
            val imported = ImportedPack(manifest, stickers, packDir)
            _pack.value = imported
            _lastError.value = null
            Log.i(TAG, "Loaded ${stickers.size} imported stickers from ${packDir.absolutePath}")
            imported
        } catch (throwable: Throwable) {
            _lastError.value = throwable.message ?: "Could not load sticker pack"
            _pack.value = null
            Log.e(TAG, "Failed to load sticker manifest", throwable)
            null
        }
    }

    suspend fun ensureArtwork(id: String): SvgArtwork? = withContext(Dispatchers.IO) {
        artworkCache[id]?.let { return@withContext it }
        artworkMutex.withLock {
            artworkCache[id]?.let { return@withLock it }
            val sticker = sticker(id) ?: return@withLock null
            val cached = readDiskCache(sticker)
            if (cached != null) {
                artworkCache[id] = cached
                _artworkVersion.value++
                return@withLock cached
            }
            try {
                val artwork = loader.load(id, sticker.svgFile, sticker.data)
                artworkCache[id] = artwork
                writeDiskCache(artwork)
                _artworkVersion.value++
                artwork
            } catch (throwable: Throwable) {
                Log.e(TAG, "Could not parse sticker $id", throwable)
                null
            }
        }
    }

    suspend fun preload(ids: Collection<String>) = withContext(Dispatchers.IO) {
        ids.filter { it.startsWith(PREFIX) }
            .map { it.removePrefix(PREFIX) }
            .distinct()
            .forEach { ensureArtwork(it) }
    }

    suspend fun importFromInbox(): Boolean = withContext(Dispatchers.IO) {
        importMutex.withLock {
            val inboxes = listOfNotNull(
                File(context.filesDir, "stickers_inbox"),
                context.getExternalFilesDir(null)?.let { File(it, "stickers_inbox") },
            )
            val source = inboxes.firstOrNull { dir ->
                dir.exists() && dir.walkTopDown().any { it.isFile && it.name == "manifest.json" }
            } ?: return@withLock false
            try {
                installFromDirectory(source)
                inboxes.forEach { it.deleteRecursively() }
                true
            } catch (throwable: Throwable) {
                _lastError.value = throwable.message ?: "Import failed"
                Log.e(TAG, "Inbox import failed", throwable)
                false
            }
        }
    }

    suspend fun importZip(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        importMutex.withLock {
            try {
                importDir.deleteRecursively()
                importDir.mkdirs()
                context.contentResolver.openInputStream(uri).use { input ->
                    requireNotNull(input) { "Could not open ZIP" }
                    ZipInputStream(input.buffered()).use { zip ->
                        var entry = zip.nextEntry
                        var total = 0L
                        while (entry != null) {
                            val name = entry.name.replace('\\', '/')
                            if (name.startsWith("/") || name.split('/').any { it == ".." }) {
                                throw IllegalArgumentException("Unsafe ZIP entry: $name")
                            }
                            val target = File(importDir, name)
                            if (!target.canonicalPath.startsWith(importDir.canonicalPath + File.separator)) {
                                throw IllegalArgumentException("Unsafe ZIP entry: $name")
                            }
                            if (entry.isDirectory) {
                                target.mkdirs()
                            } else {
                                target.parentFile?.mkdirs()
                                target.outputStream().use { output ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    while (true) {
                                        val read = zip.read(buffer)
                                        if (read <= 0) break
                                        total += read
                                        if (total > MAX_IMPORT_BYTES) {
                                            throw IllegalArgumentException("Sticker pack is too large")
                                        }
                                        output.write(buffer, 0, read)
                                    }
                                }
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                }
                installFromDirectory(importDir)
                true
            } catch (throwable: Throwable) {
                _lastError.value = throwable.message ?: "ZIP import failed"
                Log.e(TAG, "ZIP import failed", throwable)
                false
            }
        }
    }

    suspend fun importFolder(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        importMutex.withLock {
            try {
                val root = DocumentFile.fromTreeUri(context, uri)
                    ?: throw IllegalArgumentException("Folder is not accessible")
                importDir.deleteRecursively()
                importDir.mkdirs()
                copyDocumentTree(root, importDir)
                installFromDirectory(importDir)
                true
            } catch (throwable: Throwable) {
                _lastError.value = throwable.message ?: "Folder import failed"
                Log.e(TAG, "Folder import failed", throwable)
                false
            }
        }
    }

    private suspend fun installFromDirectory(source: File) {
        val root = findPackRoot(source) ?: throw IllegalArgumentException("manifest.json not found")
        val manifestFile = File(root, "manifest.json")
        val manifest = json.decodeFromString<StickerPackManifest>(manifestFile.readText())
        if (manifest.stickers.isEmpty()) throw IllegalArgumentException("Sticker pack is empty")
        val staging = File(context.filesDir, "stickers_staging")
        staging.deleteRecursively()
        staging.mkdirs()
        root.copyRecursively(staging, overwrite = true)
        packDir.deleteRecursively()
        if (!staging.renameTo(packDir)) {
            staging.copyRecursively(packDir, overwrite = true)
            staging.deleteRecursively()
        }
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()
        artworkCache.clear()
        load()
    }

    private fun findPackRoot(directory: File): File? {
        if (File(directory, "manifest.json").isFile) return directory
        val nested = directory.listFiles()?.filter { it.isDirectory }.orEmpty()
        for (child in nested) {
            if (File(child, "manifest.json").isFile) return child
        }
        return directory.walkTopDown()
            .firstOrNull { it.isFile && it.name == "manifest.json" }
            ?.parentFile
    }

    private fun copyDocumentTree(source: DocumentFile, destination: File) {
        var totalBytes = 0L
        var totalFiles = 0

        fun copyDir(dir: DocumentFile, dest: File, depth: Int) {
            if (depth > MAX_IMPORT_DEPTH) throw IllegalArgumentException("Sticker pack folder is too deep")
            if (!dir.isDirectory) return
            dest.mkdirs()
            dir.listFiles().forEach { child ->
                val name = child.name ?: return@forEach
                if (name.contains('/') || name == "..") return@forEach
                val target = File(dest, name)
                if (child.isDirectory) {
                    copyDir(child, target, depth + 1)
                } else if (isPackFile(name)) {
                    totalFiles++
                    if (totalFiles > MAX_IMPORT_FILES) {
                        throw IllegalArgumentException("Sticker pack has too many files")
                    }
                    context.contentResolver.openInputStream(child.uri)?.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                totalBytes += read
                                if (totalBytes > MAX_IMPORT_BYTES) {
                                    throw IllegalArgumentException("Sticker pack is too large")
                                }
                                output.write(buffer, 0, read)
                            }
                        }
                    }
                }
            }
        }

        copyDir(source, destination, 0)
    }

    private fun isPackFile(name: String): Boolean {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return false
        return name.substring(dot + 1).lowercase() in PACK_FILE_EXTENSIONS
    }

    private fun cacheFile(id: String): File = File(cacheDir, "$id.bin")

    private fun readDiskCache(sticker: ImportedSticker): SvgArtwork? {
        val file = cacheFile(sticker.id)
        if (!file.exists()) return null
        return try {
            DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
                if (input.readInt() != SvgStickerLoader.CACHE_VERSION) return null
                val kind = StickerKind.values()[input.readInt()]
                val revealMode = RevealMode.values()[input.readInt()]
                val tintable = input.readBoolean()
                val drawMs = input.readLong()
                val maskWidth = input.readFloat()
                val totalLength = input.readFloat()
                val revealLength = input.readFloat()
                val bounds = android.graphics.RectF(
                    input.readFloat(),
                    input.readFloat(),
                    input.readFloat(),
                    input.readFloat(),
                )
                val shapeCount = input.readInt()
                val shapes = ArrayList<SvgShape>(shapeCount)
                repeat(shapeCount) {
                    val fill = input.readInt().takeIf { it != -1 }
                    val stroke = input.readInt().takeIf { it != -1 }
                    val strokeWidth = input.readFloat()
                    val fillType = Path.FillType.values()[input.readInt()]
                    val length = input.readFloat()
                    val contours = readContours(input)
                    if (contours.isEmpty()) return null
                    val path = Path(contours[0]).apply { this.fillType = fillType }
                    for (index in 1 until contours.size) path.addPath(contours[index])
                    path.fillType = fillType
                    shapes += SvgShape(path, fill, stroke, strokeWidth, fillType, length)
                }
                val revealCount = input.readInt()
                val reveal = ArrayList<Path>(revealCount)
                repeat(revealCount) {
                    val contours = readContours(input)
                    reveal += contours
                }
                SvgArtwork(
                    id = sticker.id,
                    shapes = shapes,
                    revealContours = reveal,
                    revealLength = revealLength,
                    bounds = bounds,
                    kind = kind,
                    tintable = tintable,
                    recommendedDrawMs = drawMs,
                    revealMode = revealMode,
                    maskStrokeWidth = maskWidth,
                    totalLength = totalLength,
                    version = SvgStickerLoader.CACHE_VERSION,
                )
            }
        } catch (throwable: Throwable) {
            Log.w(TAG, "Discarding corrupt path cache for ${sticker.id}", throwable)
            file.delete()
            null
        }
    }

    private fun writeDiskCache(artwork: SvgArtwork) {
        try {
            DataOutputStream(BufferedOutputStream(cacheFile(artwork.id).outputStream())).use { output ->
                output.writeInt(SvgStickerLoader.CACHE_VERSION)
                output.writeInt(artwork.kind.ordinal)
                output.writeInt(artwork.revealMode.ordinal)
                output.writeBoolean(artwork.tintable)
                output.writeLong(artwork.recommendedDrawMs)
                output.writeFloat(artwork.maskStrokeWidth)
                output.writeFloat(artwork.totalLength)
                output.writeFloat(artwork.revealLength)
                output.writeFloat(artwork.bounds.left)
                output.writeFloat(artwork.bounds.top)
                output.writeFloat(artwork.bounds.right)
                output.writeFloat(artwork.bounds.bottom)
                output.writeInt(artwork.shapes.size)
                artwork.shapes.forEach { shape ->
                    output.writeInt(shape.fillColor ?: -1)
                    output.writeInt(shape.strokeColor ?: -1)
                    output.writeFloat(shape.strokeWidth)
                    output.writeInt(shape.fillType.ordinal)
                    output.writeFloat(shape.length)
                    writeContours(output, shape.path)
                }
                output.writeInt(artwork.revealContours.size)
                artwork.revealContours.forEach { writeContours(output, it) }
            }
        } catch (throwable: Throwable) {
            Log.w(TAG, "Could not write path cache for ${artwork.id}", throwable)
        }
    }

    private fun writeContours(output: DataOutputStream, path: Path) {
        val measure = PathMeasure(path, false)
        val contours = mutableListOf<FloatArray>()
        do {
            val length = measure.length
            if (length > 0.1f) {
                val samples = (length / 1.25f).toInt().coerceIn(2, 4096)
                val points = FloatArray((samples + 1) * 2)
                val position = FloatArray(2)
                for (i in 0..samples) {
                    measure.getPosTan(length * i / samples, position, null)
                    points[i * 2] = position[0]
                    points[i * 2 + 1] = position[1]
                }
                contours += points
            }
        } while (measure.nextContour())
        output.writeInt(contours.size)
        for (contour in contours) {
            output.writeInt(contour.size / 2)
            for (value in contour) output.writeFloat(value)
        }
    }

    private fun readContours(input: DataInputStream): List<Path> {
        val count = input.readInt()
        val result = ArrayList<Path>(count)
        repeat(count) {
            val points = input.readInt()
            if (points < 2 || points > 8192) throw IllegalStateException("bad path cache")
            val path = Path()
            for (i in 0 until points) {
                val x = input.readFloat()
                val y = input.readFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            result += path
        }
        return result
    }

    companion object {
        const val PREFIX = "imp:"
        private const val TAG = "ImportedStickers"
        private const val MAX_IMPORT_BYTES = 200L * 1024L * 1024L
        private const val MAX_IMPORT_FILES = 5_000
        private const val MAX_IMPORT_DEPTH = 32
        private val PACK_FILE_EXTENSIONS = setOf("svg", "json", "png", "jpg", "jpeg", "webp", "gif", "bmp")
    }
}
