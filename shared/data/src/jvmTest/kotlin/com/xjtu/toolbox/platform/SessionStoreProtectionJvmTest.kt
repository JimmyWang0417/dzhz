package com.xjtu.toolbox.platform

import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.network.PersistentCookieJar
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 会话类存储（cookie、站点快照、GitHub 登录态、serve 令牌）的落盘保护。 */
class SessionStoreProtectionJvmTest {

    private lateinit var root: File

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("xjtu-session-store-test").toFile()
        dataRootOverride = root
    }

    @AfterTest
    fun tearDown() {
        dataRootOverride = null
        root.deleteRecursively()
    }

    private fun raw(name: String) = jvmFileKeyValueStore(File(root, "$name.properties"))

    @Test
    fun `只保护会话类存储`() {
        listOf("xjtu_cookies", "cookies_normal_1", "cookies_webvpn_1", "sites_normal_1", "plugin_sec_demo", "github_community", "serve", "serve_schedule", "cas_gate")
            .forEach { assertTrue(isSessionStore(it), it) }
        listOf("app_settings", "schedule_cache_1", "custom_courses", "download_tasks", "payment_code", "agent_config_secure", "plugin_kv_demo")
            .forEach { assertFalse(isSessionStore(it), it) }
    }

    @Test
    fun `Windows 上旧明文首次打开就转成密文`() {
        if (secretProtectorForPlatform() == null) return
        val file = File(root, "github_community.properties")
        Properties().apply {
            setProperty("token", "legacy-test-token")
            setProperty("login", "octocat")
        }.let { props -> file.outputStream().use { props.store(it, null) } }

        val store = secureKeyValueStore("github_community")
        assertFalse("legacy-test-token" in file.readText())
        assertEquals("legacy-test-token", store.getString("token"))
        assertEquals("octocat", store.getString("login"))

        // 再次打开不会重复加密
        val sealed = raw("github_community").getString("token")
        assertEquals("legacy-test-token", secureKeyValueStore("github_community").getString("token"))
        assertEquals(sealed, raw("github_community").getString("token"))
    }

    @Test
    fun `迁移失败保留明文且仍读得到`() {
        val raw = raw("serve")
        raw.putString("access_token", "legacy-test-token")
        val store = ProtectedKeyValueStore(raw, UnavailableSecretProtector(), unreadableAsMissing = true)
        assertFailsWith<SecretProtectionException> { store.migratePlaintext() }
        assertEquals("legacy-test-token", store.getString("access_token"))
    }

    @Test
    fun `解不开的会话当作没有，写入后恢复正常`() {
        ProtectedKeyValueStore(raw("github_community"), XorSecretProtector(id = "elsewhere")).apply {
            putString("token", "someone-else")
            putString("login", "octocat")
        }
        val store = secureKeyValueStore("github_community")
        assertNull(store.getString("token"))
        assertNull(SecureGithubSession(store).login.value, "解不开按未登录处理，不能抛")

        store.putString("token", "fresh")
        assertEquals("fresh", store.getString("token"))
    }

    @Test
    fun `cookie 落盘后重新读取不丢，Windows 上盘上没有明文`() {
        val name = "cookies_protect_roundtrip"
        val url = "https://login.xjtu.edu.cn/cas/".toHttpUrl()
        val jar = PersistentCookieJar(name)
        val cookie = Cookie.Builder().name("TGC").value("ticket-granting-test").domain("login.xjtu.edu.cn")
            .path("/cas").expiresAt(System.currentTimeMillis() + 60_000).secure().build()
        jar.saveFromResponse(url, listOf(cookie))
        jar.flushToDisk()

        assertEquals(listOf("TGC"), jar.loadForRequest(url).map { it.name })
        assertTrue(jar.loadForRequest("http://login.xjtu.edu.cn/cas/".toHttpUrl()).isEmpty())
        assertTrue("ticket-granting-test" in secureKeyValueStore(name).getString("all_cookies")!!)
        if (secretProtectorForPlatform() != null) {
            assertFalse("ticket-granting-test" in File(root, "$name.properties").readText())
        }
        jar.clear()
    }

    @Test
    fun `清空后已排队的写盘不会把文件写回来`() {
        val name = "cookies_protect_cancel"
        val jar = PersistentCookieJar(name)
        val url = "https://login.xjtu.edu.cn/".toHttpUrl()
        val cookie = Cookie.Builder().name("a").value("1").domain("login.xjtu.edu.cn")
            .expiresAt(System.currentTimeMillis() + 60_000).build()
        jar.saveFromResponse(url, listOf(cookie))
        jar.clear()
        wipeSecureStore(name)
        Thread.sleep(900)
        assertFalse(File(root, "$name.properties").exists())

        // 取消之后还能重新排队
        jar.saveFromResponse(url, listOf(cookie))
        Thread.sleep(1500)
        assertTrue(File(root, "$name.properties").exists())
        jar.clear()
    }
}
