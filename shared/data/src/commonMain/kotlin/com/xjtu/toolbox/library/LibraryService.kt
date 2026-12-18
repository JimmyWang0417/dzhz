package com.xjtu.toolbox.library

import com.xjtu.toolbox.library.LibraryBookingQuery.isRedirectedToLogin
import com.xjtu.toolbox.auth.SessionExpiredException
import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlin.time.Clock
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.redactBody
import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.html.dom.HtmlDom

/** 图书馆座位系统（`rg.lib.xjtu.edu.cn:8086`）的取数：读（校区/区域/座位/平面图/我的预约）与写（预约/换座/签到/取消/切校区）。 */
class LibraryService(
    private val exchange: suspend (LibraryRequest) -> LibraryResponse,
    private val onMyPage: (String, String, MyBookingInfo?) -> Unit = { _, _, _ -> },
    private val authExpired: () -> SessionExpiredException = { SessionExpiredException("图书馆") },
) {

    companion object {
        private const val BASE_URL = LibraryPages.BASE_URL
        private const val TAG = "LibraryApi"
        internal val IMAGE_NAME = Regex("[A-Za-z0-9_-]{1,65}\\.(?:jpg|jpeg|png)")
        private val IDENTIFIER = Regex("[A-Za-z0-9_-]{1,64}")
        private val ACTION_QUERY = Regex("(cancel|firstruguan|midleave|midreturn)=1&ri=[0-9]{1,32}")

        val AREA_MAP = linkedMapOf(
            "北楼二层外文库（东）" to "north2east",
            "二层连廊及流通大厅" to "north2elian",
            "北楼二层外文库（西）" to "north2west",
            "南楼二层大厅" to "south2",
            "北楼三层ILibrary-B（西）" to "west3B",
            "大屏辅学空间" to "eastnorthda",
            "南楼三层中段" to "south3middle",
            "北楼三层ILibrary-A（东）" to "east3A",
            "北楼四层西侧" to "north4west",
            "北楼四层中间" to "north4middle",
            "北楼四层东侧" to "north4east",
            "北楼四层西南侧" to "north4southwest",
            "北楼四层东南侧" to "north4southeast"
        )

        val FLOORS = linkedMapOf(
            "二楼" to listOf("北楼二层外文库（东）", "二层连廊及流通大厅", "北楼二层外文库（西）", "南楼二层大厅"),
            "三楼" to listOf("北楼三层ILibrary-B（西）", "大屏辅学空间", "南楼三层中段", "北楼三层ILibrary-A（东）"),
            "四楼" to listOf("北楼四层西侧", "北楼四层中间", "北楼四层东侧", "北楼四层西南侧", "北楼四层东南侧")
        )

        private val FLOOR_CODES = mapOf(
            "二楼" to "xingqing2floor",
            "三楼" to "xingqing3floor",
            "四楼" to "xingqing4floor"
        )

        private val AREA_FLOOR_CODES = buildMap {
            FLOORS.forEach { (floor, areas) ->
                val floorCode = FLOOR_CODES[floor] ?: return@forEach
                areas.forEach { area ->
                    AREA_MAP[area]?.let { put(it, floorCode) }
                }
            }
        }

        /**
         * 兴庆的区域码。
         *
         * 以前它叫 VALID_AREA_CODES，是 `filterScount` 的白名单——于是雁塔、创新港的
         * 区域码一律被当成"无效"滤掉，两个校区的区域列表永远是空的（issue #42）。
         * 现在白名单由 [knownAreaCodes] 在运行时从 `/qspace` 学，这份只当兴庆的兜底。
         */
        private val XINGQING_AREA_CODES = AREA_MAP.values.toSet()

        /** 反向映射：areaCode → 区域显示名 */
        val AREA_MAP_REVERSE = AREA_MAP.entries.associate { (name, code) -> code to name }

        /**
         * 判断响应体是不是 JSON，只看首个非空白字符。
         *
         * 不能用 Content-Type 做判据：rg.lib.xjtu.edu.cn 对合法 JSON 也会打
         * `text/html; charset=utf-8` 的头，照着响应头判会把正常数据当成错误页拒掉。
         * 反过来登录跳转页/错误页首字符是 `<`，这里一样能兜住。
         */
        private fun looksLikeJson(body: String): Boolean =
            body.trimStart().firstOrNull()?.let { it == '{' || it == '[' } == true

        /**
         * 收到的不是图书馆数据时，报错里带上是哪个页面。
         * 不写「HTTP 200」：FriendlyError 会把带 HTTP 码的消息换成通用文案。
         */
        internal fun pageClue(response: LibraryResponse, body: String): String {
            val via = if (response.viaWebVpn) "WebVPN" else "直连"
            val doc = HtmlDom.parseDocument(body)
            val page = doc.selectFirst("title")?.text().orEmpty().ifBlank { doc.selectFirst("body")?.text().orEmpty() }.trim().take(20).ifBlank { "空页面" }
            return "$via · 状态码 ${response.code} · $page"
        }

        /** 网关拒绝是学校那边对这个资源的限制，重试没用，得换网络。 */
        internal fun unexpectedPage(what: String, response: LibraryResponse, body: String): String {
            val clue = pageClue(response, body)
            return if (clue.startsWith("WebVPN") && "访问被拒绝" in clue) "学校 WebVPN 拒绝访问图书馆座位系统，请连校园网后再试（$clue）"
            else "${what}返回了异常数据（$clue），请稍后重试"
        }

        private fun isJpeg(b: ByteArray) = b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()
        private fun isPng(b: ByteArray) = b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()



        /**
         * scount 里混着区域码和一些非区域的键（楼层汇总之类），要挑出真正的区域。
         *
         * @param known 本次已从 `/qspace` 学到的区域码。为空（还没拉到楼层信息）时
         *              退回兴庆那张静态表——否则首屏会连兴庆都滤没。
         */
        fun filterScount(
            raw: Map<String, AreaStats>,
            known: Set<String> = emptySet(),
        ): Map<String, AreaStats> {
            val allow = if (known.isEmpty()) XINGQING_AREA_CODES else known + XINGQING_AREA_CODES
            return raw.filterKeys { it in allow }
        }

    }

    @kotlin.concurrent.Volatile
    var cachedAreaStats: Map<String, AreaStats> = emptyMap()
        private set

    /**
     * 运行时学到的「区域码 → 中文名」，来源是 `/qspace?floor=…` 的 `sp` 字段。
     *
     * 兴庆那张 [AREA_MAP] 是手抄的，抄不到雁塔和创新港；这份跟着用户翻到哪层就学到哪层，
     * 三个校区一视同仁，学校改名也不用发版。
     */
    private val areaState = MutableStateFlow(emptyMap<String, Area>())
    private data class Area(val name: String, val floor: String)
    private val floorSelection = Mutex()


    /**
     * 已经把哪个校区的所有楼层都学过了。
     *
     * [knownAreaNames] 平时只含用户翻过的那几层，拿它判断"这个区域是不是本校区的"
     * 会把没翻过的楼层误判成外校区。预热过之后才敢下这个结论。
     */
    @kotlin.concurrent.Volatile
    private var warmedCampus: LibraryCampus? = null

    /**
     * [warmedCampus] 那个校区预热时实际拿到的区域名。判外校区只比它（兴庆再并上静态表）：
     * [knownAreaNames] 恒含兴庆那张静态表，拿它比的话兴庆的区域在哪个校区都不算「外」。
     */
    @kotlin.concurrent.Volatile
    private var warmedAreaNames: Set<String> = emptySet()

    /**
     * 把一个校区所有楼层的区域名一次学完。
     *
     * 代价是每校区 2~4 个 JSON 请求，只在切校区后跑一次；顺带让翻楼层时区域标签
     * 立刻就有，不用等那一层的请求回来。
     */
    suspend fun warmCampusAreas(campus: LibraryCampus) {
        if (warmedCampus == campus) return
        // 换校区预热：上一个校区的结论先作废，这次没学全就保持「不知道」
        warmedCampus = null
        warmedAreaNames = emptySet()
        val names = mutableSetOf<String>()
        var complete = true
        for (floor in campus.floorCodes) {
            try {
                names += getFloorAreas(floor).values
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                e.rethrowIfInterrupted()
                // 有一层没拉到就不算预热完：拿缺了一层的名单判外校区，会把本校区那层的换座误拦下
                complete = false
                Log.w(TAG, "warmCampusAreas(${campus.displayName}): floor $floor failed", e)
            }
        }
        if (!complete) return
        warmedAreaNames = names
        warmedCampus = campus
        Log.d(TAG, "warmCampusAreas(${campus.displayName}): ${names.size} areas")
    }

    /**
     * 这个区域名**确定**不属于当前校区吗？
     *
     * 只有预热完成后才会给出 true——没预热就说"不认识"，那是在拿无知当证据。
     * 用于拦下跨校区换座：预约绑在账号的 rplace 上，换到另一个校区的座位服务端
     * 不会照办，只会把请求晾在那儿直到超时。
     */
    fun isForeignArea(areaName: String?): Boolean {
        val campus = warmedCampus
        if (areaName.isNullOrBlank() || campus == null) return false
        val own = if (campus == LibraryCampus.XINGQING) warmedAreaNames + AREA_MAP.keys else warmedAreaNames
        return areaName !in own
    }

    /** 已知区域码：学到的 + 兴庆静态表。 */
    fun knownAreaCodes(): Set<String> = areaState.value.keys + AREA_MAP.values

    /** 已知区域中文名，用于从预约页面文本里认出「我预约在哪个区」。 */
    fun knownAreaNames(): Set<String> = areaState.value.values.map { it.name }.toSet() + AREA_MAP.keys

    fun areaNameOf(areaCode: String): String =
        areaState.value[areaCode]?.name ?: AREA_MAP_REVERSE[areaCode] ?: areaCode

    private fun floorCodeOf(areaCode: String): String? =
        areaState.value[areaCode]?.floor ?: AREA_FLOOR_CODES[areaCode]

    /** 区域所在的楼层码。要先 [warmCampusAreas] 或翻过那一层，否则只认得兴庆的静态表。 */
    fun floorOfArea(areaCode: String): String? = floorCodeOf(areaCode)

    /**
     * 拉一层的区域列表（码 → 中文名），顺带把 scount 更新掉。
     *
     * `qspace` **跟着账号当前校区走**：查别的校区之前必须先 [switchCampus]，
     * 否则拿回来的还是当前校区那几层。
     */
    suspend fun getFloorAreas(floorCode: String): Map<String, String> = floorSelection.withLock {
        require(IDENTIFIER.matches(floorCode))
        val (response, body) = executeWithReAuth(
            buildRequest("$BASE_URL/qspace?lang=zh&floor=$floorCode", ajax = true, referer = "$BASE_URL/seat/")
        )

        if (!response.isSuccessful) throw RuntimeException("楼层信息加载失败: HTTP ${response.code}")
        if (!looksLikeJson(body)) {
            Log.e(TAG, "qspace(floor=$floorCode) not JSON: ${body.redactBody(300)}")
            throw RuntimeException(unexpectedPage("图书馆楼层信息", response, body))
        }
        val json = AppJson.parseToJsonElement(body).jsonObject
        val result = linkedMapOf<String, String>()
        (json["sp"] as? JsonObject)?.let { sp ->
            for ((code, value) in sp) {
                if (code.isBlank()) continue
                val name = value.safeStringOrNull()?.takeIf { it.isNotBlank() } ?: continue
                result[code] = name
            }
        }
        areaState.update { it + result.mapValues { (_, name) -> Area(name, floorCode) } }
        parseAreaStats(json["scount"] as? JsonObject).let { stats ->
            cachedAreaStats = filterScount(stats, knownAreaCodes()).ifEmpty { cachedAreaStats }
        }
        Log.d(TAG, "getFloorAreas($floorCode): ${result.size} areas")
        if (result.isEmpty()) Log.w(TAG, "qspace(floor=$floorCode) empty: ${body.redactBody(600)}")
        return result
    }

    /**
     * 账号当前所在校区。解析 `/modify` 页 `select#rplace` 的选中项，认不出返回 null。
     */
    suspend fun getCurrentCampus(interactive: Boolean = true): LibraryCampus? = try {
        val (_, body) = executeWithReAuth(buildRequest("$BASE_URL/modify").copy(interactive = interactive))

        LibraryPages.selectedCampus(body)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        e.rethrowIfInterrupted()
        Log.w(TAG, "getCurrentCampus failed", e)
        null
    }

    /**
     * 切换账号校区。
     *
     * **这会改用户在图书馆系统里的个人资料**（`rplace` 是账号级字段，不是一次查询的参数），
     * 所以只能由用户在校区选择器里主动触发，不要在后台自动切。表单要把邮箱、电话原样回填
     * 再提交，少一个字段服务端会把它清空——切个校区顺手抹掉联系方式，用户是不会想到的。
     *
     * 返回 false 是**确定没切**（表单没拿到、学校明确拒绝）；提交那一发出错（超时、断网）时请求可能已经生效，
     * 抛异常交给调用方按「结果不明」处理（以学校实际校区为准）。
     */
    suspend fun switchCampus(campus: LibraryCampus, interactive: Boolean = true): Boolean = floorSelection.withLock {
        val (_, formHtml) = try {
            executeWithReAuth(buildRequest("$BASE_URL/modify").copy(interactive = interactive))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e.rethrowIfInterrupted()
            Log.w(TAG, "switchCampus: load /modify failed", e)
            return false
        }

        val fields = LibraryPages.campusForm(formHtml, campus)
        return if (fields == null) {
            Log.w(TAG, "switchCampus: incomplete /modify form")
            false
        } else {
            val req = LibraryRequest("$BASE_URL/modify", mapOf("Referer" to "$BASE_URL/modify"),
                fields.toList(), LibraryRequest.Mode.CHANGE, interactive = interactive)
            val resp = try {
                exchange(req)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                e.rethrowIfInterrupted()
                // 提交已经发出去了：学校可能已经切了。学到的区域不能再信，结果交给调用方去核实
                forgetCampusAreas()
                Log.w(TAG, "switchCampus: submit failed, outcome unknown", e)
                throw e
            }
            val ok = if (resp.code in 301..303) {
                forgetCampusAreas()
                val confirmed = getCurrentCampus(interactive) ?: throw IOException("未能确认学校登记的校区")
                confirmed == campus
            } else resp.isSuccessful

            // 提交完清掉学到的区域：换校区后区域码整套都变了，留着会把上个校区的
            // 区域混进列表。
            if (ok) forgetCampusAreas()
            ok
        }
    }

    private fun forgetCampusAreas() {
        areaState.value = emptyMap()
        cachedAreaStats = emptyMap()
        warmedCampus = null
        warmedAreaNames = emptySet()
    }

    /**
     * 座位接口的通用请求头。
     *
     * 注意这里**没有**设任何超时，走的是会话那份 `client` 的默认值（25-30s）。
     * 所以别在一条用户操作里串太多请求——换座那条链路曾经串到 7 个，
     * 撞上服务端不响应时，用户看到的就是等了好几分钟然后"超时"。
     */
    private fun buildRequest(
        url: String, ajax: Boolean = false, referer: String = "$BASE_URL/seat/",
        mode: LibraryRequest.Mode = LibraryRequest.Mode.READ,
    ): LibraryRequest = LibraryRequest(url, buildMap {
        put("Referer", referer)
        if (ajax) {
            put("X-Requested-With", "XMLHttpRequest")
            put("Accept", "application/json, text/javascript, */*; q=0.01")
        }
    }, mode = mode)

    private suspend fun executeWithReAuth(request: LibraryRequest): Pair<LibraryResponse, String> {
        val response = exchange(request)
        currentCoroutineContext().ensureActive()
        val body = response.text
        if (isRedirectedToLogin(body, response.url)) throw authExpired()
        return response to body
    }

    // ── 座位查询 ──

    private suspend fun loadFloorContext(areaCode: String): Map<String, AreaStats> {
        val floorCode = floorCodeOf(areaCode) ?: return emptyMap()
        val qspaceUrl = "$BASE_URL/qspace?lang=zh&floor=$floorCode"
        val (response, body) = executeWithReAuth(
            buildRequest(qspaceUrl, ajax = true, referer = "$BASE_URL/seat/")
        )
        val contentType = response.header("Content-Type")?.lowercase() ?: ""

        if (!response.isSuccessful) {
            throw RuntimeException("楼层信息加载失败: HTTP ${response.code}")
        }
        // 检查是否返回了 HTML 而非 JSON
        if (!looksLikeJson(body)) {
            Log.e(TAG, "qspace did not return JSON. ContentType=$contentType, body preview: ${body.redactBody(500)}")
            throw RuntimeException(unexpectedPage("图书馆楼层信息", response, body))
        }
        val json = AppJson.parseToJsonElement(body).jsonObject
        val stats = parseAreaStats(json["scount"] as? JsonObject)
        cachedAreaStats = filterScount(stats, knownAreaCodes())
        return cachedAreaStats
    }

    /** 解析 `scount`：`{区域码: [总数, 空位]}`；认不出的值取 0，缺数组的键跳过。 */
    private fun parseAreaStats(scountObj: JsonObject?): Map<String, AreaStats> {
        if (scountObj == null) return emptyMap()
        val result = mutableMapOf<String, AreaStats>()
        for ((key, value) in scountObj) {
            if (key.isBlank()) continue
            val arr = value as? JsonArray ?: continue
            if (arr.size >= 2) {
                result[key] = AreaStats(available = arr[1].safeInt(), total = arr[0].safeInt())
            }
        }
        return result
    }

    suspend fun getSeats(areaCode: String): SeatResult = floorSelection.withLock {
        require(IDENTIFIER.matches(areaCode))
        val response: LibraryResponse
        val body: String
        try {
            // The site stores the selected floor in session state. Mirror the browser's
            // HAR sequence: qspace(floor) -> qseat(area).
            loadFloorContext(areaCode)
            val floorCode = floorCodeOf(areaCode)
            val referer = if (floorCode != null) "$BASE_URL/qspace?lang=zh&floor=$floorCode"
                else "$BASE_URL/seat/"
            // 走会话的 fetch：命中登录页会自动重认证并重放，
            // 仍失败则抛会话失效异常（[SessionExpiredException]；由共享的 LibraryScreen 捕获触发静默重登）。
            val (resp, respBody) = executeWithReAuth(
                buildRequest("$BASE_URL/qseat?sp=$areaCode", ajax = true, referer = referer)
            )
            response = resp
            body = respBody

        } catch (e: SessionExpiredException) {
            throw e   // 透传给 UI 层做静默重登，不要降级成普通错误
        } catch (e: IOException) {
            e.rethrowIfInterrupted()
            Log.e(TAG, "getSeats network error", e)
            return SeatResult.Error(com.xjtu.toolbox.error.FriendlyError.of(e, "加载座位"))
        } catch (e: Exception) {
            e.rethrowIfInterrupted()
            // 解析/响应异常（如 loadFloorContext 抛出的非 JSON），别伪装成网络问题
            Log.e(TAG, "getSeats failed", e)
            return SeatResult.Error(com.xjtu.toolbox.error.FriendlyError.of(e, "加载座位信息"))
        }

        val finalUrl = response.url
        Log.d(TAG, "qseat: code=${response.code}, url=${finalUrl.redactUrl()}, len=${body.length}")

        if (isRedirectedToLogin(body, finalUrl))
            return SeatResult.AuthError("认证已失效")
        if (!response.isSuccessful || body.length < 10)
            return SeatResult.Error("服务器返回异常")

        // 若服务器没返回 JSON（错误页/登录页），说明这次查询没拿到数据
        val contentType = response.header("Content-Type")?.lowercase() ?: ""
        if (!looksLikeJson(body)) {
            Log.e(TAG, "qseat did not return JSON. ContentType=$contentType, body preview: ${body.redactBody(500)}")
            return SeatResult.Error(unexpectedPage("图书馆", response, body))
        }

        try {
            val json = AppJson.parseToJsonElement(body).jsonObject

            // 解析 scount（全局区域统计）
            val statsMap = parseAreaStats(json["scount"] as? JsonObject)
            cachedAreaStats = filterScount(statsMap, knownAreaCodes()).ifEmpty { cachedAreaStats }
            Log.d(TAG, "scount: ${cachedAreaStats.size} areas open")

            // 解析 seat 对象
            val seatObj = json["seat"] as? JsonObject
            if (seatObj == null || seatObj.isEmpty()) {
                return SeatResult.Success(emptyList(), cachedAreaStats)
            }

            val seatList = mutableListOf<SeatInfo>()
            for ((seatId, value) in seatObj) {
                // 认不出的值当 -1（既不等于 0，也就不是空位）
                val status = value.safeInt(-1)
                seatList.add(SeatInfo(seatId, status == 0))
            }

            seatList.sortWith(compareBy<SeatInfo>(
                { it.seatId.firstOrNull { c -> c.isLetter() } ?: ' ' },
                { it.seatId.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
            ))

            Log.d(TAG, "seats: ${seatList.size} total, ${seatList.count { it.available }} avail")
            return SeatResult.Success(seatList, cachedAreaStats)
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "JSON parse error", e)
            return SeatResult.Error("座位数据格式异常，请稍后再试")
        }
    }

    // ── 平面图 ──

    /**
     * 区域平面图上每个座位的位置和实时状态（`/qseatuist`，学校网页版 `/seatui` 用的同一份）。
     * 和 [getSeats] 一样要先 `qspace` 把楼层存进会话。
     */
    suspend fun getSeatLayout(areaCode: String): SeatLayout = floorSelection.withLock {
        require(IDENTIFIER.matches(areaCode))
        loadFloorContext(areaCode)
        val referer = floorCodeOf(areaCode)?.let { "$BASE_URL/qspace?lang=zh&floor=$it" } ?: "$BASE_URL/seat/"
        val (response, body) = executeWithReAuth(
            buildRequest("$BASE_URL/qseatuist?sp=$areaCode", ajax = true, referer = referer)
        )

        if (!response.isSuccessful) throw RuntimeException("平面图数据加载失败: HTTP ${response.code}")
        if (!looksLikeJson(body)) {
            Log.e(TAG, "qseatuist not JSON: ${body.redactBody(300)}")
            throw RuntimeException(unexpectedPage("图书馆平面图", response, body))
        }
        return LibraryPages.parseSeatLayout(body)
    }

    /**
     * 平面图图片原始字节（`/static/images/ui10/<name>`）。不存在或不是图片返回 null。
     * 不走 [executeWithReAuth]：那条路会把响应体按字符串读掉。
     */
    suspend fun getPlanImage(name: String): ByteArray? = try {
        require(IMAGE_NAME.matches(name))
        val req = buildRequest("$BASE_URL/static/images/ui10/$name", referer = "$BASE_URL/seatui/",
            mode = LibraryRequest.Mode.IMAGE)
        val response = exchange(req)
        response.bytes.takeIf { response.isSuccessful && it.size > 4 && (isJpeg(it) || isPng(it)) }
    } catch (e: SessionExpiredException) {
        throw e
    } catch (e: Exception) {
        e.rethrowIfInterrupted()
        Log.w(TAG, "plan image $name failed: ${e.message}")
        null
    }

    suspend fun seatAvailability(qr: LibrarySeatQr): LibrarySeatStatus {
        val (response, html) = executeWithReAuth(buildRequest(BASE_URL + qr.availabilityPath()))
        if (!response.isSuccessful) throw IOException("座位状态查询失败：HTTP ${response.code}")
        return LibrarySeatPage.checked(html)
    }

    private fun bookingPage(url: String): Boolean =
        url.substringBefore('?').removePrefix(BASE_URL).let { it == "/my/" || it == "/seat/my/" || it == "/seat/my" }

    // ── 预约座位（带详细原因） ──

    /**
     * 预约座位。如果已有预约，系统会返回换座确认页面 → 自动确认换座。
     * @param autoSwap 是否自动确认换座（默认 true）
     */
    suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean = true): BookResult = floorSelection.withLock {
        if (!IDENTIFIER.matches(seatId) || !IDENTIFIER.matches(areaCode)) return BookResult(false, "座位标识无效")
        val url = "$BASE_URL/seat/?kid=$seatId&sp=$areaCode"
        val response: LibraryResponse
        val html: String
        try {
            // 走 executeWithReAuth：命中登录页自动静默重登后重放，避免"预约失败：登录已失效"
            val (resp, respBody) = executeWithReAuth(buildRequest(url, mode = LibraryRequest.Mode.CHANGE))
            response = resp
            html = respBody

        } catch (e: SessionExpiredException) {
            return BookResult(false, "登录状态已失效，请退出图书馆页面后重新进入")
        } catch (e: Exception) {
            e.rethrowIfInterrupted()
            return BookResult(false, com.xjtu.toolbox.error.FriendlyError.of(e, "预约"))
        }

        val finalUrl = response.url
        val landing = when {
            response.isSuccessful && bookingPage(finalUrl) -> finalUrl
            response.code in 301..303 -> response.header("Location")?.takeIf(::bookingPage)
            else -> null
        }
        if (landing != null) {
            val booking = fetchMyBooking()
            if (LibraryPages.sameSeat(booking.getOrNull()?.seatId.orEmpty(), seatId)) {
                return BookResult(true, "✓ 座位 $seatId 预约成功！", landing)
            }
            return BookResult(false, "预约请求已发出，暂未确认座位，请以「我的预约」为准", landing)
        }

        // 已有预约时，使用 /updateseat/ 端点直接换座（HAR 验证的真实流程）
        if (autoSwap) {
            val bodyText = HtmlDom.parseBody(html).text()
            if ("已有预约" in bodyText || "已预约" in bodyText || "换座" in bodyText
                || "已经预约" in bodyText || "存在预约" in bodyText) {
                Log.d(TAG, "bookSeat: existing booking detected, using /updateseat/ endpoint")
                return swapSeatLocked(seatId, areaCode)
            }
        }

        val reason = parseBookingFailure(html, response)
        return BookResult(false, reason, finalUrl)
    }

    /**
     * 动作前的页面预取。HAR(2026-06-14) 实证浏览器在换座/取消前的真实流程：
     *   1) 先 GET 动作所在页面（/updateseat/ 或 /my/）——动作请求的 Referer 必须是该页面，
     *      否则服务端拒绝（这是换座/取消「无效」的根因，**直连/校外都会发生**）；
     *   2) WebVPN 模式下再 GET `wengine-vpn/cookie?...&path=<page>` 拿 path 级代理 cookie（仅校外需要）。
     */
    /** GET 一个页面，并在 WebVPN 模式下补取该 path 的 wengine cookie。 */
    private suspend fun loadPageWithVpnCookie(path: String) {
        val resp = exchange(buildRequest("$BASE_URL$path"))
        if (resp.viaWebVpn) {
            val cookieUrl = "https://webvpn.xjtu.edu.cn/wengine-vpn/cookie" +
                "?method=get&host=rg.lib.xjtu.edu.cn&scheme=http&path=$path" +
                "&vpn_timestamp=${Clock.System.now().toEpochMilliseconds()}"
            exchange(buildRequest(cookieUrl, mode = LibraryRequest.Mode.PROXY_COOKIE))
        }
    }

    /**
     * 动作前完整复刻浏览器流程（HAR 2026-06-14 实证）：先看 /my/，再进入动作页面 [pagePath]。
     * 动作请求的 Referer 必须是该页面，否则服务端拒绝——这是换座/取消「无效」的根因，**直连/校外都会发生**。
     */
    private suspend fun preflight(pagePath: String) {
        try {
            loadPageWithVpnCookie("/my/")
            if (pagePath != "/my/") loadPageWithVpnCookie(pagePath)
        } catch (e: Exception) {
            e.rethrowIfInterrupted()
            Log.w(TAG, "图书馆预约准备失败", e)
        }
    }

    /**
     * 换座：复刻浏览器流程 GET /my/ → GET /updateseat/ → GET /updateseat/?kid=&sp=（Referer=/updateseat/）。
     * **以换座后的实际预约状态判定成功**，不再靠重定向/文案猜测。
     */
    suspend fun swapSeat(seatId: String, areaCode: String): BookResult = floorSelection.withLock {
        swapSeatLocked(seatId, areaCode)
    }

    private suspend fun swapSeatLocked(seatId: String, areaCode: String): BookResult {
        if (!IDENTIFIER.matches(seatId) || !IDENTIFIER.matches(areaCode)) return BookResult(false, "座位标识无效")
        val url = "$BASE_URL/updateseat/?kid=$seatId&sp=$areaCode"
        Log.d(TAG, "swapSeat: $url")
        preflight("/updateseat/")
        return try {
            try {
                executeWithReAuth(
                    buildRequest("$BASE_URL/qseat?sp=$areaCode", ajax = true, referer = "$BASE_URL/updateseat/")
                )
            } catch (e: Exception) {
                e.rethrowIfInterrupted()
            }
            val (resp, html) = executeWithReAuth(buildRequest(url, referer = "$BASE_URL/updateseat/", mode = LibraryRequest.Mode.CHANGE))

            val finalUrl = resp.url
            if (!resp.isSuccessful && resp.code !in 301..303) return BookResult(false, parseBookingFailure(html, resp), finalUrl)
            // 实测：换座后查询「我的预约」，座位号变成目标即真成功
            val checked = fetchMyBooking()
            if (checked.isFailure) {
                // 复核没查到 ≠ 换座没成：请求已经发出去了，不能报成失败让人以为还在原座
                return BookResult(false, "换座请求已发出，但没能确认结果，请以「我的预约」为准", finalUrl)
            }
            val booked = checked.getOrNull()?.seatId
            // 严格相等：以前用 contains 双向比，A01 和 A011 会被当成同一个座位，换座没成也报成功。
            if (booked != null && LibraryPages.sameSeat(booked, seatId)) BookResult(true, "✓ 已换座到 ${booked}！", finalUrl)
            else BookResult(false, "换座未生效${booked?.let { "（当前仍为 $it）" } ?: ""}：${parseBookingFailure(html)}", finalUrl)
        } catch (e: Exception) {
            e.rethrowIfInterrupted()
            if (e is SessionExpiredException)
                BookResult(false, "登录状态已失效，请退出图书馆页面后重新进入")
            else BookResult(false, com.xjtu.toolbox.error.FriendlyError.of(e, "换座"))
        }
    }

    private fun parseBookingFailure(html: String, response: LibraryResponse? = null): String =
        LibraryPages.bookingFailureReason(html)
            ?: if (isRedirectedToLogin(html, "")) "登录状态已失效"
            else "预约失败（未知原因${response?.let { " · " + pageClue(it, html) }.orEmpty()}）"

    // ── 我的预约 ──

    /** 当前预约；查不到（网络错、页面认不出）也返回 null。要区分这两种情况用 [fetchMyBooking]。 */
    suspend fun getMyBooking(): MyBookingInfo? = fetchMyBooking().getOrNull()

    /**
     * 当前预约。成功且值为 null 表示页面明确说了「没有预约」；
     * 所有候选地址都没给出能认的页面时返回失败——操作后复核不能把「没查到」当成「已取消」。
     */
    suspend fun fetchMyBooking(): Result<MyBookingInfo?> = LibraryBookingQuery.fetch(
        knownAreaNames = knownAreaNames(),
        read = { path ->
            val (response, html) = executeWithReAuth(buildRequest(BASE_URL + path, referer = "$BASE_URL/seat/"))
            if (!response.isSuccessful) throw IOException("预约查询失败：HTTP ${response.code}")
            LibraryBookingQuery.Page(html, response.url)
        },
        onRecognized = onMyPage,
    )

    /** 执行操作（签到/离馆/回馆/取消） */
    suspend fun executeAction(actionUrl: String): BookResult = floorSelection.withLock {
        val path = actionUrl.removePrefix(BASE_URL)
        val pagePath = path.substringBefore('?')
        val query = path.substringAfter('?', "").split('&')
        val action = query.singleOrNull { !it.startsWith("ri=") }
        val reservation = query.singleOrNull { it.startsWith("ri=") }
        val canonicalQuery = "$action&$reservation"
        if (!bookingPage(pagePath) || query.size != 2 || !ACTION_QUERY.matches(canonicalQuery)) {
            return BookResult(false, "无法识别预约操作")
        }
        val normalizedUrl = "$BASE_URL${pagePath.trimEnd('/')}/?$canonicalQuery"
        preflight(pagePath)
        try {
            val request = buildRequest(normalizedUrl, referer = "$BASE_URL$pagePath", mode = LibraryRequest.Mode.CHANGE)
            val (response, html) = executeWithReAuth(request)

            val finalUrl = response.url
            if (!response.isSuccessful && response.code !in 301..303) {
                return BookResult(false, parseBookingFailure(html, response), finalUrl)
            }
            Log.d(TAG, "action: url=${actionUrl.redactUrl()} finalUrl=${finalUrl.redactUrl()} len=${html.length}")

            val doc = HtmlDom.parseDocument(html)
            val bodyText = doc.selectFirst("body")?.text().orEmpty()
            val msg = LibraryPages.extractAlertText(doc)

            // 取消预约：以「我的预约是否已消失」为准判定，最可靠
            if (action == "cancel=1") {
                val after = fetchMyBooking()
                return when (LibraryPages.actionVerdict("取消预约", after.getOrNull(), fetched = after.isSuccess)) {
                    LibraryPages.ActionVerdict.DONE -> BookResult(true, msg.ifBlank { "✓ 已取消预约" }, finalUrl)
                    LibraryPages.ActionVerdict.NOT_DONE ->
                        BookResult(false, "取消未生效，当前仍为 ${after.getOrNull()?.seatId}。$msg", finalUrl)
                    LibraryPages.ActionVerdict.UNKNOWN -> BookResult(true, "已提交取消，状态以下方刷新结果为准", finalUrl)
                }
            }

            // 签到 / 离开 / 返回：以操作后「我的预约」页上还剩哪些按钮为准，不看落地页文案。
            val label = LibraryPages.labelOfActionUrl(normalizedUrl)
            val after = fetchMyBooking()
            val verdict = LibraryPages.actionVerdict(label, after.getOrNull(), fetched = after.isSuccess)
            Log.d(TAG, "action $label -> $verdict (body ${bodyText.redactBody(80)})")
            return when (verdict) {
                LibraryPages.ActionVerdict.DONE -> BookResult(true, msg.ifBlank { "✓ 已完成" }, finalUrl)
                LibraryPages.ActionVerdict.NOT_DONE -> BookResult(
                    false,
                    "未生效，当前状态：${after.getOrNull()?.statusText ?: "无预约"}" + msg.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty(),
                    finalUrl,
                )
                LibraryPages.ActionVerdict.UNKNOWN -> BookResult(true, "已提交，状态以下方刷新结果为准", finalUrl)
            }
        } catch (e: SessionExpiredException) {
            return BookResult(false, "登录状态已失效，请退出图书馆页面后重新进入")
        } catch (e: Exception) {
            e.rethrowIfInterrupted()
            return BookResult(false, com.xjtu.toolbox.error.FriendlyError.of(e, "操作"))
        }
    }
}

private fun Exception.rethrowIfInterrupted() {
    if (this is CancellationException || this is AccountSwitchedException) throw this
}
