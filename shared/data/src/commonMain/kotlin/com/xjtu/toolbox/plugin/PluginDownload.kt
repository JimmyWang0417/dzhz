// l10n-ignore-file
package com.xjtu.toolbox.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException

/** 流式落盘与内存有界读取共用同一压缩包体积上限。 */
const val MAX_PLUGIN_DOWNLOAD_BYTES = MAX_PACKAGE_BYTES + 8L * 1024 * 1024

fun checkPluginDownloadSize(size: Long) {
    if (size > MAX_PLUGIN_DOWNLOAD_BYTES) throw IOException("插件包大得离谱，已停止下载")
}

/** 在该回调完成摘要校验前，临时存储归传输层所有。 */
suspend fun <T> MarketEntry.downloadVerified(
    fetch: suspend (url: String, limit: Long) -> T,
    digest: (T) -> String,
    discard: (T) -> Unit,
): T {
    require(sha256.matches(Regex("[0-9a-f]{64}"))) { "目录里这个插件没给 sha256，不能安装" }
    var last: Exception? = null
    for (url in listOf(download) + mirrors) {
        currentCoroutineContext().ensureActive()
        try {
            val candidate = fetch(url, MAX_PLUGIN_DOWNLOAD_BYTES)
            var accepted = false
            try {
                currentCoroutineContext().ensureActive()
                if (digest(candidate) != sha256) throw IOException("插件包校验不符，可能被篡改或目录过期")
                currentCoroutineContext().ensureActive()
                accepted = true
                return candidate
            } finally {
                if (!accepted) discard(candidate)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            last = failure
        }
    }
    throw last ?: IOException("下载失败")
}
