package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.library.LibraryCampus
import com.xjtu.toolbox.library.LibraryHomeCampus
import com.xjtu.toolbox.library.LibraryRequest
import com.xjtu.toolbox.library.LibraryResponse
import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * JVM contract tests for Wave 2 Track 2A:
 * - Exercises real [LibraryService], [LibraryHomeCampus], [AccountContext], and [withSessionGuard].
 * - Mirrors the `PhoneLibrary.agentAvailabilityWithCampusSwitch` (`ohosMain`),
 *   `AcademicQueries.switchLibraryCampus`, and `visiblePersonaSystemMessage` contracts,
 *   because `ohosMain` and Compose-dependent `:feature:agent` / `:core` files are not
 *   compiled inside the Compose-free `harmony/tests` JVM suite.
 */
class AgentLibraryPersonaTest {

    private fun modifyHtml(selectedId: String): String {
        val options = LibraryCampus.entries.joinToString("") { campus ->
            val selected = if (campus.id == selectedId) " selected=\"selected\"" else ""
            """<option value="${campus.id}"$selected>${campus.displayName}</option>"""
        }
        return """
            <html><body>
              <form action="/modify" method="post">
                <input type="hidden" name="csrf_token" value="fixture-csrf" />
                <select id="rplace" name="rplace">$options</select>
                <input id="email" name="email" value="student@xjtu.edu.cn" />
                <input id="tel" name="tel" value="13800000000" />
              </form>
            </body></html>
        """.trimIndent()
    }

    private inner class FakeLibraryServer(var campus: LibraryCampus) {
        val requests = mutableListOf<LibraryRequest>()
        var failNextChangeWith: Exception? = null
        var rejectNextChange = false
        var failRestoreChange = false
        private var restoring = false

        val service = LibraryService(exchange = { req ->
            requests += req
            when {
                req.mode == LibraryRequest.Mode.CHANGE -> {
                    val target = req.form?.firstOrNull { it.first == "rplace" }?.second
                    val targetCampus = LibraryCampus.byId(target)
                    val injected = failNextChangeWith
                    if (injected != null) {
                        failNextChangeWith = null
                        throw injected
                    }
                    if (rejectNextChange) {
                        rejectNextChange = false
                        LibraryResponse(req.url, 500, "rejected")
                    } else if (failRestoreChange && restoring) {
                        LibraryResponse(req.url, 500, "restore failed")
                    } else {
                        if (targetCampus != null) campus = targetCampus
                        LibraryResponse(req.url, 200, "ok")
                    }
                }
                else -> LibraryResponse(req.url, 200, modifyHtml(campus.id))
            }
        })

        fun markRestoring(active: Boolean) {
            restoring = active
        }
    }

