package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.library.LibraryPages.BASE_URL
import com.xjtu.toolbox.library.LibraryRequest.Mode
import com.xjtu.toolbox.webvpn.WebVpnUrl

data class LibraryRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val form: List<Pair<String, String>>? = null,
    val mode: Mode = Mode.READ,
    val interactive: Boolean = true,
) {
    enum class Mode { READ, CHANGE, PROXY_COOKIE, IMAGE }
}

/** Names from showConfirmModal differ from the actual query parameters. */
internal enum class LibraryAction(val parameter: String, val label: String, vararg val names: String) {
    CANCEL("cancel", "取消预约", "cancel"),
    ARRIVE("firstruguan", "入馆签到", "ruguan1"),
    LEAVE("midleave", "中途离开", "leave", "midleave"),
    RETURN("midreturn", "中途返回", "return", "midreturn");

    fun path(page: String, id: String) = "${page.trimEnd('/')}/?$parameter=1&ri=$id"
}

/** Builds requests for LibraryService and checks reconstructed requests (including redirects)
 * against those same operations. A GET is not necessarily a read on this site. */
internal object LibraryRequests {
    const val MODIFY = "/modify"
    const val MY = "/my/"
    const val SWAP = "/updateseat/"
    private const val SEAT = "/seat/"
    private const val PLAN = "/seatui/"
    private const val IMAGES = "/static/images/ui10/"
    private const val ACCEPT = "application/json, text/javascript, */*; q=0.01"
    private const val PROXY = WebVpnUrl.GATEWAY_ORIGIN
    private const val TIMESTAMP = "&vpn_timestamp="
    val bookingPages = listOf(MY, "/seat/my/", "/seat/my")
    private val pages = bookingPages + listOf(MODIFY, "$MODIFY/", "/my", SEAT, SWAP, PLAN)
    private val proxyPages = bookingPages + SWAP
    val identifier = Regex("[A-Za-z0-9_-]{1,64}")
    private val reservation = Regex("[0-9]{1,32}")
    private val timestamp = Regex("[0-9]{1,16}")
    val imageName = Regex("""[A-Za-z0-9_-]{1,65}\.(?:jpg|jpeg|png)""")

    private fun build(
        path: String, referer: String = SEAT, mode: Mode = Mode.READ, ajax: Boolean = false,
        form: List<Pair<String, String>>? = null, interactive: Boolean = true,
    ) = LibraryRequest(
        (if (mode == Mode.PROXY_COOKIE) PROXY else BASE_URL) + path,
        buildMap {
            put("Referer", BASE_URL + referer)
            if (ajax) {
                put(CasRequest.AJAX_HEADER.first, CasRequest.AJAX_HEADER.second)
                put("Accept", ACCEPT)
            }
        }, form, mode, interactive,
    )

    fun page(path: String, interactive: Boolean = true): LibraryRequest {
        require(path in pages)
        return build(path, interactive = interactive)
    }

    fun modify(fields: Map<String, String>, interactive: Boolean): LibraryRequest {
        require(fields.keys == LibraryPages.campusFields)
        return build(MODIFY, MODIFY, Mode.CHANGE, form = fields.toList(), interactive = interactive)
    }

    private fun floorPath(code: String) = "/qspace?lang=zh&floor=$code"
    private fun seatsPath(area: String, plan: Boolean) = if (plan) "/qseatuist?sp=$area" else "/qseat?sp=$area"
    fun floor(code: String): LibraryRequest {
        require(identifier.matches(code))
        return build(floorPath(code), ajax = true)
    }

    fun seats(area: String, floor: String? = null, plan: Boolean = false, swap: Boolean = false): LibraryRequest {
        require(identifier.matches(area) && (floor == null || identifier.matches(floor)))
        val referer = if (swap) SWAP else floor?.let(::floorPath) ?: SEAT
        return build(seatsPath(area, plan), referer, ajax = true)
    }

    fun availability(qr: LibrarySeatQr) = build(qr.availabilityPath())

    fun image(name: String): LibraryRequest {
        require(imageName.matches(name))
        return build(IMAGES + name, PLAN, Mode.IMAGE)
    }

