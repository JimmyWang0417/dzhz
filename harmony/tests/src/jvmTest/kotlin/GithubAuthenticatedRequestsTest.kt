package com.xjtu.toolbox.community

import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.prwatch.GithubPrSource
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GithubAuthenticatedRequestsTest {
    private val token = GithubDeviceAccessToken("synthetic-community-token", "bearer", emptySet())
    private val bearer = "Bearer ${token.accessToken}"

    private fun signedIn(rest: MockRequestHandler, test: suspend (SecureGithubSession) -> Unit) = runBlocking {
        val engine = MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Cookie])
            if (request.method == HttpMethod.Post) {
                assertEquals("https://api.github.com/graphql", request.url.toString())
                assertEquals(bearer, request.headers[HttpHeaders.Authorization])
                respond("""{"data":{"viewer":{"login":"synthetic"}}}""")
            } else {
                assertEquals(HttpMethod.Get, request.method)
                assertEquals("application/vnd.github+json", request.headers[HttpHeaders.Accept])
                assertEquals("2022-11-28", request.headers["X-GitHub-Api-Version"])
                rest(request)
            }
        }
        val previous = communityClient
        val client = GithubAuthClient(engine)
        communityClient = client
        try {
            withTimeout(10_000) {
                val session = SecureGithubSession(SyntheticAccountVault())
                assertEquals("synthetic", session.signIn(token).getOrThrow())
                test(session)
            }
        } finally {
            communityClient = previous
            client.close()
            engine.close()
        }
    }

    @Test fun authenticatedPullsKeepQueryAndLoginAfterGraphQlSignIn() = signedIn({ request ->
        assertEquals(
            "https://api.github.com/repos/xjtu-dzhz/dzhz/pulls?state=open&sort=updated&direction=desc&per_page=100",
            request.url.toString(),
        )
        assertEquals(bearer, request.headers[HttpHeaders.Authorization])
        respond("""[{"number":42,"state":"open","title":"Synthetic PR"}]""")
    }) { session ->
        assertEquals(42, GithubPrSource(session::get).openPulls().single().number)
        assertEquals("synthetic", session.login.value)
    }

    @Test fun unauthorizedRestReadClearsLoginAndRetriesAnonymously() {
        var calls = 0
        signedIn({ request ->
            assertEquals("https://api.github.com/repos/xjtu-dzhz/dzhz/pulls/42", request.url.toString())
            if (++calls == 1) {
                assertEquals(bearer, request.headers[HttpHeaders.Authorization])
                respond("", HttpStatusCode.Unauthorized)
            } else {
                assertNull(request.headers[HttpHeaders.Authorization])
                respond("""{"number":42,"state":"open"}""")
            }
        }) { session ->
            assertEquals(42, GithubPrSource(session::get).pull(42).number)
            assertEquals(2, calls)
            assertNull(session.login.value)
            assertNull(session.token())
        }
    }

    @Test fun rateLimitedRestReadPreservesLoginWithoutRetry() {
        var calls = 0
        signedIn({ request ->
            calls++
            assertEquals(bearer, request.headers[HttpHeaders.Authorization])
            respond("", HttpStatusCode.Forbidden, headersOf("X-RateLimit-Remaining", "0"))
        }) { session ->
            val error = assertFailsWith<GithubApiException> { GithubPrSource(session::get).openPulls() }
            assertTrue(error.rateLimited)
            assertEquals(1, calls)
            assertEquals("synthetic", session.login.value)
        }
    }
}
