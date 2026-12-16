package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.util.toHex
import android.content.Context
import androidx.compose.ui.geometry.Offset
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.plugin.PluginRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import kotlin.math.roundToInt

// 256 records can each contain 768 triples of five-digit integers and up to 1000 escaped characters.
private const val MAX_FILE_BYTES = 5 * 1024 * 1024
private val annotationId = Regex("[a-f0-9-]{36}")
private val annotationWrites = Mutex()

internal class AndroidTextbookAnnotations(
    context: Context,
    private val bookId: String,
    private val account: String? = AccountContext.activeAccountId,
    private val epoch: Long = AccountContext.switchEpoch,
    private val demoGeneration: Long = DemoOptions.generation,
) : Jiaocai1AnnotationStore {
    private val app = context.applicationContext

    override suspend fun load(page: String): List<Jiaocai1Annotation> = withContext(Dispatchers.IO) {
        annotationWrites.withLock {
            checkSession()
            read(currentPageFile(pageFile(page))).also { checkSession() }
        }
    }

    override suspend fun update(
        page: String,
        change: (List<Jiaocai1Annotation>) -> List<Jiaocai1Annotation>,
    ): List<Jiaocai1Annotation> = withContext(Dispatchers.IO + NonCancellable) {
        annotationWrites.withLock {
            checkSession()
            val file = pageFile(page)
            val current = read(currentPageFile(file))
            val next = change(current)
            require(next.size <= JIAOCAI_MAX_ANNOTATIONS)
            if (next != current) {
                val raw = encode(next).toString().toByteArray(Charsets.UTF_8)
                require(raw.size <= MAX_FILE_BYTES)
                checkSession()
                val dir = checkNotNull(file.parentFile)
                check(dir.isDirectory || dir.mkdirs())
                val staged = File.createTempFile("annotation-", ".json.tmp", dir)
                try {
                    staged.outputStream().use { stream ->
                        stream.write(raw)
                        stream.fd.sync()
                    }
                    checkSession()
                    Files.move(staged.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } finally {
                    staged.delete()
                }
            }
            next
        }
    }

    private fun checkSession() {
        check(account == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch &&
            demoGeneration == DemoOptions.generation && !DemoOptions.isActive())
    }

    // Newer formats stay authoritative, even after all marks on the page have been erased.
    private fun currentPageFile(file: File): File {
        if (file.exists()) return file
        val dataDir = checkNotNull(file.parentFile?.parentFile)
        val v2 = File(dataDir, "annotations-v2/${file.name}")
        return if (v2.exists()) v2 else File(dataDir, "annotations-v1/${file.name}")
    }

    private fun pageFile(page: String): File {
        val identity = JSONArray().put(account ?: JSONObject.NULL).put(bookId).put(page).toString()
        val id = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
            .toHex()
        val dir = File(PluginRegistry.dataDir(app, TextbookPluginBridge.ID), "annotations-v3")
        return File(dir, "$id.json")
    }

    private fun read(file: File): List<Jiaocai1Annotation> {
        val bytes = try {
            file.inputStream().use { stream ->
                require(stream.channel.size() <= MAX_FILE_BYTES)
                stream.readBytes()
            }
        } catch (_: FileNotFoundException) {
            return emptyList()
        }
        require(bytes.size <= MAX_FILE_BYTES)
        val entries = JSONArray(bytes.toString(Charsets.UTF_8))
        require(entries.length() <= JIAOCAI_MAX_ANNOTATIONS)
        return List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            val values = entry.getJSONArray("points")
            require(values.length() in 2..JIAOCAI_MAX_STROKE_POINTS * 2 && values.length() % 2 == 0)
            val points = List(values.length() / 2) { point ->
                Offset(decodeCoordinate(values.getInt(point * 2)), decodeCoordinate(values.getInt(point * 2 + 1)))
            }
            val note = entry.optString("text")
            val storedKind = Jiaocai1AnnotationKind.valueOf(entry.getString("kind"))
            val kind = if (storedKind == Jiaocai1AnnotationKind.Ink && entry.optBoolean("freehandHighlight")) {
                Jiaocai1AnnotationKind.Highlighter
            } else storedKind
            val id = entry.getString("id")
            require(note.length <= JIAOCAI_MAX_NOTE_LENGTH && annotationId.matches(id))
            require(kind != Jiaocai1AnnotationKind.Note || points.size == 1)
            val pressures = entry.optJSONArray("pressures")?.let { samples ->
                require(samples.length() == points.size)
                List(samples.length()) { decodeCoordinate(samples.getInt(it)) }
            }.orEmpty()
            val argb = if (entry.has("argb")) entry.getInt("argb") else null
            val width = entry.optDouble("strokeWidthPercent").toFloat().takeIf { it in JIAOCAI_STROKE_WIDTH_RANGE }
            Jiaocai1Annotation(kind, points, note, id, argb, pressures, width)
        }
    }

    private fun encode(entries: List<Jiaocai1Annotation>): JSONArray = JSONArray().apply {
        entries.forEach { entry ->
            require(entry.points.size in 1..JIAOCAI_MAX_STROKE_POINTS && entry.text.length <= JIAOCAI_MAX_NOTE_LENGTH)
            require(annotationId.matches(entry.id))
            val points = JSONArray()
            entry.points.forEach { point ->
                points.put(encodeCoordinate(point.x)).put(encodeCoordinate(point.y))
            }
            val freehand = entry.kind == Jiaocai1AnnotationKind.Highlighter
            val kind = if (freehand) Jiaocai1AnnotationKind.Ink else entry.kind
            val record = JSONObject().put("id", entry.id).put("kind", kind.name)
                .put("points", points).put("text", entry.text)
            if (freehand) record.put("freehandHighlight", true)
            entry.argb?.let { record.put("argb", it) }
            entry.strokeWidthPercent?.let {
                require(it in JIAOCAI_STROKE_WIDTH_RANGE)
                record.put("strokeWidthPercent", it)
            }
            if (entry.pressures.isNotEmpty()) {
                require(entry.pressures.size == entry.points.size)
                val pressures = JSONArray()
                entry.pressures.forEach { pressures.put(encodeCoordinate(it)) }
                record.put("pressures", pressures)
            }
            put(record)
        }
    }

    private fun encodeCoordinate(value: Float): Int {
        require(value in 0f..1f)
        return (value * JIAOCAI_ANNOTATION_UNITS).roundToInt()
    }

    private fun decodeCoordinate(value: Int): Float {
        require(value in 0..JIAOCAI_ANNOTATION_UNITS)
        return value.toFloat() / JIAOCAI_ANNOTATION_UNITS
    }
}
