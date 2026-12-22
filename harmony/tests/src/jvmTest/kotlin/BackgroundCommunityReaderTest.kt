package com.xjtu.toolbox.community

import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.platform.KeyValueStore
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.*
import kotlin.test.*

class BackgroundCommunityReaderTest {
    private val vault = SyntheticAccountVault().apply {
        putString("login", "reader")
        putString("token", "synthetic-old")
    }
    private val data = """{"data":{"mine":{"nodes":[]},"at":{"nodes":[]}}}"""

    private fun checkReader(handler: MockRequestHandler, test: suspend (BackgroundCommunityReader) -> Unit) = runBlocking {
        val engine = MockEngine(handler)
        try {
            val reader = assertNotNull(backgroundCommunityReader(engine) { vault })
            try { withTimeout(10000) { test(reader) } } finally { reader.close() }
        } finally {
            engine.close()
        }
    }

    @Test fun readsOnlyActivityWithoutForegroundClientOrCampusCookies() = checkReader({ request ->
        assertEquals(CommunityRepo.GRAPHQL_URL, request.url.toString())
        assertNull(request.headers[HttpHeaders.Cookie])
        assertEquals("Bearer synthetic-old", request.headers[HttpHeaders.Authorization])
        val body = assertIs<OutgoingContent.ByteArrayContent>(request.body).bytes().decodeToString()
        assertContains(body, "author:reader")
        assertContains(body, "@reader")
        assertFalse("mutation" in body || "synthetic-old" in body)
        respond(data)
    }) { reader ->
        assertEquals("reader", reader.login)
        assertTrue(reader.activity().getOrThrow().isEmpty())
        assertTrue(reader.isCurrent())
        reader.close()
        assertFalse(reader.isCurrent())
        assertFailsWith<GithubSignedOutException> { reader.activity().getOrThrow() }
    }

    @Test fun lockedIncompleteAndChangingPairsCannotOpen() {
        val engine = MockEngine { error("unexpected request") }
        try {
            vault.locked = true
            assertNull(backgroundCommunityReader(engine) { vault })
            vault.locked = false
            vault.remove("login")
            assertNull(backgroundCommunityReader(engine) { vault })
            vault.putString("login", "reader")
            val switching = object : KeyValueStore by vault {
                override fun getString(key: String): String? = vault.getString(key).also {
                    if (key == "login") {
                        vault.putString("login", "other")
                        vault.putString("token", "synthetic-new")
                    }
                }
            }
            assertNull(backgroundCommunityReader(engine) { switching })
        } finally {
            engine.close()
        }
    }

    @Test fun replacedTokenIsNeverUsedEvenWithSameLogin() = checkReader({ error("must not send") }) { reader ->
        vault.putString("token", "synthetic-new")
        assertFailsWith<GithubSignedOutException> { reader.activity().getOrThrow() }
        assertFalse(reader.isCurrent())
        vault.putString("token", "synthetic-old")
        assertFalse(reader.isCurrent())
    }

    @Test fun lockDuringRequestDiscardsSuccess() = checkReader({
        vault.locked = true
        respond(data)
    }) { reader ->
        assertFailsWith<GithubSignedOutException> { reader.activity().getOrThrow() }
        vault.locked = false
        assertFalse(reader.isCurrent())
    }

    @Test fun lateSuccessAfterSwitchIsDiscarded() = checkReader({
        vault.putString("login", "other")
        vault.putString("token", "synthetic-new")
        respond(data)
    }) { reader ->
        assertFailsWith<GithubSignedOutException> { reader.activity().getOrThrow() }
    }

    @Test fun lateUnauthorizedCannotClearNewCredentials() = checkReader({
        vault.putString("login", "other")
        vault.putString("token", "synthetic-new")
        respond("", HttpStatusCode.Unauthorized)
    }) { reader ->
        assertTrue(reader.activity().isFailure)
        assertFalse(reader.isCurrent())
        assertEquals("other", vault.getString("login"))
        assertEquals("synthetic-new", vault.getString("token"))
    }

    @Test fun cancellationEscapesWithoutSigningOut() = checkReader({ throw CancellationException("stop") }) { reader ->
        assertFailsWith<CancellationException> { reader.activity() }
        assertEquals("reader", vault.getString("login"))
        assertEquals("synthetic-old", vault.getString("token"))
    }
}
