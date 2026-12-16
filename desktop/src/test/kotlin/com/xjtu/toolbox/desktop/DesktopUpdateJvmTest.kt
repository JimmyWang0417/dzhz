package com.xjtu.toolbox.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** 更新检查：挑发布、比版本用固定夹具，网络用注入的假实现。 */
class DesktopUpdateJvmTest {

    private val sha = "ab".repeat(32)

    /** 照 GitHub `releases?per_page=30` 的形状，只留用得上的字段。 */
    private val fixture = """
    [
      {"tag_name": "v5.2.0-draft", "draft": true, "prerelease": false,
       "assets": [{"name": "a.exe", "browser_download_url": "https://example.invalid/draft.exe"}]},
      {"tag_name": "v5.3.0-beta.1", "draft": false, "prerelease": true,
       "assets": [{"name": "a.exe", "browser_download_url": "https://example.invalid/beta.exe"}]},
      {"tag_name": "v5.1.2", "draft": false, "prerelease": false, "body": "- 桌面端：真数据",
       "html_url": "https://github.com/xjtu-dzhz/dzhz/releases/tag/v5.1.2",
       "assets": [
         {"name": "app-release.apk", "browser_download_url": "https://example.invalid/app-release.apk"},
         {"name": "xjtu-dzhz-5.1.2.exe", "digest": "sha256:${sha.uppercase()}",
          "browser_download_url": "https://github.com/xjtu-dzhz/dzhz/releases/download/v5.1.2/xjtu-dzhz-5.1.2.exe"},
         {"name": "xjtu-dzhz_5.1.2_amd64.deb", "browser_download_url": "https://example.invalid/5.1.2.deb"},
         {"name": "xjtu-dzhz-5.1.2.dmg", "digest": "sha256:${sha.uppercase()}",
          "browser_download_url": "https://github.com/xjtu-dzhz/dzhz/releases/download/v5.1.2/xjtu-dzhz-5.1.2.dmg"}
       ]},
      {"tag_name": "v5.1.1", "draft": false, "prerelease": false,
       "assets": [{"name": "old.exe", "browser_download_url": "https://example.invalid/old.exe"}]}
    ]
    """.trimIndent()

    private fun compare(current: String, windows: Boolean = true, body: String = fixture) =
        DesktopUpdate.compare(body, current, windows, mac = false) // 显式给 mac：默认值跟本机走，在 Mac 上会取到 .dmg

    @Test
    fun `取本平台安装包的最新正式版，草稿与预览不算`() {
        val release = assertIs<DesktopUpdate.CheckResult.Available>(compare("5.1.1")).release
        assertEquals("5.1.2", release.version)
        assertEquals(sha, release.sha256)
        assertTrue(release.packageUrl.endsWith("xjtu-dzhz-5.1.2.exe"))
        assertTrue("桌面端" in release.notes)

        val linux = assertIs<DesktopUpdate.CheckResult.Available>(compare("5.1.1", windows = false)).release
        assertTrue(linux.packageUrl.endsWith(".deb"))
    }

    @Test
    fun `macOS 认 dmg 资产，Windows 与 Linux 不会误取它`() {
        val mac = assertIs<DesktopUpdate.CheckResult.Available>(DesktopUpdate.compare(fixture, "5.1.1", windows = false, mac = true)).release
        assertTrue(mac.packageUrl.endsWith("xjtu-dzhz-5.1.2.dmg"))
        assertTrue(mac.releaseUrl.endsWith("/v5.1.2"), "未签名的包只打开发布页，由用户自己下载安装")

        assertEquals(".dmg", DesktopUpdate.packageExtension(windows = false, mac = true))
        assertEquals(".exe", DesktopUpdate.packageExtension(windows = true, mac = false))
        assertEquals(".deb", DesktopUpdate.packageExtension(windows = false, mac = false))

        // 发布里没有 dmg（macOS 包是正式版发布后补传的）⇒ 不是「已是最新」，而是没有适用的包
        val withoutDmg = fixture.replace(".dmg", ".dmg.sig")
        assertIs<DesktopUpdate.CheckResult.Failed>(DesktopUpdate.compare(withoutDmg, "5.1.1", windows = false, mac = true))
    }

    @Test
    fun `只有本仓库直链且带校验值的包才可自动安装`() {
        val release = assertIs<DesktopUpdate.CheckResult.Available>(compare("5.1.1")).release
        assertTrue(release.isVerifiable)
        assertFalse(release.copy(sha256 = "").isVerifiable)
        assertFalse(release.copy(packageUrl = "https://example.invalid/xjtu-dzhz-5.1.2.exe").isVerifiable)
        assertFalse(release.copy(packageUrl = "https://github.com/other/dzhz/releases/download/a.exe").isVerifiable)
    }

    @Test
    fun `本机不低于最新桌面版就是已是最新，dev 版会拿到同号正式版`() {
        assertEquals(DesktopUpdate.CheckResult.UpToDate, compare("5.1.2"))
        assertEquals(DesktopUpdate.CheckResult.UpToDate, compare("5.2.0"))
        assertEquals("5.1.2", assertIs<DesktopUpdate.CheckResult.Available>(compare("5.1.2-dev.1")).release.version)
    }

    @Test
    fun `只有 APK 的发布不算桌面版`() {
        val body = """[{"tag_name": "v5.1.2", "draft": false, "prerelease": false,
            "assets": [{"name": "app-release.apk", "browser_download_url": "https://example.invalid/a.apk"}]}]"""
        assertIs<DesktopUpdate.CheckResult.Failed>(compare("5.1.0", body = body))
    }

    @Test
    fun `坏 JSON 与不是数组的响应都算失败，不抛`() {
        listOf("not json at all", """{"message":"Not Found"}""", "[]").forEach {
            assertIs<DesktopUpdate.CheckResult.Failed>(compare("5.1.1", body = it))
        }
    }

    @Test
    fun `请求失败或空响应如实说失败，不谎报已是最新`() {
        val thrown = DesktopUpdate.check(currentVersion = "5.1.1") { throw IllegalStateException("服务器响应 403") }
        assertTrue(assertIs<DesktopUpdate.CheckResult.Failed>(thrown).reason.contains("403"))
        val empty = DesktopUpdate.check(currentVersion = "5.1.1") { null }
        assertTrue(assertIs<DesktopUpdate.CheckResult.Failed>(empty).reason.contains("没有返回内容"))
    }
}
