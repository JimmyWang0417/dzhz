package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.desktop.web.MergeGamePage
import com.xjtu.toolbox.game.GameIds
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.merge.MergeAssets
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 合成西交大的回环载体：页面注入桥、桥记分走与 Android 同一份 MergeGameSession。 */
class MergeGamePageJvmTest {

    @BeforeTest
    fun root() {
        keyValueStoreRootOverride = Files.createTempDirectory("merge-page-test").toFile()
    }

    @AfterTest
    fun reset() {
        keyValueStoreRootOverride = null
    }

    private fun call(url: String, method: String = "GET", body: String? = null): Pair<Int, String> {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        c.requestMethod = method
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.readBytes()?.toString(Charsets.UTF_8).orEmpty()
        return code to text
    }

    @Test
    fun `页面资源都在包里，且注入了桥与 nonce`() {
        MergeAssets.names.forEach { assertTrue(MergeAssets.read(it)?.isNotEmpty() == true, "缺资源 $it") }
        val session = MergeGameSession()
        MergeGamePage(session).use { page ->
            val base = page.url(dark = true)
            val (status, html) = call(base)
            assertEquals(200, status)
            assertTrue("<script src=\"./bridge.js\"></script>" in html)
            assertTrue(Regex("<script nonce=\"[^\"]+\">").containsMatchIn(html))
            assertTrue("dark=1" in base)
            val bridge = call(base.substringBefore('?') + "bridge.js")
            assertEquals(200, bridge.first)
            assertTrue("window.AndroidGameBridge" in bridge.second)
            assertEquals(200, call(base.substringBefore('?') + "img/game_c9_xjtu.webp").first)
            assertEquals(404, call(base.substringBefore('?') + "../index.js").first)
        }
    }

    @Test
    fun `桥记分：最高分、结束一局、进度都落到同一份会话`() {
        val session = MergeGameSession()
        MergeGamePage(session).use { page ->
            val root = page.url(dark = false)
            fun post(name: String, body: String) = call(root + "_bridge/$name", "POST", body)

            assertEquals(200 to "321", post("score", "321"))
            assertEquals(321, GameStore.bestScore(GameIds.MERGE))
            assertTrue("var best = 321;" in call(root + "bridge.js").second, "新开的页面拿到的最高分初值是最新的")

            assertEquals(200, post("progress", "88,false").first)
            assertEquals(88 to false, session.progress)
            assertTrue(session.inProgress)

            assertEquals(200, post("finish", "99").first)
            assertEquals(99, session.finishedScore)
            assertEquals(200, post("progress", "99,true").first)
            assertTrue(!session.inProgress)

            // 垃圾输入不会炸，也不会记分
            assertEquals(200, post("score", "abc").first)
            assertEquals(321, GameStore.bestScore(GameIds.MERGE))
        }
    }

    @Test
    fun `撤销用已落盘的最高分确认结果`() {
        MergeGamePage(MergeGameSession()).use { page ->
            val root = page.url(dark = false)
            fun post(name: String, body: String) = call(root + "_bridge/$name", "POST", body)

            assertEquals(200 to "321", post("score", "321"))
            assertEquals(200, post("clear-score", "").first)
            assertEquals(0, GameStore.bestScore(GameIds.MERGE))
            assertEquals(200 to "456", post("score", "456"))
            assertEquals(200 to "456", post("score", "321"))
            assertEquals(456, GameStore.bestScore(GameIds.MERGE))
        }
    }

    @Test
    fun `主窗口下发的命令被页面取走一次`() {
        MergeGamePage(MergeGameSession()).use { page ->
            val root = page.url(dark = false)
            page.send("restart")
            assertEquals("restart", call(root + "_bridge/poll", "POST", "").second)
            assertEquals("", call(root + "_bridge/poll", "POST", "").second)
        }
    }
}
