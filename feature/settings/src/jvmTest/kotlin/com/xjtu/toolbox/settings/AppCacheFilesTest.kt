package com.xjtu.toolbox.settings

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AppCacheFilesTest {
    @Test fun cleanupNeverFollowsLinksOrTouchesUpdatesAndSharedFiles() = runBlocking<Unit> {
        val temp = Files.createTempDirectory("cache-contract").toFile()
        try {
            val root = temp.resolve("cache").apply { mkdir() }
            val outside = temp.resolve("downloads").apply { mkdir() }
            val saved = outside.resolve("book.pdf").apply { writeText("original") }
            val updates = root.resolve("updates").apply { mkdir() }.resolve("app.apk").apply { writeText("keep") }
            val plans = root.resolve("library_plan").apply { mkdir() }
            val pages = root.resolve("textbook-pages").apply { mkdir() }
            val page = pages.resolve("book").apply { mkdir() }.resolve("page.jpg").apply { writeText("1234") }
            val rendering = pages.resolve("pdf-page-one.jpg").apply { writeText("open") }
            val transfer = root.resolve("share-ics-active").apply { mkdir() }.resolve("tmp").apply { writeText("123") }
            val image = plans.resolve("map.png").apply { writeText("567") }
            val dirLink = plans.resolve("link")
            val fileLink = plans.resolve("alias")
            Files.createSymbolicLink(dirLink.toPath(), outside.toPath())
            Files.createSymbolicLink(fileLink.toPath(), updates.toPath())
            val export = root.resolve("exports").apply { mkdir() }.resolve("file.ics").apply { writeText("ics") }
            val apk = root.resolve("plugin_import_a.zip").apply { writeText("zip") }
            val other = pages.resolve("other").apply { mkdir() }.resolve("image").apply { writeText("book") }
            val allowed = setOf("library_plan", "textbook-pages")
            val predicate: (List<String>) -> Boolean = { it.last() != "other" && !it.last().startsWith("pdf-page-") }
            assertEquals(7L, visitAppCache(root.path, false, allowed, predicate))
            assertTrue(image.exists() && page.exists())
            assertEquals(7L, visitAppCache(root.path, true, allowed, predicate))
            assertEquals(0L, visitAppCache(root.path, false, allowed, predicate))
            assertTrue(rendering.exists() && transfer.exists())
            assertTrue(other.exists())
            assertEquals(11L, visitAppCache(root.path, true))
            assertTrue(export.exists() && apk.exists())
            assertEquals("original", saved.readText())
            assertEquals("keep", updates.readText())
            assertTrue(Files.isSymbolicLink(fileLink.toPath()) && Files.isSymbolicLink(dirLink.toPath()))
        } finally {
            Files.walk(temp.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
        }
    }

    @Test fun accountPartitionsAreFilteredBeforeTraversal() = runBlocking<Unit> {
        val root = Files.createTempDirectory("cache-owner").toFile()
        try {
            val a = root.resolve("pages/online/a").apply { mkdirs() }.resolve("1").apply { writeText("a") }
            val b = root.resolve("pages/online/b").apply { mkdirs() }.resolve("1").apply { writeText("bb") }
            val filter = cacheOwnerFilter(listOf("pages", "online"), "a")
            assertEquals(1L, visitAppCache(root.path, true, setOf("pages"), filter))
            assertTrue(!a.exists())
            assertEquals("bb", b.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun rootDirectoryIsRejected() = runBlocking<Unit> {
        for (path in listOf("/", ".", "", "relative", "/tmp/..")) {
            assertFailsWith<IllegalArgumentException> { visitAppCache(path, clear = false) }
        }
    }
}
