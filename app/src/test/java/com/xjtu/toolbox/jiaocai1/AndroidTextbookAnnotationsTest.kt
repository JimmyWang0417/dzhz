package com.xjtu.toolbox.jiaocai1

import androidx.compose.ui.geometry.Offset
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.plugin.PluginRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidTextbookAnnotationsTest {
    @Test
    fun persistsMarksByBookAndPageAndSavesRemoval() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val book = UUID.randomUUID().toString()
        val notes = AndroidTextbookAnnotations(context, book)
        val ink = Jiaocai1Annotation(Jiaocai1AnnotationKind.Ink, listOf(Offset(0.20004f, 0.4f), Offset(0.6f, 0.4f)))
        val note = Jiaocai1Annotation(Jiaocai1AnnotationKind.Note, listOf(Offset(0.5f, 0.5f)), "课后复习")

        notes.update("cov001") { it + ink + note }
        val reopened = AndroidTextbookAnnotations(context, book)
        assertEquals(listOf(ink.id, note.id), reopened.load("cov001").map { it.id })
        assertTrue(reopened.load("000001").isEmpty())
        assertTrue(AndroidTextbookAnnotations(context, "$book-other").load("cov001").isEmpty())

        assertEquals(listOf(note), reopened.update("cov001") { saved -> saved.filterNot { it.id == ink.id } })
        assertEquals(listOf(note), notes.load("cov001"))
    }

    @Test
    fun keepsColoredStrokesAlongsideUnstyledAnnotations() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val book = UUID.randomUUID().toString()
        val points = listOf(Offset(0.1f, 0.2f), Offset(0.6f, 0.2f))
        val old = Jiaocai1Annotation(Jiaocai1AnnotationKind.Highlight, points)
        val ink = Jiaocai1Annotation(
            Jiaocai1AnnotationKind.Ink, points, argb = 0xFFC22C34.toInt(), pressures = listOf(0.2f, 0.75f),
            strokeWidthPercent = 68.125f,
        )
        val highlight = Jiaocai1Annotation(
            Jiaocai1AnnotationKind.Highlighter, points, argb = 0xFF76D46E.toInt(), strokeWidthPercent = 206.375f,
        )
        AndroidTextbookAnnotations(context, book).update("1") { listOf(old, ink, highlight) }
        assertEquals(listOf(old, ink, highlight), AndroidTextbookAnnotations(context, book).load("1"))
    }

    @Test
    fun aFullPageOfMaximumPressureStrokesRoundTrips() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val book = UUID.randomUUID().toString()
        val points = List(JIAOCAI_MAX_STROKE_POINTS) {
            if (it % 2 == 0) Offset(0.2f, 0.2f) else Offset(0.6f, 0.6f)
        }
        val presses = List(points.size) { 1f }
        val marks = List(JIAOCAI_MAX_ANNOTATIONS) {
            Jiaocai1Annotation(Jiaocai1AnnotationKind.Ink, points, argb = 0xFF1943B5.toInt(), pressures = presses)
        }
        AndroidTextbookAnnotations(context, book).update("1") { marks }
        assertEquals(marks, AndroidTextbookAnnotations(context, book).load("1"))
    }

    @Test
    fun oldHostWritesCannotOverwriteMigratedPressureOrResurrectDeletedMarks() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val book = UUID.randomUUID().toString()
        val page = "1"
        val identity = JSONArray().put(AccountContext.activeAccountId ?: JSONObject.NULL).put(book).put(page).toString()
        val id = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val dir = File(PluginRegistry.dataDir(context, TextbookPluginBridge.ID), "annotations-v1").apply { mkdirs() }
        val oldFile = File(dir, "$id.json")
        val point = Offset(0.5f, 0.5f)
        val legacy = Jiaocai1Annotation(Jiaocai1AnnotationKind.Ink, listOf(point))
        val rawLegacy = """[{"id":"${legacy.id}","kind":"Ink","points":[5000,5000],"text":""}]"""
        oldFile.writeText(rawLegacy)
        val store = AndroidTextbookAnnotations(context, book)
        assertEquals(listOf(legacy), store.load(page))
        val v2File = File(dir.parentFile, "annotations-v2/$id.json").apply { parentFile?.mkdirs() }
        v2File.writeText(rawLegacy.replace("\"text\":\"\"", "\"text\":\"v2\""))
        val migrated = legacy.copy(text = "v2")
        assertEquals(listOf(migrated), store.load(page))
        val colored = migrated.copy(argb = 0xFF1943B5.toInt(), pressures = listOf(1f), strokeWidthPercent = 68.125f)
        store.update(page) { listOf(colored) }
        assertEquals(rawLegacy, oldFile.readText())
        oldFile.writeText("[]")
        v2File.writeText("[]")
        assertEquals(listOf(colored), store.load(page))
        store.update(page) { emptyList() }
        oldFile.writeText(rawLegacy)
        assertEquals(emptyList<Jiaocai1Annotation>(), store.load(page))
    }

    @Test
    fun changingAccountRejectsOldStoreAndKeepsPagesSeparate() {
        val context = RuntimeEnvironment.getApplication()
        val book = UUID.randomUUID().toString()
        val account = AccountContext.activeAccountId
        val epoch = AccountContext.switchEpoch
        try {
            val first = AndroidTextbookAnnotations(context, book)
            val mark = Jiaocai1Annotation(Jiaocai1AnnotationKind.Note, listOf(Offset(0.5f, 0.5f)), "仅自己的批注")
            runBlocking { first.update("000001") { it + mark } }
            AccountContext.activeAccountId = "textbook-test-other-account"
            AccountContext.advanceSwitchEpoch()
            assertThrows(IllegalStateException::class.java) { runBlocking { first.load("000001") } }
            assertTrue(runBlocking { AndroidTextbookAnnotations(context, book).load("000001") }.isEmpty())
        } finally {
            AccountContext.activeAccountId = account
            AccountContext.switchEpoch = epoch
        }
    }
}