    fun seatChange(seat: String, area: String, swap: Boolean = false): LibraryRequest? {
        if (!identifier.matches(seat) || !identifier.matches(area)) return null
        val page = if (swap) SWAP else SEAT
        return build("$page?kid=$seat&sp=$area", page, Mode.CHANGE)
    }

    class Action(val page: String, val operation: LibraryAction, val request: LibraryRequest)

    fun action(url: String): Action? {
        val page = url.substringBefore('?').removePrefix(BASE_URL)
        if (page !in bookingPages) return null
        val fields = url.substringAfter('?', "").split('&')
        if (fields.size != 2) return null
        val id = fields.singleOrNull { it.startsWith("ri=") }?.removePrefix("ri=") ?: return null
        if (!reservation.matches(id)) return null
        val op = LibraryAction.entries.singleOrNull { "${it.parameter}=1" in fields } ?: return null
        return Action(page, op, build(op.path(page, id), page, Mode.CHANGE))
    }

    private fun cookiePath(page: String, time: String): String {
        val host = BASE_URL.substringAfter("://").substringBefore(':')
        return "/wengine-vpn/cookie?method=get&host=$host&scheme=${BASE_URL.substringBefore(':')}&path=$page$TIMESTAMP$time"
    }

    fun proxyCookie(page: String, time: Long): LibraryRequest {
        require(page in proxyPages && timestamp.matches(time.toString()))
        return build(cookiePath(page, time.toString()), mode = Mode.PROXY_COOKIE)
    }

    private fun isRead(path: String): Boolean {
        if (path in pages) return true
        val id = path.substringAfterLast('=')
        if (identifier.matches(id) &&
            (path == floorPath(id) || path == seatsPath(id, false) || path == seatsPath(id, true))) return true
        if (!path.startsWith('/')) return false
        return parseLibrarySeatQr(BASE_URL + path)?.availabilityPath() == path
    }

    private fun isImage(path: String) = path.startsWith(IMAGES) && imageName.matches(path.removePrefix(IMAGES))
    fun canRedirect(path: String) = isRead(path) || isImage(path)

    private fun isChange(path: String, form: List<Pair<String, String>>?): Boolean {
        if (form != null) return path == MODIFY && form.size == LibraryPages.campusFields.size &&
            form.map { it.first }.toSet() == LibraryPages.campusFields
        val page = path.substringBefore('?')
        if (page in bookingPages) return action(path)?.request?.url == BASE_URL + path
        if (page != SEAT && page != SWAP) return false
        val seat = path.substringAfter('=').substringBefore('&')
        val area = path.substringAfterLast('=')
        return seatChange(seat, area, page == SWAP)?.url == BASE_URL + path
    }

    fun checkedPath(call: LibraryRequest, proxyOrigin: String = PROXY): String {
        val path = call.url.removePrefix(if (call.mode == Mode.PROXY_COOKIE) proxyOrigin else BASE_URL)
        require(call.form == null || call.mode == Mode.CHANGE)
        require(when (call.mode) {
            Mode.READ -> isRead(path)
            Mode.IMAGE -> isImage(path)
            Mode.CHANGE -> isChange(path, call.form)
            Mode.PROXY_COOKIE -> {
                val time = path.substringAfterLast(TIMESTAMP, "")
                timestamp.matches(time) && proxyPages.any { path == cookiePath(it, time) }
            }
        })
        for ((name, value) in call.headers) require(when (name) {
            "Referer" -> isRead(value.removePrefix(BASE_URL))
            "Accept" -> value == ACCEPT
            CasRequest.AJAX_HEADER.first -> CasRequest.isAjaxHeader(name, value)
            else -> false
        })
        return path
    }
}

class LibraryResponse(
    val url: String,
    val code: Int,
    val text: String,
    val bytes: ByteArray = byteArrayOf(),
    val viaWebVpn: Boolean = com.xjtu.toolbox.webvpn.WebVpnUrl.isWebVpnUrl(url),
    private val headers: (String) -> String? = { null },
) {
    val isSuccessful: Boolean get() = code in 200..299
    fun header(name: String): String? = headers(name)
}
