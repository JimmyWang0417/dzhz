package com.xjtu.toolbox.community

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.platform.*
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlin.test.*

class GithubCommunityTest {
    private val token = GithubDeviceAccessToken("synthetic-community-token", "bearer", emptySet())
    private val viewer = """{"data":{"viewer":{"login":"synthetic"}}}"""

    @Test fun partitionIsClosedAndCampusAliasesStayCompatible() {
        val school = AssetPartition(AccountStore.FILE_NAME, null)
        val community = AssetPartition(SecureGithubSession.STORE_NAME, null)
        assertEquals("dzhz:account:13:xjtu_accounts:", school.prefix)
        assertFalse(community.prefix.startsWith(school.prefix))
        assertFalse(school.prefix.startsWith(community.prefix))
        for (key in listOf("accounts", "active_account", "migration_done")) {
            assertTrue(school.allows(key))
            assertFalse(community.allows(key))
        }
        for (key in listOf("login", "token")) {
            assertFalse(school.allows(key))
            assertTrue(community.allows(key))
        }
        assertFalse(community.allows("token:slot:0"))
        assertFailsWith<IllegalArgumentException> { AssetPartition("community_images_user", null) }
        assertFailsWith<IllegalArgumentException> { AssetPartition(SecureGithubSession.STORE_NAME, AccountStore.FILE_NAME) }
    }

    private fun mock(handler: MockRequestHandler, test: suspend (GithubAuthClient) -> Unit) = runBlocking {
        val engine = MockEngine(handler)
        val client = GithubAuthClient(engine)
        communityClient = client
        try { withTimeout(10000) { test(client) } } finally {
            communityClient = null
            client.close()
            engine.close()
        }
    }

    @Test fun restartLockAndLogoutAreConfinedToCommunity() = mock({ req ->
        assertEquals("https://api.github.com/graphql", req.url.toString())
        assertNull(req.headers[HttpHeaders.Cookie])
        assertEquals("Bearer ${token.accessToken}", req.headers[HttpHeaders.Authorization])
        respond(viewer)
    }) {
        val backing = SyntheticAccountVault()
        val school = AssetPartition(AccountStore.FILE_NAME, null)
        val community = AssetPartition(SecureGithubSession.STORE_NAME, null)
        backing.putString(school.prefix + "accounts", "school-only")
        val vault = object : KeyValueStore by backing {
            private fun alias(key: String) = community.prefix + key.also { require(community.allows(it)) }
            override fun getString(key: String) = backing.getString(alias(key))
            override fun putStringDurably(key: String, value: String?) = backing.putString(alias(key), value)
            override fun remove(key: String) = backing.remove(alias(key))
            override fun clear() = error("must never clear all stores")
        }
        assertEquals("synthetic", SecureGithubSession(vault).signIn(token).getOrThrow())
        val restored = SecureGithubSession(vault)
        assertEquals("synthetic", restored.login.value)
        assertEquals(token.accessToken, restored.token())
        assertTrue(restored.canReopen())
        backing.locked = true
        assertFailsWith<SecureStoreUnavailable> { SecureGithubSession(vault) }
        assertFailsWith<SecureStoreUnavailable> { restored.canReopen() }
        assertFailsWith<SecureStoreUnavailable> { restored.signOut() }
        assertFailsWith<SecureStoreUnavailable> { restored.token() }
        backing.locked = false
        assertTrue(restored.canReopen())
        assertEquals(token.accessToken, restored.token())
        restored.signOut()
        assertNull(SecureGithubSession(vault).login.value)
        assertNull(vault.getString("token"))
        assertNull(vault.getString("login"))
        assertEquals("school-only", backing.getString(school.prefix + "accounts"))
    }

