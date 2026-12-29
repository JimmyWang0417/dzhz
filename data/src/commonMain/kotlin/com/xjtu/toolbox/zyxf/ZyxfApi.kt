package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.encodeUrlComponent
import kotlin.time.Clock
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * 仲英学辅资料站（zyxf.top）的只读接口。
 *
 * 后端开源在 [Guochaoo/zyxf](https://github.com/Guochaoo/zyxf)，`/api` 下检索、目录树、
 * 目录内容、取文件直链这几条都是**匿名可读**的（写操作才要管理员），所以这里不带任何
 * 凭据，也不碰 [ZyxfDownloader] 那条要 WebView cookie 的路径。
 *
 * 只做"查"和"读"两件事：
 * - 查：[search] / [listFolder]，把资料站当成一棵可检索的目录树；
 * - 读：[readBytes] 把整份文件取回来交给小岱解析；页面上只给下载（资料站已不再提供在线预览）。
 */
object ZyxfApi {

    const val SITE = "https://zyxf.top"
    private const val API = "$SITE/api"

    /** 纯文本扩展名（小岱的检索结果里据此标「不可直接阅读」）。 */
    private val TEXT_EXTS = setOf("txt", "csv", "md", "markdown", "tex", "json", "log")

    data class Entry(
        val id: Int,
        val name: String,
        /** 目录路径，如 `高等数学/历年卷`；检索结果才有，浏览目录时为空。 */
        val path: String = "",
        val isFolder: Boolean,
        val sizeBytes: Long = 0,
        val ext: String = "",
        /** 上传时间，毫秒。服务端 `created_at` 是 INTEGER 秒级；0 表示没拿到。 */
        val createdAt: Long = 0,
    ) {
        /** 「3天前」这种相对时间。太久远的直接给日期，省得用户心算。 */
        val timeText: String
            get() {
                if (createdAt <= 0) return ""
                val days = (Clock.System.now().toEpochMilliseconds() - createdAt) / 86_400_000L
                val s = DataStrings.current
                return when {
                    days < 0 -> ""
                    days == 0L -> s.zyxfTimeToday
                    days == 1L -> s.zyxfTimeYesterday
                    days < 30 -> s.zyxfTimeDaysAgo(days.toInt())
                    else -> campusDateTimeOf(createdAt).date.toString()
                }
            }

        /** 一周内上传的：列表里打「新」标，翻资料时一眼看出哪些是刚传的。 */
        val isFresh: Boolean
            get() = !isFolder && createdAt > 0 && (Clock.System.now().toEpochMilliseconds() - createdAt) in 0 until 7 * 86_400_000L

        val extNormalized: String get() = ext.lowercase().removePrefix(".")
        val readable: Boolean get() = !isFolder && extNormalized in TEXT_EXTS

        /** 人读的大小。目录没有 size，返回空串。 */
        val sizeText: String
            get() = if (isFolder || sizeBytes <= 0) "" else com.xjtu.toolbox.util.formatByteSize(sizeBytes)
    }

    data class SearchResult(
        val entries: List<Entry>,
        /** 服务端截断了结果。命中太多时要提示用户把关键词写细一点。 */
        val truncated: Boolean,
    )

    data class FileLink(
        val url: String,
        val name: String,
        val ext: String,
        val mimeType: String,
        val sizeBytes: Long,
    )

    /** 服务端明确拒绝（带了错误说明）；和连不上的网络错误区分开，前者的说明可以直接给用户看。 */
    class ServerError(message: String) : RuntimeException(message)

    /** The Android and native transports consume the same request and response rules. */
    internal class Query<T>(val url: String, private val parse: (JsonObject) -> T) {
        val headers = mapOf("Accept" to "application/json", "Referer" to "$SITE/")
        fun result(status: Int, body: String): T {
            if (status !in 200..299) {
                val msg = runCatching { body.safeParseJsonObject()["error"].safeString() }.getOrNull()
                throw ServerError(msg?.takeIf { it.isNotBlank() } ?: DataStrings.current.zyxfServerErrorHttp(status))
            }
            return parse(body.safeParseJsonObject())
        }
    }

    private fun folderOf(o: JsonObject) = Entry(
        id = o["id"].safeInt(),
        name = o["name"].safeString(),
        path = o["folder_path"].safeString(),
        isFolder = true,
        createdAt = epochMillis(o),
    )

    /**
     * 服务端 `created_at` 是 INTEGER。历史数据里秒和毫秒都出现过，
     * 按量级判断——2001 年以后的毫秒时间戳都大于 1e12，而秒级要到公元 33658 年才够。
     */
    private fun epochMillis(o: JsonObject): Long {
        val raw = o["created_at"].safeLong()
        return when {
            raw <= 0L -> 0L
            raw > 1_000_000_000_000L -> raw
            else -> raw * 1000L
        }
    }

    private fun fileOf(o: JsonObject) = Entry(
        id = o["id"].safeInt(),
        name = o["name"].safeString(),
        path = o["folder_path"].safeString(),
        isFolder = false,
        sizeBytes = o["size"].safeLong(),
        ext = o["ext"].safeString(),
        createdAt = epochMillis(o),
    )

    private fun JsonObject.entries(key: String, block: (JsonObject) -> Entry): List<Entry> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(block) }

    private fun entriesOf(json: JsonObject): List<Entry> =
        json.entries("folders", ::folderOf) + json.entries("files", ::fileOf)

    internal fun searchQuery(keyword: String): Query<SearchResult> {
        val q = encodeUrlComponent(keyword.trim())
        return Query("$API/search?q=$q") { json ->
            SearchResult(entriesOf(json), json["truncated"].safeBoolean())
        }
    }

    /** 排序字段。与服务端 `SORT_FIELDS` 一一对应，别自造。 */
    enum class Sort(val key: String) {
        /** 管理员手工排的顺序，也是网页版的默认。 */
        MANUAL("manual"),
        NAME("name"),
        TIME("created_at"),
        SIZE("size");

        val label: String
            get() = when (this) {
                MANUAL -> DataStrings.current.zyxfSortManual
                NAME -> DataStrings.current.zyxfSortName
                TIME -> DataStrings.current.zyxfSortTime
                SIZE -> DataStrings.current.zyxfSortSize
            }
    }

    internal fun folderQuery(folderId: Int, sort: Sort, desc: Boolean): Query<List<Entry>> {
        require(folderId >= 0)
        val q = "?sort=${sort.key}&order=" + if (desc) "desc" else "asc"
        return Query("$API/folders/$folderId/contents$q", ::entriesOf)
    }

    internal fun breadcrumbQuery(folderId: Int) = Query("$API/folders/$folderId/contents") { json ->
        (json["breadcrumb"] as? JsonArray).orEmpty()
            .map { (it as? JsonObject)?.get("name").safeString() }
            .filter { it.isNotBlank() }
            .joinToString("/")
    }

    internal fun fileQuery(fileId: Int, forDownload: Boolean): Query<FileLink> {
        require(fileId > 0)
        return Query("$API/files/$fileId/url" + if (forDownload) "?download=1" else "") { json ->
            FileLink(
                url = json["url"].safeString(),
                name = json["name"].safeString(),
                ext = json["ext"].safeString(),
                mimeType = json["mime_type"].safeString("application/octet-stream"),
                sizeBytes = json["size"].safeLong(),
            )
        }
    }
}
