@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.xjtu.toolbox.game.net

import com.xjtu.toolbox.platform.BleGatt
import com.xjtu.toolbox.platform.BleProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NearLinkLobbyTest {
    private class Radio(private val label: String, private val events: MutableList<String>) {
        private data class End(val token: Int, val events: NearLinkTestGatt)
        private var listener: End? = null
        private var guest: End? = null
        private var profile: BleProfile? = null
        private var nextToken = 0
        var available = true
        var stall = false
        var dropGuestFrames = false
        var joins = 0
        var lastGuestToken = 0
        val host = endpoint()
        val client = endpoint()

        private fun endpoint(): NearLinkTestGatt {
            lateinit var self: NearLinkTestGatt
            self = NearLinkTestGatt(
                available = { available },
                newToken = { --nextToken },
                openHost = { token, listen, opened ->
                    val end = End(token, self)
                    if (listen) {
                        profile = opened
                        listener = end
                    } else {
                        joins++
                        assertEquals(profile, opened)
                        lastGuestToken = token
                        events += "$label connect"
                        guest = end
                        if (!stall) {
                            listener?.signal(60)
                            end.signal(60)
                        }
                    }
                },
                sendHost = { token, frame ->
                    val target = if (listener?.token == token) guest else listener
                    if (target == null) "" else {
                        if (token != guest?.token || !dropGuestFrames) target.signal(61, frame)
                        "ok"
                    }
                },
                closeHost = { token ->
                    if (token == guest?.token) {
                        guest = null
                        if (!stall) {
                            listener?.signal(62)
                            listener = null
                        }
                        events += "$label guest close"
                    } else if (token == listener?.token) {
                        listener = null
                        guest?.signal(62)
                        guest = null
                        events += "$label host close"
                    }
                },
            )
            return self
        }

        private fun End.signal(code: Int, data: String = "") = events.receive(token, code, data)
    }

    private class Room(scope: CoroutineScope) {
        val events = mutableListOf<String>()
        val near = Radio("near", events)
        val ble = Radio("ble", events)
        val hosted = assertNotNull(MobileBleLobbyHost(ble.host) { near.host }.host(GameKind.GO, "9", false, scope))
        val qr = assertNotNull(OnlineQrPayload.decode(hosted.qrText))
        var loads = 0
        val client = MobileBleLobbyHost(ble.client) { loads++; near.client }

        suspend fun join(scope: CoroutineScope, lobby: OnlineLobbyHost = client, payload: OnlineQrPayload = qr): OnlineGameSession? {
            var result: OnlineGameSession? = null
            lobby.join(payload, GameKind.GO, scope) { if (it is JoinAttempt.Success) result = it.session }
            return result
        }
    }

    @Test fun usesSharedFramingAndHandshakeOverNearLink() = runTest {
        val room = Room(backgroundScope)
        assertEquals(1, room.qr.nearLinkRevision)
        val host = async { room.hosted.awaitGuest() }
        val guest = assertNotNull(room.join(backgroundScope))
        val accepted = assertNotNull(host.await())
        assertEquals("9", guest.resolvedRuleParam)
        assertFalse(guest.resolvedHostFirst)
        assertEquals(OnlineConnState.Playing, accepted.state.value)
        assertEquals(0, room.ble.joins)
        assertTrue("ble host close" in room.events)
        val move = async { accepted.events.first() }
        runCurrent()
        guest.sendLocalMove("测试着法".repeat(12))
        assertEquals(OnlineGameEvent.RemoteMove(1, "测试着法".repeat(12)), move.await())
        room.hosted.close()
        assertEquals(OnlineConnState.Playing, accepted.state.value)
        guest.close()
        accepted.close()
    }

    @Test fun oldAndUnknownQrUseBleWithoutLoadingNearLink() = runTest {
        for (revision in listOf(null, 2)) {
            val room = Room(backgroundScope)
            val payload = room.qr.copy(nearLinkRevision = revision)
            if (revision == null) assertFalse("nearLinkRevision" in OnlineQrPayload.encode(payload))
            val host = async { room.hosted.awaitGuest() }
            val guest = assertNotNull(room.join(backgroundScope, payload = payload))
            assertEquals(0, room.loads)
            assertEquals(1, room.ble.joins)
            assertNotNull(host.await()).close()
            guest.close()
        }
    }

    @Test fun timeoutClosesNearLinkBeforeBleAndIgnoresLateReady() = runTest {
        val room = Room(backgroundScope)
        room.near.stall = true
        val host = async { room.hosted.awaitGuest() }
        val joining = async { room.join(backgroundScope) }
        advanceTimeBy(7_001)
        val guest = assertNotNull(joining.await())
        assertNotNull(host.await()).close()
        room.near.client.receive(room.near.lastGuestToken, 60, "")
        assertEquals(listOf("near connect", "near guest close", "ble connect"), room.events.take(3))
        assertEquals(1, room.ble.joins)
        guest.close()
    }

    @Test fun unavailableNearLinkFallsBackAndBleOnlyHostOmitsTheOffer() = runTest {
        val room = Room(backgroundScope)
        val host = async { room.hosted.awaitGuest() }
        room.near.available = false
        val guest = assertNotNull(room.join(backgroundScope))
        assertEquals(0, room.near.joins)
        assertEquals(1, room.ble.joins)
        assertNotNull(host.await()).close()
        guest.close()

        val bleOnly = assertNotNull(MobileBleLobbyHost(room.ble.host) { room.near.host }
            .host(GameKind.GO, null, true, backgroundScope))
        assertNull(assertNotNull(OnlineQrPayload.decode(bleOnly.qrText)).nearLinkRevision)
        bleOnly.close()
    }

    @Test fun competingTransportsOnlyOneCompletesTheSharedHandshake() = runTest {
        val room = Room(backgroundScope)
        val host = async { room.hosted.awaitGuest() }
        val nearOnly = object : BleGatt by room.ble.client {
            override fun enabled() = false
        }
        val nearGuest = async { room.join(backgroundScope, MobileBleLobbyHost(nearOnly) { room.near.client }) }
        val bleGuest = async { room.join(backgroundScope, MobileBleLobbyHost(room.ble.client) { null }) }
        val accepted = assertNotNull(host.await())
        val winners = listOfNotNull(nearGuest.await(), bleGuest.await())
        assertEquals(1, winners.size)
        winners.single().close()
        accepted.close()
    }

    @Test fun failedHandshakeFallsBackAndCancellationDoesNot() = runTest {
        val room = Room(backgroundScope)
        room.near.dropGuestFrames = true
        val host = async { room.hosted.awaitGuest() }
        val guest = assertNotNull(room.join(backgroundScope))
        assertNotNull(host.await()).close()
        guest.close()
        assertEquals(1, room.ble.joins)
        assertTrue(room.events.indexOf("near guest close") in 0 until room.events.indexOf("ble connect"))

        val cancelled = Room(backgroundScope)
        cancelled.near.stall = true
        val waiting = async { cancelled.hosted.awaitGuest() }
        val joining = async { cancelled.join(backgroundScope) }
        runCurrent()
        joining.cancelAndJoin()
        assertEquals(0, cancelled.ble.joins)
        assertTrue("near guest close" in cancelled.events)
        cancelled.hosted.close()
        assertNull(waiting.await())
    }
}