    @Test fun failedPairWriteCannotRestoreOldNameWithNewToken() = mock({ respond(viewer) }) {
        val backing = SyntheticAccountVault()
        backing.putString("token", "old")
        backing.putString("login", "old-name")
        val vault = object : KeyValueStore by backing {
            override fun putStringDurably(key: String, value: String?) {
                if (key == "login") throw SecureStoreUnavailable("write", -1)
                backing.putString(key, value)
            }
        }
        assertTrue(SecureGithubSession(vault).signIn(token).isFailure)
        assertNull(SecureGithubSession(vault).login.value)
        assertNull(backing.getString("token"))
    }

    @Test fun retainedDefaultRepositoryNeverBorrowsALaterLogin() {
        var requests = 0
        mock({ requests++; respond(viewer) }) {
            val session = SecureGithubSession(SyntheticAccountVault())
            val beforeLogin = session.repository
            session.signIn(token).getOrThrow()
            val original = session.repository
            session.signOut()
            session.signIn(token).getOrThrow()
            assertIs<GithubSignedOutException>(beforeLogin.viewerLogin().exceptionOrNull())
            assertIs<GithubSignedOutException>(original.reply("post", "old draft").exceptionOrNull())
            assertEquals(2, requests)
            assertEquals("synthetic", session.repository.viewerLogin().getOrThrow())
            assertEquals(3, requests)
        }
    }

    @Test fun staleCommunityAndPostActionsCannotUseTheNextViewer() {
        var requests = 0
        mock({ req ->
            requests++
            assertEquals("Bearer ${token.accessToken}", req.headers[HttpHeaders.Authorization])
            respond(viewer)
        }) {
            val vault = SyntheticAccountVault()
            vault.putString("token", "old")
            vault.putString("login", "old-name")
            val session = SecureGithubSession(vault)
            val owner = assertNotNull(session.viewer.value)
            val previous = session.repositoryFor(owner)
            session.signOut()
            session.signIn(token).getOrThrow()

            assertIs<GithubSignedOutException>(previous.create("repo", "cat", "title", "draft").exceptionOrNull())
            assertIs<GithubSignedOutException>(previous.reply("post", "draft").exceptionOrNull())
            assertIs<GithubSignedOutException>(previous.react("post", "HEART", true).exceptionOrNull())
            session.signOutIfCurrent(owner)
            assertEquals(1, requests, "Only the new sign-in probe should have reached the transport")
            assertEquals("synthetic", session.repositoryFor(assertNotNull(session.viewer.value)).viewerLogin().getOrThrow())
            session.signOutIfCurrent(assertNotNull(session.viewer.value))
            assertNull(session.login.value)
        }
    }

    @Test fun sameNameAndRoundTripLoginsNeverReviveOldPagesOrLogoutActions() {
        var requests = 0
        mock({ req ->
            requests++
            when (req.headers[HttpHeaders.Authorization]) {
                "Bearer rejected" -> respond("", HttpStatusCode.Unauthorized)
                "Bearer other" -> respond("""{"data":{"viewer":{"login":"other"}}}""")
                else -> respond(viewer)
            }
        }) {
            val session = SecureGithubSession(SyntheticAccountVault())
            session.signIn(token).getOrThrow()
            for (middle in listOf("logout", "other", "replace")) {
                val old = assertNotNull(session.viewer.value)
                val oldRepo = session.repositoryFor(old)
                when (middle) {
                    "logout" -> session.signOut()
                    "other" -> session.signIn(token.copy(accessToken = "other")).getOrThrow()
                }
                session.signIn(token).getOrThrow()
                val current = assertNotNull(session.viewer.value)
                assertEquals(old.login, current.login)
                assertNotEquals(old.generation, current.generation)
                val before = requests
                assertIs<GithubSignedOutException>(oldRepo.reply("post", "draft").exceptionOrNull())
                session.signOutIfCurrent(old)
                assertEquals(before, requests)
                assertTrue(session.isCurrent(current))
                val newRepo = session.repositoryFor(current)
                assertTrue(session.signIn(token.copy(accessToken = "rejected")).isFailure)
                assertTrue(session.isCurrent(current))
                assertEquals("synthetic", newRepo.viewerLogin().getOrThrow())
            }
        }
    }

