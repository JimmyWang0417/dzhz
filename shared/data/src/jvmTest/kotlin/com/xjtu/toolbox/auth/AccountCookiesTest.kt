package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.KeyValueStore
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.http.Cookie
import io.ktor.http.Url
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 重开应用后登录状态还在；退出、没验证通过的账号不留痕迹。 */
class AccountCookiesTest {
    private val cas = Url("https://login.xjtu.edu.cn/cas/login?ticket=secret")
    private val store = MemoryStore()

    private suspend fun CookiesStorage.names(url: Url = cas) = get(url).map { it.name }

    @Test
    fun `重开后会话 cookie 和它的附加标记都还在，地址里的票据不落盘`() = runBlocking {
        val first = AccountCookies(store)
        first.jar("direct").addCookie(cas, Cookie("TGC", "v|1", path = "/cas", secure = true, extensions = mapOf("CasHostOnly" to cas.host)))
        first.flush()

        val restored = AccountCookies(store).jar("direct").get(cas).single()
        assertEquals("v|1", restored.value)
        assertEquals(cas.host, restored.extensions["CasHostOnly"])
        assertNull(restored.expires, "会话 cookie 不能变成有期限的，浏览器免密要靠它判断")
        assertTrue("secret" !in store.values.getValue("direct"))
        assertTrue(AccountCookies(store).jar("gateway").names().isEmpty(), "各罐互不可见")
    }

    @Test
    fun `过期的、被服务器删掉的不再带回来`() = runBlocking {
        val first = AccountCookies(store)
        val jar = first.jar("direct")
        jar.addCookie(cas, Cookie("short", "1", maxAge = 1, path = "/"))
        jar.addCookie(cas, Cookie("gone", "1", path = "/"))
        jar.addCookie(cas, Cookie("gone", "", expires = GMTDate(0), path = "/"))
        jar.addCookie(cas, Cookie("kept", "1", maxAge = 3600, path = "/"))
        first.flush()
        Thread.sleep(1_100)
        assertEquals(listOf("kept"), AccountCookies(store).jar("direct").names())
    }

    @Test
    fun `没验证通过的账号只在内存里，通过后才落盘`() = runBlocking {
        val cookies = AccountCookies()
        cookies.jar("direct").addCookie(cas, Cookie("TGC", "1", path = "/"))
        cookies.flush()
        assertTrue(store.values.isEmpty())
        cookies.persistTo(store)
        assertEquals(listOf("TGC"), AccountCookies(store).jar("direct").names())
    }

    @Test
    fun `退出登录后晚到的 cookie 不会写回去`() = runBlocking {
        val cookies = AccountCookies(store)
        val jar = cookies.jar("direct")
        jar.addCookie(cas, Cookie("TGC", "1", path = "/"))
        cookies.flush()
        cookies.clear()
        jar.addCookie(cas, Cookie("late", "1", path = "/"))
        cookies.flush()
        assertTrue(store.values.isEmpty())
    }

    @Test
    fun `会话关掉后晚到的 cookie 不会盖掉新会话存的`() = runBlocking {
        val old = AccountCookies(store)
        old.jar("direct").addCookie(cas, Cookie("TGC", "old", path = "/"))
        old.close()
        AccountCookies(store).run {
            jar("direct").addCookie(cas, Cookie("TGC", "new", path = "/"))
            flush()
        }
        old.jar("direct").addCookie(cas, Cookie("late", "1", path = "/"))
        old.flush()
        assertEquals("new", AccountCookies(store).jar("direct").get(cas).single().value)
    }

    @Test
    fun `存储暂时读不到时不拿空表盖掉存着的`() = runBlocking {
        AccountCookies(store).run {
            jar("direct").addCookie(cas, Cookie("TGC", "1", path = "/"))
            flush()
        }
        store.locked = true
        val cookies = AccountCookies(store)
        cookies.jar("direct").addCookie(cas, Cookie("new", "1", path = "/"))
        store.locked = false
        cookies.flush()
        assertEquals(listOf("TGC"), AccountCookies(store).jar("direct").names())
    }

    @Test
    fun `这次没写成的，下次接着写`() = runBlocking {
        val cookies = AccountCookies(store)
        cookies.jar("direct").addCookie(cas, Cookie("TGC", "1", path = "/"))
        store.full = true
        cookies.flush()
        store.full = false
        cookies.close()
        assertEquals(listOf("TGC"), AccountCookies(store).jar("direct").names())
    }

    @Test
    fun `没写路径的同名 cookie 按设置它的地址分开存`() = runBlocking {
        val first = Url("https://login.xjtu.edu.cn/a/login")
        val second = Url("https://login.xjtu.edu.cn/b/login")
        AccountCookies(store).run {
            jar("direct").addCookie(first, Cookie("SESSION", "a"))
            jar("direct").addCookie(second, Cookie("SESSION", "b"))
            close()
        }
        val jar = AccountCookies(store).jar("direct")
        assertEquals(listOf("a", "b"), listOf(first, second).map { jar.get(it).single().value })
    }

    private class MemoryStore : KeyValueStore {
        val values = ConcurrentHashMap<String, String>()
        var locked = false
        var full = false
        override fun getString(key: String): String? = if (locked) error("locked") else values[key]
        override fun putString(key: String, value: String?) { check(!full); if (value == null) values.remove(key) else values[key] = value }
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) {}
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) {}
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) {}
        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = values.containsKey(key)
        override fun clear() = values.clear()
    }
}
