package com.xjtu.toolbox.core.net.webdav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebDavUrlPolicyTest {
    @Test
    fun recognizesLocalAndPrivateHosts() {
        val localHosts = listOf(
            "localhost",
            "LOCALHOST.",
            "dev.localhost",
            "nas.local",
            "my-nas.LOCAL.",
            "0.0.0.0",
            "0.1.2.3",
            "127.0.0.1",
            "127.255.255.254",
            "10.0.0.1",
            "172.16.0.1",
            "172.31.255.255",
            "192.168.0.1",
            "192.168.255.254",
            "169.254.1.1",
            "100.64.0.1",
            "100.127.255.255",
            "::1",
            "[::1]",
            "0:0:0:0:0:0:0:1",
            "fc00::1",
            "fd12:3456:789a::1",
            "fe80::1",
            "[FE80::1]",
            "febf::1",
            "::ffff:127.0.0.1",
            "::ffff:10.0.0.5",
            "::ffff:192.168.1.9",
            "::ffff:7f00:1",
        )
        localHosts.forEach { host ->
            assertTrue(WebDavUrlPolicy.isLocalOrPrivateHost(host), "应识别为本地/私网: $host")
        }
    }

    @Test
    fun rejectsPublicAndMalformedHosts() {
        val rejectedHosts = listOf(
            "",
            "   ",
            "1.1.1.1",
            "8.8.8.8",
            "172.15.255.255",
            "172.32.0.1",
            "192.169.0.1",
            "100.63.255.255",
            "100.128.0.1",
            "256.0.0.1",
            "0177.0.0.1",
            "2606:4700:4700::1111",
            "fbff::1",
            "fec0::1",
            "::ffff:1.1.1.1",
            "::ffff:172.32.0.1",
            "fe80::1%25eth0",
            "fe80::1%eth0",
            "fe80::1::2",
            "dav.jianguoyun.com",
            "localhost.evil.com",
            "evil-localhost",
            "my.local.evil.com",
            ".localhost",
            ".local",
            "a..local",
            "localhost..",
            "[::1",
            "[localhost]",
            "[127.0.0.1]",
            "fe80::1.",
            "loc\u0000alhost",
            "ｌｏｃａｌｈｏｓｔ",
            "local%68ost",
        )
        rejectedHosts.forEach { host ->
            assertFalse(WebDavUrlPolicy.isLocalOrPrivateHost(host), "应拒绝为非本地/非法: $host")
        }
    }

    @Test
    fun validatesAndNormalizesServerUrls() {
        val https = WebDavUrlPolicy.validateServerUrl("  HTTPS://DAV.JianguoYun.com:443/dav/  ").getOrThrow()
        assertEquals("https://dav.jianguoyun.com/dav", https.baseUrl)
        assertEquals("dav.jianguoyun.com", https.host)
        assertEquals(UrlTransportPolicy.HTTPS, https.policy)

        val localV4 = WebDavUrlPolicy.validateServerUrl("http://192.168.1.20:8080/webdav///").getOrThrow()
        assertEquals("http://192.168.1.20:8080/webdav", localV4.baseUrl)
        assertEquals("192.168.1.20", localV4.host)
        assertEquals(UrlTransportPolicy.LOCAL_HTTP, localV4.policy)

        val localDefaultPort = WebDavUrlPolicy.validateServerUrl("http://localhost:80/").getOrThrow()
        assertEquals("http://localhost", localDefaultPort.baseUrl)
        assertEquals(UrlTransportPolicy.LOCAL_HTTP, localDefaultPort.policy)

        val localV6 = WebDavUrlPolicy.validateServerUrl("http://[::1]:5005/dav/").getOrThrow()
        assertEquals("http://[::1]:5005/dav", localV6.baseUrl)
        assertEquals("::1", localV6.host)
        assertEquals(UrlTransportPolicy.LOCAL_HTTP, localV6.policy)

        val publicHttp = WebDavUrlPolicy.validateServerUrl("http://dav.jianguoyun.com/dav/").getOrThrow()
        assertEquals("http://dav.jianguoyun.com/dav", publicHttp.baseUrl)
        assertEquals(UrlTransportPolicy.INSECURE_PUBLIC_HTTP, publicHttp.policy)
    }

    @Test
    fun rejectsUnsafeServerUrls() {
        val invalidUrls = listOf(
            "",
            "   ",
            "ftp://127.0.0.1/dav",
            "javascript:alert(1)",
            "127.0.0.1:8080/dav",
            "http:///dav",
            "https://user:pass@dav.jianguoyun.com/dav",
            "http://@localhost:8080/dav",
            "https://dav.jianguoyun.com/dav?token=abc",
            "https://dav.jianguoyun.com/dav#frag",
            "https://dav.jianguoyun.com/dav?",
            "https://dav.jianguoyun.com/dav\\",
            "https://dav.jianguoyun.com/da\nv",
            "https://dav.jianguoyun.com /dav",
            "http://127.0.0.1:0/dav",
            "http://127.0.0.1:65536/dav",
            "http://127.0.0.1:/dav",
            "http://127.0.0.1:abc/dav",
            "http://[::1:8080/dav",
            "http://[::1]:99999/dav",
        )
        invalidUrls.forEach { raw ->
            assertTrue(WebDavUrlPolicy.validateServerUrl(raw).isFailure, "应拒绝地址: $raw")
        }
    }

    @Test
    fun normalizesRemoteDirAndFileName() {
        assertEquals("", WebDavUrlPolicy.normalizeRemoteDir("").getOrThrow())
        assertEquals("", WebDavUrlPolicy.normalizeRemoteDir("///").getOrThrow())
        assertEquals("dzhz-backup", WebDavUrlPolicy.normalizeRemoteDir("/dzhz-backup/").getOrThrow())
        assertEquals("a/我的 备份", WebDavUrlPolicy.normalizeRemoteDir(" /a/我的 备份/ ").getOrThrow())

        val badDirs = listOf("a//b", "..", "../secret", "a/../b", "./b", "a/./b", "a\\b", "a/\nb", "a/   /b")
        badDirs.forEach { dir ->
            assertTrue(WebDavUrlPolicy.normalizeRemoteDir(dir).isFailure, "应拒绝目录: $dir")
        }

        assertEquals("dzhz-archive.zip", WebDavUrlPolicy.normalizeFileName().getOrThrow())
        assertEquals("备份 1.zip", WebDavUrlPolicy.normalizeFileName(" 备份 1.zip ").getOrThrow())

        val badNames = listOf("", "   ", ".", "..", "a/b.zip", "a\\b.zip", "a\nb.zip")
        badNames.forEach { name ->
            assertTrue(WebDavUrlPolicy.normalizeFileName(name).isFailure, "应拒绝文件名: $name")
        }
    }

    @Test
    fun buildsEncodedDirAndFileUrls() {
        val base = WebDavUrlPolicy.validateServerUrl("https://dav.jianguoyun.com/dav/").getOrThrow()
        assertEquals("https://dav.jianguoyun.com/dav/", WebDavUrlPolicy.buildDirUrl(base, ""))
        assertEquals(
            "https://dav.jianguoyun.com/dav/a/%E6%88%91%E7%9A%84%20%E5%A4%87%E4%BB%BD/",
            WebDavUrlPolicy.buildDirUrl(base, "/a/我的 备份/"),
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/dzhz-archive.zip",
            WebDavUrlPolicy.buildFileUrl(base, "", "dzhz-archive.zip"),
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/a/%E6%88%91%E7%9A%84%20%E5%A4%87%E4%BB%BD/dzhz%201.zip",
            WebDavUrlPolicy.buildFileUrl(base, "a/我的 备份", "dzhz 1.zip"),
        )
    }
}
