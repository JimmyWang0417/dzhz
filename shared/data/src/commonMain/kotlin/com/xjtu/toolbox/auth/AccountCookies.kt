// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.Cookie
import io.ktor.http.CookieEncoding
import io.ktor.http.Url
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * 一个账号的全部 cookie，加密存在本机：重开应用后统一认证（TGC）和网关票据还在，各站点免密进一次就能用，
 * 不必每次都提交密码、等短信。安卓、桌面的对应物是 `PersistentCookieJar`。
 *
 * 各客户端各用一罐（见 [jar]），互不可见。[store] 为 null 时只留在内存：正在验证的账号还没存进账号表，
 * 验证通过后再 [persistTo]。
 */
internal class AccountCookies(private var store: KeyValueStore? = null) {
    private val guard = Any()
    /** 写盘和清空排队：清空后，正写到一半的旧内容不能再落下去。 */
    private val writing = Any()
    private val jars = mutableMapOf<String, SavedJar>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    /** [name] 是存盘的键，同一个用途每次要用同一个名字。 */
    fun jar(name: String): CookiesStorage = synchronizedBlock(guard) { jars.getOrPut(name) { SavedJar(name) } }

    fun persistTo(target: KeyValueStore) {
        synchronizedBlock(guard) { store = target }
        flush()
    }

    fun flush() = synchronizedBlock(writing) { save(takeStore(keep = true)) }

    /**
     * 会话关掉时调：没来得及写的写完，切回这个账号时由新的一份接着用。
     * 之后才到的 cookie 不再写，免得盖掉新会话存的，或写回刚清掉的账号。
     */
    fun close() = synchronizedBlock(writing) { save(takeStore(keep = false)) }

    /** 退出登录：存着的删掉，之后也不再写。 */
    fun clear() {
        synchronizedBlock(writing) { runCatching { takeStore(keep = false)?.clear() } }
    }

    private fun takeStore(keep: Boolean): KeyValueStore? = synchronizedBlock(guard) {
        pending?.cancel()
        pending = null
        store.also { if (!keep) store = null }
    }

    private fun save(target: KeyValueStore?) {
        if (target == null) return
        for (jar in synchronizedBlock(guard) { jars.values.toList() }) jar.saveTo(target)
    }

    /** 一次登录要跳五六跳，攒一会儿再写，免得每一跳都加密落盘。 */
    private fun scheduleSave() = synchronizedBlock(guard) {
        if (store == null || pending?.isActive == true) return@synchronizedBlock
        pending = scope.launch {
            delay(SAVE_DELAY_MS)
            flush()
        }
    }

    private inner class SavedJar(private val name: String) : CookiesStorage {
        private val memory = AcceptAllCookiesStorage()
        private val loading = Mutex()
        @Volatile private var loaded = false
        /** 存储暂时读不到（手机重启后还没解锁）：这次只用内存，不能拿空表把存着的盖掉。 */
        @Volatile private var readable = true
        private var dirty = false
        private val entries = LinkedHashMap<String, SavedCookie>()

        private suspend fun load() {
            if (loaded) return
            loading.withLock {
                if (loaded) return
                val now = Clock.System.now().toEpochMilliseconds()
                val saved = try {
                    synchronizedBlock(guard) { store }?.getString(name)
                } catch (_: Exception) {
                    readable = false
                    null
                }
                val cookies = saved?.let { runCatching { AppJson.decodeFromString<List<SavedCookie>>(it) }.getOrNull() }
                for (cookie in cookies.orEmpty()) {
                    if (cookie.expiredAt(now)) continue
                    synchronizedBlock(entries) { entries[cookie.key] = cookie }
                    memory.addCookie(Url(cookie.url), cookie.restored())
                }
                loaded = true
            }
        }

        override suspend fun addCookie(requestUrl: Url, cookie: Cookie) {
            load()
            memory.addCookie(requestUrl, cookie)
            val now = Clock.System.now().toEpochMilliseconds()
            val saved = SavedCookie(requestUrl, cookie, now)
            synchronizedBlock(entries) {
                if (saved.expiredAt(now)) entries.remove(saved.key) else entries[saved.key] = saved
                dirty = true
            }
            scheduleSave()
        }

        override suspend fun get(requestUrl: Url): List<Cookie> {
            load()
            return memory.get(requestUrl)
        }

        fun saveTo(target: KeyValueStore) {
            if (!loaded || !readable) return
            val now = Clock.System.now().toEpochMilliseconds()
            val snapshot = synchronizedBlock(entries) {
                if (dirty) entries.values.filterNot { it.expiredAt(now) }.also { dirty = false } else null
            } ?: return
            // 没写成的下次再写
            runCatching { target.putString(name, AppJson.encodeToString(snapshot)) }
                .onFailure { synchronizedBlock(entries) { dirty = true } }
        }

        override fun close() = memory.close()
    }

    private companion object {
        const val SAVE_DELAY_MS = 500L
    }
}

/** 存盘的一条 cookie。Max-Age 换算成到期时刻，重开后才算得对。 */
@Serializable
private class SavedCookie(
    /** 设置它的那个地址，默认的域和路径由它推出。 */
    val url: String,
    val name: String,
    val value: String,
    val encoding: CookieEncoding,
    val expiresAt: Long?,
    val domain: String?,
    val path: String?,
    val secure: Boolean,
    val httpOnly: Boolean,
    val extensions: Map<String, String?>,
) {
    constructor(requestUrl: Url, cookie: Cookie, now: Long) : this(
        // 查询参数里可能有票据，用不着存
        "${requestUrl.protocol.name}://${requestUrl.host}:${requestUrl.port}${requestUrl.encodedPath}",
        cookie.name, cookie.value, cookie.encoding,
        cookie.maxAge?.let { now + it * 1000L } ?: cookie.expires?.timestamp,
        cookie.domain, cookie.path, cookie.secure, cookie.httpOnly, cookie.extensions,
    )

    /** 没写明域和路径的按设置它的地址算，和内存里那份的规则一致。 */
    val key: String get() {
        val from = Url(url)
        return listOf(name, domain ?: from.host, path?.takeIf { it.startsWith('/') } ?: from.encodedPath).joinToString("\n")
    }

    fun expiredAt(now: Long): Boolean = expiresAt != null && expiresAt <= now

    fun restored() = Cookie(
        name = name, value = value, encoding = encoding, expires = expiresAt?.let { GMTDate(it) },
        domain = domain, path = path, secure = secure, httpOnly = httpOnly, extensions = extensions,
    )
}
