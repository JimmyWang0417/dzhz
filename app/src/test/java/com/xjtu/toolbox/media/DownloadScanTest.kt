package com.xjtu.toolbox.media

import android.app.Application
import android.content.*
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore.Downloads
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, manifest = Config.NONE)
class DownloadScanTest {
    val app get() = RuntimeEnvironment.getApplication()
    class Provider(val file: File): ContentProvider() {
        var queries = 0
        var visited = 0
        val opened = mutableListOf<Int>()
        val deleted = mutableSetOf<Int>()
        val denied = mutableSetOf<Int>()
        var failNext = false
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): MatrixCursor? {
            assertEquals(Downloads.EXTERNAL_CONTENT_URI, uri)
            assertEquals("${Downloads.RELATIVE_PATH} IN (?, ?) AND ${Downloads.IS_PENDING} = 0", selection)
            assertEquals(listOf("Download/XJTUToolBox/", "Download/岱宗盒子/"), args!!.toList())
            assertEquals("${Downloads.DATE_ADDED} DESC", order)
            queries++
            if (failNext) {
                failNext = false
                return null
            }
            val cursor = object: MatrixCursor(projection) {
                override fun onMove(oldPosition: Int, newPosition: Int): Boolean {
                    visited++
                    return super.onMove(oldPosition, newPosition)
                }
            }
            for (id in 1..500) {
                if (id in deleted) continue
                val name = when (id) { 3,4 -> "duplicate.pdf"; 5,6 -> "version.pdf"; else -> "item$id.pdf" }
                val size = when(id) { 3,4 -> 100L; 7 -> 0L; else -> id * 10L }
                val path = args[id % 2]
                cursor.addRow(arrayOf<Any>(id, name, "application/pdf", 1780000000L-id, path, size))
            }
            return cursor
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val id = ContentUris.parseId(uri).toInt()
            opened += id
            if (id in deleted) throw FileNotFoundException("synthetic missing")
            if (id in denied) throw SecurityException("synthetic denied")
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = "application/pdf"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("unexpected insert")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("unexpected update")
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("unexpected delete")
        fun reset() { queries = 0; visited = 0; opened.clear() }
    }


    @Test
    fun concurrentLookupsShareOneScanButLaterLookupsReadAgain() = runBlocking {
        val provider = Provider(File(app.cacheDir, "fixture.pdf").apply { writeText("synthetic") })
        provider.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "media"; exported = true })
        ShadowContentResolver.registerProviderInternal("media", provider)
        app.getSharedPreferences("lms_downloads", Context.MODE_PRIVATE).edit().clear().commit()
        val host = AppDownloadedFilesHost(app)
        val ids = (10..29).map { id ->
            async(start = CoroutineStart.UNDISPATCHED) {
                val match = host.findDownloaded("item$id.pdf", id * 10L)
                match?.uri?.let { ContentUris.parseId(Uri.parse(it)) }
            }
        }.awaitAll()
        assertEquals((10L..29L).toList(), ids)
        assertEquals(1, provider.queries)
        assertEquals(500, provider.visited)
        assertEquals(20, provider.opened.size)
        provider.reset()
        provider.failNext = true
        val retried = listOf(50L, 60L).map { size ->
            async(start = CoroutineStart.UNDISPATCHED) { host.findDownloaded("version.pdf", size)?.size }
        }.awaitAll()
        assertEquals(listOf(50L, 60L), retried)
        assertEquals(2, provider.queries)
        assertNotNull(host.findDownloaded("item7.pdf", 123))
        provider.deleted += 10
        assertNull(host.findDownloaded("item10.pdf", 100))
        assertNotNull(host.findDownloaded("item101.pdf", 1010))
        provider.denied += 3
        assertTrue(host.findDownloaded("duplicate.pdf", 100)?.uri?.endsWith("/4") == true)
        provider.denied.clear()
        assertTrue(host.findDownloaded("duplicate.pdf", 100)?.uri?.endsWith("/3") == true)
        provider.reset()
        provider.failNext = true
        assertTrue(host.list().isNotEmpty())
        assertEquals(2, provider.queries)
    }
}
