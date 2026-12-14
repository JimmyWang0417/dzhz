package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.formatOnCampus
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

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

    private const val TAG = "ZyxfApi"
    const val SITE = "https://zyxf.top"
    private const val API = "$SITE/api"

    /** 纯文本扩展名（小岱的检索结果里据此标「不可直接阅读」）。 */
    private val TEXT_EXTS = setOf("txt", "csv", "md", "markdown", "tex", "json", "log")

    private val client: OkHttpClient by lazy {
        HttpClients.base.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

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
                val days = (System.currentTimeMillis() - createdAt) / 86_400_000L
                return when {
                    days < 0 -> ""
                    days == 0L -> "今天"
                    days == 1L -> "昨天"
                    days < 30 -> "${days}天前"
                    else -> formatOnCampus(createdAt, "yyyy-MM-dd")
                }
            }

        /** 一周内上传的：列表里打「新」标，翻资料时一眼看出哪些是刚传的。 */
        val isFresh: Boolean
            get() = !isFolder && createdAt > 0 && (System.currentTimeMillis() - createdAt) in 0 until 7 * 86_400_000L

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

    private fun get(url: String): String {
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("Referer", "$SITE/")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                // 服务端错误体是 {"error": "..."}，把它原样带出去比"HTTP 400"有用得多。
                val msg = runCatching { body.safeParseJsonObject()["error"].safeString() }.getOrNull()
                throw ServerError(msg?.takeIf { it.isNotBlank() } ?: "资料站出错了（HTTP ${resp.code}）")
            }
            return body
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

    /** 全站检索。目录排在文件前，与网页端一致。 */
    fun search(keyword: String): SearchResult {
        val q = java.net.URLEncoder.encode(keyword.trim(), "UTF-8")
        val json = get("$API/search?q=$q").safeParseJsonObject()
        return SearchResult(
            entries = entriesOf(json),
            truncated = json["truncated"].safeBoolean(),
        )
    }

    /** 排序字段。与服务端 `SORT_FIELDS` 一一对应，别自造。 */
    enum class Sort(val key: String, val label: String) {
        /** 管理员手工排的顺序，也是网页版的默认。 */
        MANUAL("manual", "默认"),
        NAME("name", "名称"),
        TIME("created_at", "时间"),
        SIZE("size", "大小"),
    }

    /**
     * 列出一个目录。
     *
     * 排序交给服务端做（`?sort=&order=`）：目录内容可能很多，而接口本来就支持，
     * 本地再排一遍既多余，也会和"默认顺序"（管理员手工排的 sort_order）对不上。
     *
     * @param folderId 0 表示根目录（后端就是这么约定的，不是"缺省值"）
     */
    fun listFolder(
        folderId: Int = 0,
        sort: Sort = Sort.MANUAL,
        desc: Boolean = false,
    ): List<Entry> {
        val q = "?sort=${sort.key}&order=" + if (desc) "desc" else "asc"
        return entriesOf(get("$API/folders/$folderId/contents$q").safeParseJsonObject())
    }

    /** 面包屑，用来告诉用户这份资料在哪个目录下。 */
    fun breadcrumb(folderId: Int): String = runCatching {
        val arr = get("$API/folders/$folderId/contents").safeParseJsonObject()["breadcrumb"] as? JsonArray
        arr.orEmpty()
            .map { (it as? JsonObject)?.get("name").safeString() }
            .filter { it.isNotBlank() }
            .joinToString("/")
    }.getOrDefault("")

    /**
     * 取文件的临时直链。
     *
     * 服务端签的是 30 分钟有效的 OSS 链接，并且**按 IP 限流**（每分钟 60 次、每小时 240 次），
     * 所以别拿它当稳定地址缓存起来，也别在循环里连着要。
     */
    fun fileLink(fileId: Int, forDownload: Boolean = false): FileLink {
        val json = get("$API/files/$fileId/url" + if (forDownload) "?download=1" else "").safeParseJsonObject()
        return FileLink(
            url = json["url"].safeString(),
            name = json["name"].safeString(),
            ext = json["ext"].safeString(),
            mimeType = json["mime_type"].safeString("application/octet-stream"),
            sizeBytes = json["size"].safeLong(),
        )
    }

    /**
     * 下载一份资料，由 [saver] 落到这一端的下载目录并登记，返回落盘的文件名与引用；失败返回 null。
     *
     * 走 `download=1` 取链：服务端会给 OSS 加 `attachment` 头并记一次下载量，
     * 和网页端点下载按钮是同一条路径——不绕开站点的统计。
     *
     * 复用 [ZyxfDownloader]，所以文件会和成绩单、思源课件落在同一个目录、同一份下载记录里。
     * 签名链自带鉴权，不需要 UA 和 cookie。
     */
    fun download(saver: ZyxfSaver, fileId: Int): ZyxfDownloader.Saved? {
        val link = runCatching { fileLink(fileId, forDownload = true) }.getOrNull() ?: return null
        if (link.url.isBlank()) return null
        return ZyxfDownloader.download(
            saver = saver,
            url = link.url,
            fallbackName = link.name,
            userAgent = null,
            cookie = null,
            referer = null,
            // 接口给的名字是干净的 UTF-8，比从 latin-1 的响应头里猜可靠。
            trustFallbackName = true,
        )
    }

    /** 整个文件的字节（屁岱读 PDF / Office 用），超过 [maxBytes] 返回 null。 */
    fun readBytes(fileId: Int, maxBytes: Long = 40L * 1024 * 1024): Pair<String, ByteArray>? {
        val link = runCatching { fileLink(fileId) }.getOrNull() ?: return null
        if (link.sizeBytes > maxBytes) return null
        val req = Request.Builder().url(link.url).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body ?: return null
                if (body.contentLength() > maxBytes) return null
                // 分块传输不报长度：多缓冲一个字节判超限，别整包 bytes()
                val source = body.source()
                if (source.request(maxBytes + 1)) return null
                link.name to source.readByteArray()
            }
        }.onFailure { Log.w(TAG, "readBytes failed: $fileId", it) }.getOrNull()
    }
}
