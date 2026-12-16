package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

// Official campus gateway URL for the seat service. This is the fixed result of
// WebVpnUtil.getVpnUrl(LibraryPages.BASE_URL). The phone never sends credentials
// over HTTP or handles the WebVPN cookie. Login remains in the system WebView.
private const val LIBRARY = "https://webvpn.xjtu.edu.cn/http-8086/77726476706e69737468656265737421e2f00f902e322648741c9ce29d51367bae38"
private const val AUTH_REQUIRED = "请登录学校 WebVPN，在图书馆座位页面完成认证"
private val validFloors = LibraryCampus.entries.flatMap { it.floorCodes }.toSet()
private val areaCodePattern = Regex("[a-zA-Z0-9]{1,64}")

internal class PhoneLibrary : LibrarySource {
    override val canBook = false
    override val hasSeatPlan = true
    private var current: LibraryCampus? = null
    private var stats = emptyMap<String, AreaStats>()
    private var labels = LibraryQrArea.entries.associate { it.code to it.areaLabel }
    private var floors = LibraryQrArea.entries.associate { it.code to it.floorCode }
    private val session = Mutex()

    suspend fun authenticate() {
        Host.call("login", "$LIBRARY/seat/")
        current = identify()
    }

    private suspend fun request(path: String): String {
        val html = try { Host.call("http", LIBRARY + path) }
        catch (_: TimeoutCancellationException) { error("图书馆连接超时，请稍后重试") }
        catch (e: HostError) {
            if (e.message.orEmpty().contains("登录")) error(AUTH_REQUIRED)
            throw e
        }
        if ("id=\"loginForm\"" in html || "name=\"execution\"" in html) error(AUTH_REQUIRED)
        return html
    }

    private suspend fun identify(): LibraryCampus? {
        val html = request("/modify")
        val select = Regex("""<select[^>]*\bid=['"]rplace['"][^>]*>([\s\S]*?)</select>""")
            .find(html)?.groupValues?.get(1) ?: error(AUTH_REQUIRED)
        val option = Regex("""<option\b[^>]*\bselected\b[^>]*>""").find(select)?.value ?: return null
        return LibraryCampus.byId(Regex("""\bvalue=['"]([^'"]+)['"]""").find(option)?.groupValues?.get(1))
    }

    override suspend fun campus(): LibraryCampus? = session.withLock {
        try { current = identify() }
        catch (e: Exception) {
            if (e.message != AUTH_REQUIRED) throw e
            authenticate()
        }
        current
    }

    private suspend fun json(path: String): JsonObject {
        val body = request(path)
        if (!body.trimStart().startsWith('{')) error(AUTH_REQUIRED)
        val data = AppJson.parseToJsonElement(body).jsonObject
        val counts = (data["scount"] as? JsonObject)?.mapNotNull { (code, value) ->
            val count = value as? JsonArray ?: return@mapNotNull null
            if (count.size < 2) return@mapNotNull null
            val total = count[0].safeInt(-1)
            val available = count[1].safeInt(-1)
            if (available !in 0..total) null else code to AreaStats(available, total)
        }?.toMap()
        if (!counts.isNullOrEmpty()) stats = counts
        return data
    }

    private suspend fun floor(code: String): Map<String, String> {
        require(code in validFloors)
        val areas = json("/qspace?lang=zh&floor=$code")["sp"] as? JsonObject ?: error("未能读取图书馆区域")
        val names = areas.mapNotNull { (id, value) ->
            if (!areaCodePattern.matches(id)) return@mapNotNull null
            value.safeStringOrNull()?.takeIf(String::isNotBlank)?.let { id to it }
        }.toMap()
        labels = labels + names
        floors = floors + names.keys.associateWith { code }
        return names
    }

    override suspend fun areas(floorCode: String) = session.withLock { floor(floorCode) }

    // qspace selects the active floor in the server session. Prevent concurrent
    // floor previews from switching the floor between qspace and qseat.
    private suspend fun queryArea(areaCode: String, layout: Boolean): JsonObject = session.withLock {
        require(areaCodePattern.matches(areaCode))
        val selectedFloor = floors[areaCode] ?: error("未知阅览区")
        check(areaCode in floor(selectedFloor)) { "该阅览区不属于当前校区" }
        json(if (layout) "/qseatuist?sp=$areaCode" else "/qseat?sp=$areaCode")
    }

