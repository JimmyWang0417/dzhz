package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.plugin.KtorPluginCatalog
import com.xjtu.toolbox.plugin.MarketEntry
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

class DesktopPluginDownloadJvmTest {
    @Test
    fun packageRedirectIsCheckedBeforeTheNextRequest() = runBlocking {
        val entry = MarketEntry(
            id = "test", name = "test", summary = "", isWeb = true, version = "1", author = "",
            download = "https://plugins.example.org/release.zip", sha256 = "a".repeat(64),
        )
        for (next in listOf("https://127.0.0.1/private", "https://files.example.org/package")) {
            val sent = mutableListOf<String>()
            val checked = mutableListOf<String>()
            val engine = MockEngine { request ->
                sent += request.url.toString()
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, next))
            }
            val catalog = KtorPluginCatalog(engine, read = { null }, write = {}, checkDestination = {
                checked += it
                if (it == next) throw IOException("Rejected by platform")
            })
            try {
                assertFailsWith<IOException> { catalog.download(entry) }
                assertEquals(listOf(entry.download), sent)
                val expected = if ("127.0.0.1" in next) listOf(entry.download) else listOf(entry.download, next)
                assertEquals(expected, checked)
            } finally {
                catalog.close()
                engine.close()
            }
        }
    }
}
