package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.util.*
import kotlinx.coroutines.*
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock
import kotlin.time.Instant

internal fun zyxfUploadedAt(millis: Long): String {
    val date = Instant.fromEpochMilliseconds(millis).toLocalDateTime(CampusTimeZone)
    return "${date.date} ${date.time.toString().take(5)}"
}

// The shared ZyxfBrowseScreen and ViewModel expect these transport contracts. The JVM
// implementations require OkHttp, java.io.OutputStream and Android storage access.
fun interface ZyxfSaver {
    suspend fun save(fileId: Int): String?
}

internal object HarmonyStudyHost : ZyxfBrowseHost {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    override val share: ((ZyxfApi.Entry, String) -> Unit)? = null
    override val saver = ZyxfSaver { id ->
        require(id > 0)
        Host.call("studyDownload", id.toString()).takeIf { it.isNotBlank() }
    }
    override fun notifyDownloadComplete() { Host.notify("已保存到所选位置") }
    override fun openDownloaded(ref: String): Boolean {
        if (ref.isBlank()) return false
        scope.launch {
            try { Host.call("studyOpen", ref) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { Host.notify("请在文件管理中打开已保存的资料") }
        }
        return true
    }
}

object ZyxfApi {
    private const val API = "https://zyxf.top/api"

    class ServerError(message: String) : RuntimeException(message)
    enum class Sort(val key: String, val label: String) {
        MANUAL("manual", "默认"), NAME("name", "名称"), TIME("created_at", "时间"), SIZE("size", "大小")
    }
    data class Saved(val ref: String)
    data class SearchResult(val entries: List<Entry>, val truncated: Boolean)
    data class Entry(
        val id: Int, val name: String, val path: String, val isFolder: Boolean,
        val sizeBytes: Long, val ext: String, val createdAt: Long,
    ) {
        val extNormalized: String get() = ext.lowercase().removePrefix(".")
        val sizeText: String get() = if (isFolder || sizeBytes <= 0) "" else formatByteSize(sizeBytes)
        private val age get() = Clock.System.now().toEpochMilliseconds() - createdAt
        val isFresh: Boolean get() = !isFolder && createdAt > 0 && age in 0 until 7 * 86_400_000L
        val timeText: String get() = when {
            createdAt <= 0 || age < 0 -> ""
            age < 86_400_000L -> "今天"
            age < 172_800_000L -> "昨天"
            age < 30 * 86_400_000L -> "${age / 86_400_000L}天前"
            else -> zyxfUploadedAt(createdAt).substringBefore(' ')
        }
    }

    private suspend fun fetch(url: String): SearchResult {
        val json = try { Host.call("http", url).safeParseJsonObject() }
        catch (_: TimeoutCancellationException) { throw ServerError("资料站连接超时，请稍后重试") }
        fun entries(key: String, directory: Boolean): List<Entry> {
            val rows = json[key] as? JsonArray ?: throw ServerError("未能识别资料列表")
            return rows.mapNotNull { row ->
                val item = row as? JsonObject ?: return@mapNotNull null
                val id = item["id"].safeIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val name = item["name"].safeString().trim().ifEmpty { return@mapNotNull null }
                val uploaded = item["created_at"].safeLong()
                Entry(id, name, item["folder_path"].safeString(), directory, item["size"].safeLong(),
                    item["ext"].safeString(), if (uploaded in 1..1_000_000_000_000L) uploaded * 1000 else uploaded)
            }
        }
        return SearchResult(entries("folders", true) + entries("files", false), json["truncated"].safeBoolean())
    }

    suspend fun listFolder(folderId: Int, sort: Sort, desc: Boolean): List<Entry> {
        require(folderId >= 0)
        val order = if (desc) "desc" else "asc"
        return fetch("$API/folders/$folderId/contents?sort=${sort.key}&order=$order").entries
    }

    suspend fun search(keyword: String) = fetch("$API/search?q=" + encodeUrlComponent(keyword.trim()))

    suspend fun download(saver: ZyxfSaver, fileId: Int): Saved? = saver.save(fileId)?.let(::Saved)
}
