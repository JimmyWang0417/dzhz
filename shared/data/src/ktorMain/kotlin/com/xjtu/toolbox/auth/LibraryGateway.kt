package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.LibraryPages
import com.xjtu.toolbox.library.LibraryRequest
import com.xjtu.toolbox.library.LibraryRequests
import com.xjtu.toolbox.library.LibraryResponse
import io.ktor.http.*

/** 仅将共享图书馆契约映射至已鉴权的学校网关。 */
internal class LibraryGateway(private val base: String, gatewayHost: String) {
    private val proxyOrigin = "https://$gatewayHost"

    fun request(call: LibraryRequest): CasRequest {
        val path = LibraryRequests.checkedPath(call, proxyOrigin)
        val prefix = if (call.mode == LibraryRequest.Mode.PROXY_COOKIE) proxyOrigin else base
        val headers = call.headers.mapValues { (name, value) ->
            if (name == HttpHeaders.Referrer) base + value.removePrefix(LibraryPages.BASE_URL) else value
        }
        return CasRequest(prefix + path, headers, form = call.form)
    }

    fun resolve(response: CasResponse, location: String): Url? {
        // WebVPN 可能保留未改写的站点根相对路径重定向。
        if (LibraryRequests.canRedirect(location)) return Url(base + location)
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
