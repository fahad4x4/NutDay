package com.abufaisal.nutday.stickers

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StickerImportInstrumentedTest {
    @Test
    fun importsZipPackAndParsesArtwork() {
        runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        // Never touch the pack installed on the device: import into a scratch directory.
        val scratch = File(context.cacheDir, "pack_under_test").apply { deleteRecursively(); mkdirs() }
        val zip = File(context.cacheDir, "test_sticker_pack.zip")
        ZipOutputStream(zip.outputStream()).use { output ->
            output.putNextEntry(ZipEntry("manifest.json"))
            output.write(
                """
                {"pack_version":1,"name":"Test pack","coordinate_size":512,"total_stickers":1,
                 "stickers":[{"id":"test_star","name":"Test star","category":"decor",
                 "tags":["star","test"],"class":"stroke","tintable":true,
                 "source_file_id":"test","source_index":1,"bbox":[0,0,512,512],
                 "path_count":1,"total_length":100,"recommended_draw_ms":600,
                 "reveal_mode":"none","mask_stroke_width":0,
                 "svg":"decor/test_star.svg","thumb":"previews/thumbs/test_star.png"}]}
                """.trimIndent().toByteArray(),
            )
            output.closeEntry()
            output.putNextEntry(ZipEntry("decor/test_star.svg"))
            output.write(
                """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
                  <path d="M256,30 L320,190 L490,190 L350,295 L400,460 L256,360 L112,460 L162,295 L22,190 L192,190 Z"
                        fill="none" stroke="#000000" stroke-width="14"/>
                </svg>
                """.trimIndent().toByteArray(),
            )
            output.closeEntry()
        }
        val repository = ImportedStickerRepository(context)
        repository.packDirOverride = scratch
        val imported = repository.importZip(Uri.fromFile(zip))
        assertTrue(imported)
        assertEquals(1, repository.stickers().size)
        val artwork = repository.ensureArtwork("test_star")
        assertNotNull(artwork)
        assertTrue(artwork!!.shapes.isNotEmpty())
        // Force a disk-cache read on the next access.
        repository.clearArtworkCache()
        val cached = repository.ensureArtwork("test_star")
        assertNotNull(cached)
        assertTrue(cached!!.shapes.isNotEmpty())
            zip.delete()
            scratch.deleteRecursively()
            Unit
        }
    }
}