    override suspend fun seats(areaCode: String): SeatResult {
        val rows = queryArea(areaCode, false)["seat"] as? JsonObject ?: error("未能识别座位列表")
        val list = rows.map { (id, value) -> SeatInfo(id, value.safeInt(-1) == 0) }
            .sortedWith(compareBy({ it.seatId.firstOrNull(Char::isLetter) ?: ' ' },
                { it.seatId.filter(Char::isDigit).toIntOrNull() ?: 0 }))
        return SeatResult.Success(list, stats)
    }

    override suspend fun seatLayout(areaCode: String) = SeatLayout(queryArea(areaCode, true).mapNotNull { (id, value) ->
        if (id.isBlank() || id == "cancel" || id == "spacecancel") return@mapNotNull null
        val fields = value as? JsonArray ?: return@mapNotNull null
        if (fields.size < 4) return@mapNotNull null
        val numbers = fields.take(4).map { it.safeStringOrNull()?.toFloatOrNull()?.takeIf(Float::isFinite) ?: return@mapNotNull null }
        val (x, y, w, h) = numbers
        if (w <= 0 || h <= 0) return@mapNotNull null
        val state = if (fields.size == 4) PlanSeat.FREE else fields[4].safeInt(PlanSeat.CANCELLED)
        PlanSeat(id, x, y, w, h, state)
    })

    // The shared renderer has vector plans for all 33 catalogued areas. No JPEG
    // transfer is required. In particular, never invent coordinates or live status.
    override suspend fun planBase(areaCode: String): ByteArray? = null
    override suspend fun planTiles(areaCode: String) = emptyMap<Int, ByteArray>()

    override suspend fun myBooking(): Result<MyBookingInfo?> = try {
        val html = request("/my/")
        val card = Regex("""<div\b[^>]*class=["']well["'][^>]*>""").find(html)
        if (card == null) {
            check("notwell" in html || listOf("暂无预约", "没有预约", "无预约").any { it in html }) { "未能确认当前预约" }
            Result.success(null)
        } else {
            val part = html.substring(card.range.last + 1).substringBefore("notwell")
            val line = Regex("""<hr\b[^>]*>([^<]+)""").find(part)?.groupValues?.get(1)
                ?.replace("&nbsp;", " ")?.replace('\u00a0', ' ')?.trim() ?: error("未能读取预约位置")
            check(' ' in line)
            val status = Regex("""<h3>\s*([^<]+)</h3>""").find(part)?.groupValues?.get(1)?.trim()
            Result.success(MyBookingInfo(line.substringAfterLast(' '), line.substringBeforeLast(' ').trim(), status, emptyMap()))
        }
    } catch (e: CancellationException) { throw e }
      catch (e: Exception) { Result.failure(e) }

    override suspend fun seatAvailability(qr: LibrarySeatQr): LibrarySeatStatus {
        val seat = (seats(qr.areaCode) as? SeatResult.Success)?.seats?.find { it.seatId == qr.seat }
            ?: return LibrarySeatStatus.NotFound
        return LibrarySeatStatus.Known(if (seat.available) "座位空闲" else "座位已用")
    }

    override fun areaStats() = stats
    override fun areaNameOf(areaCode: String) = labels[areaCode] ?: areaCode
    override fun floorOfArea(areaCode: String) = floors[areaCode]
    override fun isForeignArea(areaName: String?): Boolean {
        val campus = current ?: return false
        val candidates = LibraryQrArea.entries.filter { it.areaLabel == areaName || it.displayName == areaName }
        return candidates.isNotEmpty() && candidates.none { it.campus == campus }
    }
    override suspend fun warmCampusAreas(campus: LibraryCampus) = Unit // Catalogue preloaded from LibraryQrArea.
    override suspend fun switchCampus(campus: LibraryCampus) = current == campus
    override fun restoreCampus(campus: LibraryCampus, onRestored: () -> Unit) = onRestored()
    override suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean) = BookResult(false, "仅可查询座位")
    override suspend fun swapSeat(seatId: String, areaCode: String) = BookResult(false, "仅可查询座位")
    override suspend fun action(actionUrl: String) = BookResult(false, "仅可查询座位")
}
