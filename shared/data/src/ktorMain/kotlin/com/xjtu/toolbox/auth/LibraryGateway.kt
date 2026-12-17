package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibraryRequest
import com.xjtu.toolbox.library.LibraryResponse
import io.ktor.http.*

/** Maps only the shared library contracts to the existing authenticated gateway. */
internal class LibraryGateway(private val base: String, private val gatewayHost: String) {
    private val read = Regex("""(?:/modify/?|/my/?|/seat/(?:my/?)?|/updateseat/|/seatui/|/qspace\?lang=zh&floor=[A-Za-z0-9_-]{1,64}|/qseat(?:uist)?\?sp=[A-Za-z0-9_-]{1,64}|/qavail/\?seat=[A-Za-z0-9_-]{1,32}&sp=[A-Za-z0-9_-]{1,32})""")
    private val write = Regex("""(?:/(?:seat|updateseat)/\?kid=[A-Za-z0-9_-]{1,64}&sp=[A-Za-z0-9_-]{1,64}|/(?:seat/)?my/\?(?:cancel|firstruguan|midleave|midreturn)=1&ri=[0-9]{1,32})""")
    private val images = Regex("""/static/images/ui10/[A-Za-z0-9_-]{1,65}\.(?:jpg|jpeg|png)""")
    private val proxyCookie = Regex("""/wengine-vpn/cookie\?method=get&host=rg\.lib\.xjtu\.edu\.cn&scheme=http&path=/(?:my/|seat/my/|seat/my|updateseat/)&vpn_timestamp=[0-9]{1,16}""")

    fun request(call: LibraryRequest): CasRequest {
        val origin = LibraryPages.BASE_URL
        val path = call.url.removePrefix(origin)
        val mode = call.mode
        val target = when (mode) {
            LibraryRequest.Mode.READ -> {
                require(call.form == null && read.matches(path))
                base + path
            }
            LibraryRequest.Mode.CHANGE -> {
                val fields = call.form
                if (fields == null) require(write.matches(path))
                else require(path == "/modify" && fields.size == 5 &&
                    fields.map { it.first }.toSet() == setOf("csrf_token", "email", "tel", "rplace", "subit"))
                base + path
            }
            LibraryRequest.Mode.IMAGE -> {
                require(call.form == null && images.matches(path))
                base + path
            }
            LibraryRequest.Mode.PROXY_COOKIE -> {
                val cookiePath = call.url.removePrefix("https://$gatewayHost")
                require(call.form == null && proxyCookie.matches(cookiePath))
                "https://$gatewayHost$cookiePath"
            }
        }
        val headers = call.headers.mapValues { (name, value) ->
            when (name) {
                "Referer" -> {
                    val referer = value.removePrefix(origin)
                    require(read.matches(referer))
                    base + referer
                }
                "Accept" -> value.also { require(it == "application/json, text/javascript, */*; q=0.01") }
                "X-Requested-With" -> value.also { require(it == "XMLHttpRequest") }
                else -> error("图书馆请求头无效")
            }
        }
        return CasRequest(target, headers, form = call.form)
    }

    fun resolve(response: CasResponse, location: String): Url? {
        // WebVPN may leave a service-root-relative redirect unwrapped.
        if (read.matches(location) || images.matches(location)) return Url(base + location)
        return response.casUrl.casResolve(location)
    }

    fun libraryUrl(url: Url): String? {
        if (url.user != null || url.password != null || url.fragment.isNotEmpty()) return null
        val raw = url.toString()
        return when {
            raw.startsWith("$base/") -> LibraryPages.BASE_URL + raw.removePrefix(base)
            raw.startsWith("${LibraryPages.BASE_URL}/") -> raw
            else -> null
        }
    }

    fun response(response: CasResponse, redirect: Url?, mode: LibraryRequest.Mode): LibraryResponse {
        val image = mode == LibraryRequest.Mode.IMAGE
        return LibraryResponse(
            libraryUrl(response.casUrl) ?: response.casUrl.toString(),
            response.code,
            if (image) "" else response.casText(),
            if (image) response.casBytes() else byteArrayOf(),
            viaWebVpn = true,
        ) { name -> if (name == HttpHeaders.Location) redirect?.let(::libraryUrl)
                    else response.casHeader(name) }
    }
}
