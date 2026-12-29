package com.xjtu.toolbox.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 把一个安装包下到 [partial]：断了接着下，换线路也接着下（同一个包，内容由 SHA-256 保证）。
 *
 * [partial] 在失败和取消后都留着，下次从它的末尾继续；只有内容不对（校验不过、不是安装包）才删掉重来。
 */
internal class PackageFetch(
    private val partial: File,
    private val sha256: String,
    /** 建一次请求；PR 测试包在这里带上 GitHub 登录。 */
    private val newCall: (Request) -> Call,
    /** 每次发请求前问一次，不该下了就抛异常（提前下载只走 Wi-Fi）。 */
    private val beforeRequest: () -> Unit = {},
    /** 服务器拒绝时的说法；返回 null 用默认的。 */
    private val refusal: (code: Int) -> String? = { null },
    private val onProgress: (Float) -> Unit,
) {
    /** 依次试各条线路；网断了等一会儿再来，最多 [rounds] 轮。 */
    suspend fun run(urls: List<String>, rounds: Int = ROUNDS) {
        if (complete()) return
        var last: Exception? = null
        for (round in 0 until rounds) {
            if (round > 0) delay(RETRY_DELAY_MS * round)
            var offline = false
            for (url in urls) {
                try {
                    fetchVerified(url)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    last = e
                    // 只有断网值得再来一轮；被拒绝、包不对，等一会儿也一样
                    offline = offline || e is IOException
                }
            }
            if (!offline) break
        }
        throw last ?: IllegalStateException(AppStrings.current.updateNoDownloadUrl)
    }

    private fun complete(): Boolean = partial.isFile && partial.length() > 0 && sha256Hex(partial) == sha256

    private suspend fun fetchVerified(url: String) {
        val resumed = fetch(url)
        val problem = when {
            !looksLikeApk(partial) -> AppStrings.current.updateInvalidApk
            sha256Hex(partial) != sha256 -> AppStrings.current.updateSha256Failed
            else -> return
        }
        partial.delete()
        if (!resumed) error(problem)
        // 接着旧的一截下出来的不对：可能是那一截坏了，这条线路从头再下一次
        fetchVerified(url)
    }

    /** 返回这次是不是接着上次的内容下的。取消时立刻断开连接，网络卡住也不等读超时。 */
    private suspend fun fetch(url: String): Boolean = attempt(url)
        // 手上那一截没用、已经删了：从头下
        ?: attempt(url)
        ?: error(AppStrings.current.updateInvalidApk)

    /** 发一次请求；null 表示手上那一截接不上，已删掉，要从头再来。 */
    private suspend fun attempt(url: String): Boolean? = coroutineScope {
        val have = if (partial.isFile) partial.length() else 0L
        beforeRequest()
        val request = Request.Builder().url(url)
            // 压缩过的内容没法按字节续传
            .header("Accept-Encoding", "identity")
            .apply { if (have > 0) header("Range", "bytes=$have-") }
            .build()
        val call = newCall(request)
        // 发起线程可能正堵在读上，不响应协程取消：在别的线程上等取消，来了就断开连接
        val watcher = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response ->
                if (response.code == RANGE_NOT_SATISFIABLE && have > 0) {
                    // 手上的比服务器的还长：不是同一个包，扔掉
                    partial.delete()
                    return@use null
                }
                if (!response.isSuccessful) error(refusal(response.code) ?: AppStrings.current.updateDownloadFailedCode(response.code))
                val append = response.code == PARTIAL_CONTENT && startOf(response.header("Content-Range")) == have
                if (response.code == PARTIAL_CONTENT && !append) {
                    partial.delete()
                    return@use null
                }
                val body = response.body ?: error(AppStrings.current.updateDownloadEmpty)
                var done = if (append) have else 0L
                val total = body.contentLength().let { if (it > 0) it + done else 0L }
                body.byteStream().use { input ->
                    FileOutputStream(partial, append).use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            done += count
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
                // 没有旧内容时服务器也可能回 206：那是从头下的，校验不过不能当成「旧的那截坏了」再来一遍
                append && have > 0
            }
        } catch (e: IOException) {
            ensureActive()
            throw e
        } finally {
            watcher.cancel()
        }
    }

    companion object {
        private const val PARTIAL_CONTENT = 206
        private const val RANGE_NOT_SATISFIABLE = 416
        private const val ROUNDS = 3
        private const val RETRY_DELAY_MS = 3_000L
        private const val MIN_APK_BYTES = 100_000L

        /** `bytes 100-199/200` 里的 100；写法不认识返回 null。 */
        internal fun startOf(contentRange: String?): Long? =
            contentRange?.trim()?.removePrefix("bytes")?.trim()?.substringBefore('-')?.toLongOrNull()

        private fun looksLikeApk(file: File): Boolean =
            file.length() >= MIN_APK_BYTES && file.inputStream().use { it.read() == 0x50 && it.read() == 0x4B }

        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md.update(buffer, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
