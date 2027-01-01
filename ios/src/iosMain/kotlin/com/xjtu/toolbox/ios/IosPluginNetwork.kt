@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.ios

import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.plugin.PluginRepoUrlParser
import io.ktor.http.Url
import kotlin.coroutines.resume
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.value
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.addrinfo
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6

// Check each explicit request and redirect. NSURLSession still resolves the original TLS hostname
// independently, so this preflight does not pin the socket to an address or prevent DNS rebinding.
internal suspend fun checkedIosPluginUrl(
    raw: String,
    resolve: suspend (String) -> Boolean = ::resolvesOnlyToPublicAddresses,
): String {
    val url = Url(raw)
    if (url.protocol.name != "https" || url.host.isBlank() || !resolve(url.host)) {
        throw IOException(IosStrings.current.pluginsCatalogInvalidUrl)
    }
    return raw
}

private suspend fun resolvesOnlyToPublicAddresses(host: String): Boolean =
    withTimeoutOrNull(10_000L) {
        suspendCancellableCoroutine<Boolean> { waiter ->
            // getaddrinfo is blocking. Do not hold the main thread or the caller after cancellation.
            dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0uL)) {
                if (waiter.isActive) waiter.resume(checkIosPluginAddresses(host))
            }
        }
    } ?: false

internal fun checkIosPluginAddresses(host: String): Boolean = memScoped {
    val result = alloc<CPointerVar<addrinfo>>()
    result.value = null
    if (getaddrinfo(host, null, null, result.ptr) != 0) return@memScoped false
    val head = result.value ?: return@memScoped false
    try {
        var entry = result.value
        while (entry != null) {
            val info = entry.pointed
            val address = info.ai_addr ?: return@memScoped false
            val bytes = when (info.ai_family) {
                AF_INET -> {
                    if (info.ai_addrlen.toLong() < sizeOf<sockaddr_in>()) return@memScoped false
                    address.reinterpret<sockaddr_in>().pointed.sin_addr.ptr.reinterpret<ByteVar>().readBytes(4)
                }
                AF_INET6 -> {
                    if (info.ai_addrlen.toLong() < sizeOf<sockaddr_in6>()) return@memScoped false
                    address.reinterpret<sockaddr_in6>().pointed.sin6_addr.ptr.reinterpret<ByteVar>().readBytes(16)
                }
                else -> return@memScoped false
            }
            if (!PluginRepoUrlParser.isPublicAddress(bytes)) return@memScoped false
            entry = info.ai_next
        }
        true
    } finally {
        freeaddrinfo(head)
    }
}
