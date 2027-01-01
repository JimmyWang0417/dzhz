package com.xjtu.toolbox.community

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
import kotlin.test.assertNull

class GithubPictureRedirectTest {
    private fun mock(handler: MockRequestHandler, test: suspend (GithubAuthClient) -> Unit) = runBlocking {
        val engine = MockEngine(handler)
        val client = GithubAuthClient(engine)
        try {
            withTimeout(10_000) { test(client) }
        } finally {
            client.close()
            engine.close()
        }
    }

    @Test fun attachmentCanRedirectOnceToPinnedS3AssetHostWhenUuidMatches() {
        val id = "81c25cbe-0f39-473e-898d-f1ec1a1515b3"
        val media = "https://github.com/user-attachments/assets/$id"
        val s3Image = "https://github-production-user-asset-6210df.s3.amazonaws.com/120375509/764258455-$id.jpg?X-Amz-Signature=synthetic"
        var destination = s3Image
        var imageFetches = 0
        mock({ req ->
            assertEquals(HttpMethod.Get, req.method)
            assertNull(req.headers[HttpHeaders.Authorization])
            assertNull(req.headers[HttpHeaders.Cookie])
            if (req.url.host == "github.com") {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, destination))
            } else {
                assertEquals(s3Image, req.url.toString())
                imageFetches++
                respond("jpg-bytes", headers = headersOf(HttpHeaders.ContentType, "image/jpeg"))
            }
        }) { client ->
            assertEquals("jpg-bytes", client.picture(media)?.decodeToString())
            assertEquals(1, imageFetches)
            for (bad in listOf(
                s3Image.replace(id, id.replaceFirst("8", "9")),
                s3Image.replace("github-production-user-asset-6210df", "other-bucket"),
                "$s3Image#frag",
            )) {
                destination = bad
                assertNull(client.picture(media))
            }
            assertEquals(1, imageFetches)
        }
    }
}