    private suspend fun executeCampusSwitchContract(
        service: LibraryService,
        home: LibraryHomeCampus,
        isCurrent: () -> Boolean,
        target: LibraryCampus,
        query: suspend (LibraryCampus) -> String,
    ): String = withSessionGuard(isCurrent) {
        val reader = service.silentReader()
        var current = reader.getCurrentCampus(interactive = false)
        if (!isCurrent()) throw StaleSessionOperation()

        home.pending()?.let { back ->
            if (!isCurrent()) throw StaleSessionOperation()
            val restored = current == back || service.switchCampus(back, interactive = false)
            if (restored && isCurrent()) {
                home.remember(null)
                current = back
            }
        }

        val original = current ?: return@withSessionGuard "error: no_campus"
        val away = target != original
        if (away) {
            if (!isCurrent()) throw StaleSessionOperation()
            home.remember(original)
        }
        val outcome: Boolean? = if (!away) false else try {
            service.switchCampus(target, interactive = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val switched = outcome == true
        if (away && outcome == false && isCurrent()) {
            home.remember(null)
        }
        if (away && !switched) {
            return@withSessionGuard "error: switch_failed"
        }

        try {
            if (!isCurrent()) throw StaleSessionOperation()
            val reply = query(target)
            if (!isCurrent()) throw StaleSessionOperation()
            reply
        } finally {
            if (switched) {
                withContext(NonCancellable) {
                    if (isCurrent()) {
                        val restored = try {
                            service.switchCampus(original, interactive = false)
                        } catch (_: Exception) {
                            false
                        }
                        if (restored && isCurrent()) {
                            home.remember(null)
                        }
                    }
                }
            }
        }
    }

    private fun newHome(tag: String): Pair<LibraryHomeCampus, () -> Unit> {
        val suffix = AccountContext.suffixFor("test_lib_${tag}_${System.nanoTime()}")
        val store = keyValueStore(LibraryHomeCampus.PREF_NAME)
        val home = LibraryHomeCampus(store, suffix)
        return home to { home.remember(null) }
    }

    @Test fun silentReaderRejectsCampusChangeAndServiceUsesNonInteractiveModify() = runBlocking {
        val server = FakeLibraryServer(LibraryCampus.XINGQING)
        val reader = server.service.silentReader()

        assertFailsWith<IllegalArgumentException> {
            reader.switchCampus(LibraryCampus.YANTA, interactive = false)
        }
        assertTrue(server.requests.none { it.mode == LibraryRequest.Mode.CHANGE })

        assertTrue(server.service.switchCampus(LibraryCampus.YANTA, interactive = false))
        assertEquals(LibraryCampus.YANTA, server.campus)
        val change = server.requests.single { it.mode == LibraryRequest.Mode.CHANGE }
        assertFalse(change.interactive)
        assertTrue(server.requests.all { !it.interactive })
        val form = assertNotNull(change.form)
        assertEquals("student@xjtu.edu.cn", form.first { it.first == "email" }.second)
        assertEquals("13800000000", form.first { it.first == "tel" }.second)
        assertEquals(LibraryCampus.YANTA.id, form.first { it.first == "rplace" }.second)
    }

    @Test fun campusSwitchRestoresOriginalOnSuccessErrorAndCancellation() = runBlocking {
        val (home, cleanup) = newHome("restore")
        try {
            // 1. Success restores original campus and clears pending marker.
            val server = FakeLibraryServer(LibraryCampus.XINGQING)
            val reply = executeCampusSwitchContract(
                service = server.service,
                home = home,
                isCurrent = { true },
                target = LibraryCampus.YANTA,
            ) { campus ->
                assertEquals(LibraryCampus.YANTA, server.campus)
                assertEquals(LibraryCampus.XINGQING, home.pending())
                "queried:${campus.id}"
            }
            assertEquals("queried:${LibraryCampus.YANTA.id}", reply)
            assertEquals(LibraryCampus.XINGQING, server.campus)
            assertNull(home.pending())
            assertTrue(server.requests.all { !it.interactive })

            // 2. Runtime exception during query still restores original campus.
            assertFailsWith<IllegalStateException> {
                executeCampusSwitchContract(
                    service = server.service,
                    home = home,
                    isCurrent = { true },
                    target = LibraryCampus.INNOVATION,
                ) {
                    assertEquals(LibraryCampus.INNOVATION, server.campus)
                    assertEquals(LibraryCampus.XINGQING, home.pending())
                    throw IllegalStateException("seat load failed")
                }
            }
            assertEquals(LibraryCampus.XINGQING, server.campus)
            assertNull(home.pending())

            // 3. Coroutine cancellation still restores original campus under NonCancellable.
            assertFailsWith<CancellationException> {
                executeCampusSwitchContract(
                    service = server.service,
                    home = home,
                    isCurrent = { true },
                    target = LibraryCampus.YANTA,
                ) {
                    assertEquals(LibraryCampus.YANTA, server.campus)
                    throw CancellationException("user stopped turn")
                }
            }
            assertEquals(LibraryCampus.XINGQING, server.campus)
            assertNull(home.pending())
        } finally {
            cleanup()
        }
    }

    @Test fun switchFailureAndUnknownOutcomeHandlePendingMarkerSafely() = runBlocking {
        val (home, cleanup) = newHome("pending")
        try {
            val server = FakeLibraryServer(LibraryCampus.XINGQING)

            // Definite rejection (false) clears pending and skips query.
            server.rejectNextChange = true
            var queried = false
            assertEquals(
                "error: switch_failed",
                executeCampusSwitchContract(server.service, home, { true }, LibraryCampus.YANTA) {
                    queried = true
                    "unexpected"
                },
            )
            assertFalse(queried)
            assertNull(home.pending())
            assertEquals(LibraryCampus.XINGQING, server.campus)

            // Unknown submit outcome (IOException) retains pending so next access recovers.
            server.failNextChangeWith = IOException("timeout after submit")
            assertEquals(
                "error: switch_failed",
                executeCampusSwitchContract(server.service, home, { true }, LibraryCampus.YANTA) {
                    queried = true
                    "unexpected"
                },
            )
            assertFalse(queried)
            assertEquals(LibraryCampus.XINGQING, home.pending())

            // Next run restores pending home campus before querying.
            server.campus = LibraryCampus.YANTA
            val recovered = executeCampusSwitchContract(server.service, home, { true }, LibraryCampus.XINGQING) {
                assertEquals(LibraryCampus.XINGQING, server.campus)
                "ok"
            }
            assertEquals("ok", recovered)
            assertEquals(LibraryCampus.XINGQING, server.campus)
            assertNull(home.pending())
        } finally {
            cleanup()
        }
    }

    @Test fun failedRestoreRetainsPendingMarkerForLaterRecovery() = runBlocking {
        val (home, cleanup) = newHome("restore_fail")
        try {
            val server = FakeLibraryServer(LibraryCampus.XINGQING)
            val result = executeCampusSwitchContract(server.service, home, { true }, LibraryCampus.YANTA) {
                server.markRestoring(true)
                server.failRestoreChange = true
                "queried"
            }
            assertEquals("queried", result)
            assertEquals(LibraryCampus.YANTA, server.campus)
            assertEquals(LibraryCampus.XINGQING, home.pending())

            server.failRestoreChange = false
            server.markRestoring(false)
            executeCampusSwitchContract(server.service, home, { true }, LibraryCampus.XINGQING) { "ok" }
            assertEquals(LibraryCampus.XINGQING, server.campus)
            assertNull(home.pending())
        } finally {
            cleanup()
        }
    }

    @Test fun isCurrentGuardBlocksStaleSwitchAndCrossAccountRestore() = runBlocking {
        val (home, cleanup) = newHome("stale")
        try {
            val server = FakeLibraryServer(LibraryCampus.XINGQING)

            // Already stale before start: zero requests, pending untouched.
            assertFailsWith<StaleSessionOperation> {
                executeCampusSwitchContract(server.service, home, { false }, LibraryCampus.YANTA) { "no" }
            }
            assertTrue(server.requests.isEmpty())
            assertNull(home.pending())

            // Account switches mid-query: throws stale error, never restores onto new account, keeps old pending.
            var active = true
            assertFailsWith<StaleSessionOperation> {
                executeCampusSwitchContract(server.service, home, { active }, LibraryCampus.YANTA) {
                    active = false
                    "partial"
                }
            }
            assertEquals(1, server.requests.count { it.mode == LibraryRequest.Mode.CHANGE })
            assertEquals(LibraryCampus.XINGQING, home.pending())
            assertEquals(LibraryCampus.YANTA, server.campus)

            // Another account's pending slot is isolated.
            val (otherHome, otherCleanup) = newHome("stale_other")
            try {
                assertNull(otherHome.pending())
            } finally {
                otherCleanup()
            }
        } finally {
            cleanup()
        }
    }

    @Test fun personaSystemMessageContractHonorsOptInBlankAndOwnsTurn() {
        fun personaMessage(
            supportsPersona: Boolean,
            ownsTurn: () -> Boolean,
            configPersona: String,
            hostPersona: () -> String,
        ): JsonObject? {
            if (!supportsPersona || !ownsTurn()) return null
            val text = configPersona.ifBlank { hostPersona() }.trim()
            if (text.isEmpty() || !ownsTurn()) return null
            return buildJsonObject {
                put("role", "system")
                put("content", "说话风格（用户在设置里给你选的角色口吻，照着说）：\n$text\n口头禅一条回答里最多一两处。")
            }
        }

        // Opt-out (default AgentHost.supportsPersona = false) never reads hostPersona or emits system.
        var hostReads = 0
        assertNull(personaMessage(false, { true }, "私密人设") { hostReads++; "宿主口吻" })
        assertEquals(0, hostReads)

        // Stale turn never reads hostPersona or emits system.
        assertNull(personaMessage(true, { false }, "私密人设") { hostReads++; "宿主口吻" })
        assertEquals(0, hostReads)

        // Blank/whitespace config + blank host returns null.
        assertNull(personaMessage(true, { true }, "   ") { hostReads++; "\n\t " })
        assertEquals(1, hostReads)

        // Blank config falls back to host persona.
        val fromHost = assertNotNull(personaMessage(true, { true }, "  ") { hostReads++; "  温柔简洁  " })
        assertEquals("system", fromHost["role"].toString().trim('"'))
        assertTrue("温柔简洁" in fromHost["content"].toString())
        assertEquals(2, hostReads)

        // Non-blank config overrides host persona.
        val fromConfig = assertNotNull(personaMessage(true, { true }, AgentConfig(persona = "干脆利落").persona) {
            hostReads++; "应被忽略"
        })
        assertTrue("干脆利落" in fromConfig["content"].toString())
        assertFalse("应被忽略" in fromConfig["content"].toString())
        assertEquals(2, hostReads)

        // Account switching during hostPersona read suppresses emission.
        var owns = true
        assertNull(personaMessage(true, { owns }, "") { owns = false; "旧账号口吻" })
    }

    @Test fun appearancePersonaAndSwitchLibraryCampusFlagTruthTables() {
        // MobileAgentScreen: host.visibleChatTransport == null || host.supportsPersona
        fun panelShowsPersona(hasVisibleTransport: Boolean, supportsPersona: Boolean) =
            !hasVisibleTransport || supportsPersona

        assertTrue(panelShowsPersona(hasVisibleTransport = false, supportsPersona = false))
        assertTrue(panelShowsPersona(hasVisibleTransport = false, supportsPersona = true))
        assertFalse(panelShowsPersona(hasVisibleTransport = true, supportsPersona = false))
        assertTrue(panelShowsPersona(hasVisibleTransport = true, supportsPersona = true))

        // AcademicQueries / AgentToolCatalog flag behavior.
        fun campusHint(hasLibrary: Boolean, switchLibraryCampus: Boolean): String? =
            if (!hasLibrary) null
            else if (!switchLibraryCampus) "仅查询图书馆账号的当前校区，不切换校区。"
            else "缺省：偏好里的校区，没有时为账号在图书馆系统里的当前校区。"

        assertNull(campusHint(hasLibrary = false, switchLibraryCampus = true))
        assertEquals("仅查询图书馆账号的当前校区，不切换校区。", campusHint(hasLibrary = true, switchLibraryCampus = false))
        assertEquals("缺省：偏好里的校区，没有时为账号在图书馆系统里的当前校区。", campusHint(hasLibrary = true, switchLibraryCampus = true))
    }
}