    @Test fun loginCommitInvalidatesAReadStartedWhileVerifyingTheNextViewer() {
        val verifying = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        val finishRead = CompletableDeferred<Unit>()
        mock({ req ->
            if (req.headers[HttpHeaders.Authorization] == "Bearer old") {
                reading.complete(Unit)
                finishRead.await()
                respond("""{"data":{"viewer":{"login":"old-name"}}}""")
            } else {
                verifying.complete(Unit)
                reading.await()
                respond(viewer)
            }
        }) {
            val vault = SyntheticAccountVault()
            vault.putString("token", "old")
            vault.putString("login", "old-name")
            val session = SecureGithubSession(vault)
            coroutineScope {
                val next = async { session.signIn(token).getOrThrow() }
                verifying.await()
                val previous = async { session.repositoryFor(assertNotNull(session.viewer.value)).viewerLogin() }
                assertEquals("synthetic", next.await())
                finishRead.complete(Unit)
                assertIs<GithubSignedOutException>(previous.await().exceptionOrNull())
                assertEquals(token.accessToken, session.token())
            }
        }
    }

    @Test fun lateUnauthorizedCannotClearNewLogin() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        mock({ req ->
            if (req.headers[HttpHeaders.Authorization] == "Bearer old") {
                started.complete(Unit)
                release.await()
                respond("", HttpStatusCode.Unauthorized)
            } else respond(viewer)
        }) {
            val vault = SyntheticAccountVault()
            vault.putString("token", "old")
            vault.putString("login", "old-name")
            val session = SecureGithubSession(vault)
            coroutineScope {
                val late = async { session.repository.viewerLogin() }
                started.await()
                session.signOut()
                session.signIn(token).getOrThrow()
                release.complete(Unit)
                assertTrue(late.await().isFailure)
                assertEquals(token.accessToken, session.token())
            }
        }
    }

    @Test fun deviceFlowNeverForwardsSecretsOrFollowsRedirects() {
        var requests = 0
        mock({ req ->
            assertNull(req.headers[HttpHeaders.Authorization])
            assertNull(req.headers[HttpHeaders.Cookie])
            assertEquals("github.com", req.url.host)
            val code = "a".repeat(24)
            when (++requests) {
                1, 2 -> {
                    val host = if (requests == 1) "github.com.invalid" else "github.com"
                    respond("""{"device_code":"$code","user_code":"ABCD","verification_uri":"https://$host/login/device","expires_in":600}""")
                }
                3 -> respond("""{"error":"authorization_pending"}""")
                4 -> respond("""{"error":"expired_token"}""")
                else -> respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "https://invalid.example"))
            }
        }) { client ->
            val auth = GithubOAuthDeviceAuthRepository(client, CommunityRepo.CLIENT_ID)
            assertTrue(auth.start().isFailure)
            val code = auth.start().getOrThrow().deviceCode
            assertEquals(GithubDevicePollResult.Pending, auth.poll(code).getOrThrow())
            assertEquals(GithubDevicePollResult.Expired, auth.poll(code).getOrThrow())
            assertTrue(auth.poll(code).isFailure)
            assertEquals(5, requests)
            assertFailsWith<IllegalArgumentException> { client.post("https://invalid.example", emptyMap(), "") }
            assertFailsWith<IllegalArgumentException> { client.post("https://api.github.com/graphql", mapOf("cookie" to "x"), "") }
        }
    }

    @Test fun currentUnauthorizedClearsOnlyCommunityKeys() = mock({
        respond("", HttpStatusCode.Unauthorized)
    }) {
        val vault = SyntheticAccountVault()
        vault.putString("token", "active")
        vault.putString("login", "synthetic")
        vault.putString("accounts", "school")
        vault.putString("active_account", "school-active")
        val session = SecureGithubSession(vault)
        assertTrue(session.repository.viewerLogin().isFailure)
        assertNull(session.login.value)
        assertNull(vault.getString("login"))
        assertNull(vault.getString("token"))
        assertEquals("school", vault.getString("accounts"))
        assertEquals("school-active", vault.getString("active_account"))
    }

    @Test fun logoutWhileVerifyingCannotRecreateSession() {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        mock({
            started.complete(Unit)
            release.await()
            respond(viewer)
        }) {
            val vault = SyntheticAccountVault()
            val session = SecureGithubSession(vault)
            coroutineScope {
                val signIn = async { session.signIn(token) }
                started.await()
                session.signOut()
                release.complete(Unit)
                assertTrue(signIn.await().isFailure)
                assertNull(SecureGithubSession(vault).login.value)
                assertNull(vault.getString("token"))
            }
        }
    }

    @Test fun onlyTheMatchingAttachmentCanResolveOnceWithoutCredentials() {
        val id = "e7d911c0-a350-47aa-b287-656a4e1e6152"
        val media = "https://github.com/user-attachments/assets/$id"
        val image = "https://private-user-images.githubusercontent.com/123/456-$id.png?jwt=synthetic"
        var destination = image
        var again = false
        var imageFetches = 0
        mock({ req ->
            assertEquals(HttpMethod.Get, req.method)
            assertNull(req.headers[HttpHeaders.Authorization])
            assertNull(req.headers[HttpHeaders.Cookie])
            assertNull(req.headers[HttpHeaders.Referrer])
            if (req.url.host == "github.com") {
                respond("", HttpStatusCode.Found, headersOf(
                    HttpHeaders.Location to listOf(destination),
                    HttpHeaders.SetCookie to listOf("private=never"),
                ))
            } else {
                assertEquals(image, req.url.toString())
                imageFetches++
                if (again) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, media))
                else respond("image", headers = headersOf(HttpHeaders.ContentType, "image/png"))
            }
        }) { client ->
            assertEquals("image", client.picture(media)?.decodeToString())
            assertNull(client.picture("https://github.com/other/$id"))
            again = true
            assertNull(client.picture(media))
            assertEquals(2, imageFetches)
            for (bad in listOf(
                image.replace("https:", "http:"), image.replace(".com/", ".com:8443/"),
                image.replace(".com/", ".com.invalid/"), image.replace("https://", "https://user@"),
                image.replace(id, id.replaceFirst("e", "b")), image.replace("/123/", "/other/"),
                image.replace("private-user-images", "avatars"), "//example.invalid/image", "$image#other",
            )) {
                destination = bad
                assertNull(client.picture(media))
            }
            assertEquals(2, imageFetches)
        }
    }

    @Test fun ordinaryMediaUsesNoCredentialsAndCannotFollowRedirects() {
        var requests = 0
        mock({ req ->
            assertEquals(HttpMethod.Get, req.method)
            assertNull(req.headers[HttpHeaders.Authorization])
            assertNull(req.headers[HttpHeaders.Cookie])
            assertEquals("avatars.githubusercontent.com", req.url.host)
            if (++requests == 1) respond("image", headers = headersOf(HttpHeaders.ContentType, "image/png"))
            else respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://invalid.example"))
        }) { client ->
            val url = "https://avatars.githubusercontent.com/u/123"
            assertEquals(true, client.supportsPicture(url))
            assertEquals(false, client.supportsPicture("https://avatars.githubusercontent.com.invalid/u/123"))
            assertEquals(false, client.supportsPicture("https://user@avatars.githubusercontent.com/u/123"))
            assertEquals(false, client.supportsPicture("http://avatars.githubusercontent.com/u/123"))
            assertEquals(0, requests)
            assertEquals("image", client.picture(url)?.decodeToString())
            assertNull(client.picture(url))
            assertNull(client.picture("https://avatars.githubusercontent.com.invalid/u/123"))
            assertNull(client.picture("https://user@avatars.githubusercontent.com/u/123"))
            assertNull(client.picture("http://avatars.githubusercontent.com/u/123"))
            assertEquals(2, requests)
        }
    }
}
