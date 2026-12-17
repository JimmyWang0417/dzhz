package com.xjtu.toolbox.library

data class LibraryRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val form: List<Pair<String, String>>? = null,
    val mode: Mode = Mode.READ,
    val interactive: Boolean = true,
) {
    enum class Mode { READ, CHANGE, PROXY_COOKIE, IMAGE }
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
