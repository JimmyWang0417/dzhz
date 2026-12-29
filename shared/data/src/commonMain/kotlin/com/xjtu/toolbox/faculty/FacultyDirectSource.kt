// l10n-ignore-file
package com.xjtu.toolbox.faculty

import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** 教师站公开 GET 请求。URL 和站点需要的请求头由 [FacultyDirectSource] 生成。 */
class FacultyDirectRequest internal constructor(val url: String, val headers: Map<String, String>)

data class FacultyDirectResponse(val status: Int, val body: String)

/**
 * 用公开直连客户端执行 GET，返回 HTTP 状态和已解码正文。
 * 接入方应使用独立客户端，避免携带校园会话的 Cookie、认证头或 WebVPN 改写。
 * 若跟随重定向，接入方负责限制目的站点及传输策略。
 */
fun interface FacultyDirectTransport {
    suspend fun get(request: FacultyDirectRequest): FacultyDirectResponse
}

/**
 * 教师检索与主页的跨端实现。[unwrapHomepageUrl] 可接现有的本地 WebVPN URL 解包器，
 * 只用于规整检索结果中的地址。未提供时，包裹地址作为外链保留。
 */
class FacultyDirectSource(
    private val transport: FacultyDirectTransport,
    private val unwrapHomepageUrl: (String) -> String? = { null },
) : FacultySource {
    companion object {
        const val MAX_PAGE_SIZE = 100
        const val DEFAULT_PAGE_SIZE = 20

        const val FACULTY_HOST = FacultyUrls.FACULTY_HOST
        const val HOMEPAGE_HOST = FacultyUrls.HOMEPAGE_HOST

        fun absoluteUrl(path: String, host: String = HOMEPAGE_HOST): String = FacultyUrls.absoluteUrl(path, host)
        private const val TAG = "FacultyApi"
        private const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

        /** 系统列表栏目（论文、项目、新闻…）页面底部的「共 N 条」，0 条就不给入口 */
        private val LIST_COUNT = Regex("共(?:&nbsp;|\\s)*(\\d+)(?:&nbsp;|\\s)*条")
    }

    // ==================== 检索 ====================

    override suspend fun search(query: FacultySearchQuery, page: Int): FacultySearchPage =
        search(query, page, DEFAULT_PAGE_SIZE)

    /**
     * 按条件检索教师。
     *
     * [FacultySearchQuery.proRank] 与 [FacultySearchQuery.tutorOnly] 在本地过滤：
     * 前者的 rankid 表服务端没有暴露，后者的 tutorType 参数语义不明，
     * 而 JSON 里已经带了 proRank / doctorTutor / gtutor，本地筛更可靠。
     *
     * 因为本地过滤发生在分页之后，开启这两个条件时单页返回数会少于 [pageSize]，
     * 这是预期行为——需要凑满一页请用 [searchAll]。
     */
    suspend fun search(
        query: FacultySearchQuery = FacultySearchQuery(),
        page: Int = 1,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        /** 简介截断长度，列表页给小值可以显著减小响应体 */
        profileLength: Int = 400,
    ): FacultySearchPage = withContext(Dispatchers.Default) {
        val size = pageSize.coerceIn(1, MAX_PAGE_SIZE)
        val (total, raw) = fetchPage(query, page.coerceAtLeast(1), size, profileLength, "zh_CN")
        var members = raw.map(::parseMember)
        // 中文接口给部分老师的主页地址留空（电气学院过半），英文接口同一页、同样顺序的人都带着地址，按 teacherId 补上
        if (members.any { it.homepageUrl.isBlank() }) {
            val en = recovering { fetchPage(query, page.coerceAtLeast(1), size, 1, "en").second }
                .onFailure { Log.w(TAG, "英文检索补主页地址失败", it) }
                .getOrDefault(emptyList())
                .associate {
                    val url = FacultyUrls.normalizeHomepage(it.orgJsonString("url"), unwrapHomepageUrl)
                    it.safeGet("teacherId").safeLong() to url
                }
            members = members.map { m -> if (m.homepageUrl.isNotBlank()) m else m.copy(homepageUrl = en[m.teacherId].orEmpty()) }
        }
        FacultySearchPage(
            total = total.coerceAtLeast(members.size),
            totalPage = maxOf(1, (total + size - 1) / size),
            pageIndex = page,
            members = members.filter { it.matches(query) },
        )
    }

    /**
     * 取一页原始条目，返回（总人数，条目）。个别老师的数据服务端一渲染就整页回 `{}`
     * （2026-10 实测全校两位，默认排序第 15、123 位，正好让不带条件的首页空白），
     * 这时把这页按因数拆小重取，只丢那一位。总人数取不到时为 -1。
     */
    private suspend fun fetchPage(
        query: FacultySearchQuery,
        page: Int,
        pageSize: Int,
        profileLength: Int,
        lang: String,
    ): Pair<Int, List<JsonObject>> {
        val url = FacultyUrls.searchUrl(query, page, pageSize, profileLength, lang)
        val body = fetchText(url, referer = "$FACULTY_HOST/search.jsp")
        if (!FacultyUrls.looksLikeJson(body)) {
            Log.e(TAG, "advancesearch 未返回 JSON")
            throw RuntimeException("教师检索返回了异常数据，请稍后重试")
        }
        // 不是 JSON 对象（数组、垃圾体）就抛，别改成静默降级
        val json = AppJson.parseToJsonElement(body).jsonObject
        json.arr("teacherData")?.let { arr ->
            return json.safeGet("totalnum").safeInt(arr.size) to
                (0 until arr.size).mapNotNull { arr[it] as? JsonObject }
        }
        if (pageSize <= 1) return -1 to emptyList()
        val parts = (2..pageSize).first { pageSize % it == 0 }
        var total = -1
        val items = (1..parts).flatMap { i ->
            val (t, sub) = fetchPage(query, (page - 1) * parts + i, pageSize / parts, profileLength, lang)
            total = maxOf(total, t)
            sub
        }
        return total to items
    }

    /**
     * 翻页取回全部结果。
     *
     * [limit] 是硬上限——全校 4173 人，不设限容易在弱网下拖死 UI。
     * [onProgress] 回调已加载数量 / 服务端总数，方便做进度条。
     */
    suspend fun searchAll(
        query: FacultySearchQuery = FacultySearchQuery(),
        limit: Int = 500,
        pageSize: Int = MAX_PAGE_SIZE,
        profileLength: Int = 200,
        onProgress: ((loaded: Int, total: Int) -> Unit)? = null,
    ): List<FacultyMember> {
        val out = mutableListOf<FacultyMember>()
        val seen = mutableSetOf<Long>()
        var page = 1
        var totalPage = 1
        while (page <= totalPage && out.size < limit) {
            currentCoroutineContext().ensureActive()
            val result = search(query, page, pageSize, profileLength)
            totalPage = result.totalPage
            // 服务端分页偶有重复条目，按 teacherId 去重
            result.members.forEach { if (seen.add(it.teacherId)) out.add(it) }
            onProgress?.invoke(out.size, result.total)
            if (result.members.isEmpty()) break
            page++
        }
        return if (out.size > limit) out.take(limit) else out
    }

    private fun parseMember(o: JsonObject): FacultyMember = FacultyMember(
        teacherId = o.safeGet("teacherId").safeLong(),
        name = o.orgJsonString("name").trim(),
        englishName = o.orgJsonString("ename").trim(),
        pinyin = o.orgJsonString("pinYinName").trim(),
        homepageUrl = FacultyUrls.normalizeHomepage(o.orgJsonString("url"), unwrapHomepageUrl),
        collegeName = o.orgJsonString("collegeName").ifBlank { o.orgJsonString("unit") }.trim(),
        proRank = o.orgJsonString("prorank").trim(),
        job = o.orgJsonString("job").trim(),
        discipline = o.orgJsonString("discipline").trim(),
        degree = o.orgJsonString("degree").trim(),
        education = o.orgJsonString("education").trim(),
        graduatedUniversity = o.orgJsonString("graduatedUniversity").trim(),
        isDoctoralTutor = o.safeGet("doctorTutor").safeInt() == 1,
        isMasterTutor = o.safeGet("gtutor").safeInt() == 1,
        profile = o.orgJsonString("profile").ifBlank { o.orgJsonString("profileSummary") }.trim(),
        researchDirections = o.arr("researchDirectionList")?.let { arr ->
            buildList {
                for (i in 0 until arr.size) {
                    (arr[i] as? JsonObject)?.orgJsonString("researchDirectionTitle")
                        ?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
                }
            }
        }.orEmpty(),
        picUrl = o.orgJsonString("picUrl").trim(),
        email = o.orgJsonString("email").trim(),
        contact = o.orgJsonString("contact").trim(),
        phone = o.orgJsonString("phone").trim(),
        mobilePhone = o.orgJsonString("mobilephone").trim(),
        officeLocation = o.orgJsonString("officeLocation").trim(),
        address = o.orgJsonString("address").trim(),
        entryTime = o.orgJsonString("entryTime").trim(),
        lastUpdate = o.orgJsonString("latestUpdate").trim(),
        clickTimes = o.safeGet("clickTimes").safeLong(),
    )

    /** 本地补充过滤，见 [search] 注释 */
    private fun FacultyMember.matches(query: FacultySearchQuery): Boolean {
        if (query.proRank.isNotBlank() && proRank != query.proRank) return false
        return when (query.tutorOnly) {
            FacultySearchQuery.TutorFilter.DOCTORAL -> isDoctoralTutor
            FacultySearchQuery.TutorFilter.MASTER -> isMasterTutor
            null -> true
        }
    }

    /** 四张筛选表在 search.jsp 运行时生成，适合按天缓存。 */
    override suspend fun filters(): FacultyFilters = withContext(Dispatchers.Default) {
        val html = fetchText(FacultyUrls.FILTER_PAGE_URL, referer = "$FACULTY_HOST/index.jsp")
        FacultyHtml.parseFilters(html)
    }

    /**
     * 抓取并解析老师的个人主页。
     *
     * 不会抛网络异常——所有失败路径都映射成 [HomepageResult]，
     * 因为「主页打不开」在这里是常态，不是异常。中文主页是占位页时看一眼英文主页，
     * 有就让用户直接打开（解析靠中文标签，英文页解析不出东西）。
     */
    override suspend fun homepage(member: FacultyMember): HomepageResult = withContext(Dispatchers.Default) {
        val url = member.homepageUrl
        if (url.isBlank()) return@withContext HomepageResult.Unavailable
        val site = FacultyUrls.directHomepageSite(url) ?: return@withContext HomepageResult.External(url)
        val html = try {
            fetchText(url, referer = "$FACULTY_HOST/search.jsp")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "主页抓取失败", e)
            return@withContext HomepageResult.Error(FriendlyError.of(e, "加载主页"))
        }
        if (FacultyHtml.isUnavailablePage(html)) {
            val english = FacultyUrls.siteUrl(site, "en")
            val alive = recovering { !FacultyHtml.isUnavailablePage(fetchText(english)) }.getOrDefault(false)
            return@withContext if (alive) HomepageResult.External(english) else HomepageResult.Unavailable
        }
        val profile = recovering { FacultyHtml.parseHomepage(html, url) }.getOrElse {
            Log.e(TAG, "主页解析失败", it)
            return@withContext HomepageResult.Error(FriendlyError.of(it, "解析主页"))
        }
        // 挑出的栏目并行抓正文，系统列表栏目顺带数一下有几条（多半是 0）；单个失败只是少一段，不影响整页
        coroutineScope {
            val sections = SectionKind.pick(profile.columns).map { (kind, column) ->
                async {
                    recovering {
                        val (paragraphs, truncated) = FacultyHtml.parseSection(fetchText(column.url, referer = url))
                        // 简介类栏目常叫「基本信息」，和详情页的基本信息卡撞名，统一叫个人简介
                        val title = if (kind == SectionKind.INTRO) "个人简介" else SectionKind.cleanTitle(column.displayName)
                        FacultySection(kind, title, column.url, paragraphs, truncated)
                    }.onFailure { Log.w(TAG, "栏目正文抓取失败", it) }.getOrNull()
                }
            }
            val counts = profile.columns.filter { it.type in FacultyColumnType.LISTS }.map { column ->
                async {
                    recovering { LIST_COUNT.find(fetchText(column.url, referer = url))?.groupValues?.get(1)?.toInt() }
                        .getOrNull()?.let { column.columnId to it }
                }
            }
            HomepageResult.Success(
                profile.copy(
                    sections = sections.awaitAll().filterNotNull(),
                    itemCounts = counts.awaitAll().filterNotNull().toMap(),
                )
            )
        }
    }

    private suspend fun fetchText(url: String, referer: String? = null): String {
        val headers = buildMap {
            put("User-Agent", USER_AGENT)
            put("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            if (referer != null) put("Referer", referer)
        }
        val response = transport.get(FacultyDirectRequest(url, headers))
        if (response.status !in 200..299) throw RuntimeException("请求失败 HTTP ${response.status}")
        return response.body
    }
}

private inline fun <T> recovering(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }

// ══════ `org.json` 口径的取值助手（搬迁前就是这个口径，别顺手换成「更好看的」） ══════

/** Android `org.json` 的 `optString(key)` 语义：⚠️ JSON null 给字面量 `"null"`（`:core` 的 `safeString` 给 `""`），所以不能换成 `safeString`。 */
private fun JsonElement?.orgJsonString(): String = when (this) {
    null -> ""
    // JsonNull 也是 JsonPrimitive，它的 content 就是 "null" —— 正是要的那一格
    is JsonPrimitive -> content
    else -> toString()
}

/** 取字段版本：用 `this[key]` 而不是 `safeGet` —— `safeGet` 把 JSON null 当「没有」，那一格就丢了。 */
private fun JsonObject.orgJsonString(key: String): String = this[key].orgJsonString()
