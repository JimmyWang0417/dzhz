package com.xjtu.toolbox.game.net

import com.xjtu.toolbox.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.test.*

class MobileBleLobbyTest {
    private class Pipe : BleLink {
        lateinit var other: Pipe
        val frames = Channel<ByteArray>(512)
        override val maxPayload = 20
        override val incoming = frames.receiveAsFlow()
        override suspend fun send(value: ByteArray) {
            assertTrue(value.size <= maxPayload)
            other.frames.send(value)
        }
        override fun close() { frames.close(); other.frames.close() }
    }

    private class Radio : BleGatt, BleListener {
        val first = Pipe()
        val second = Pipe()
        init { first.other = second; second.other = first }
        var profile: BleProfile? = null
        var allowed = true
        var scans = 0
        var closed = false
        var wait = false
        override fun permitted() = allowed
        override fun enabled() = true
        override fun advertise(profile: BleProfile): BleListener {
            this.profile = profile
            return this
        }
        override suspend fun accept(timeoutMs: Long): BleLink {
            assertEquals(180_000L, timeoutMs)
            if (wait) awaitCancellation()
            return first
        }
        override suspend fun connect(profile: BleProfile, timeoutMs: Long): BleLink {
            assertEquals(15_000L, timeoutMs)
            assertEquals(this.profile, profile)
            scans++
            return second
        }
        override fun close() { closed = true; first.close() }
    }

    @Test fun allBoardsShareTheSameHandshake() = runBlocking {
        for (kind in GameKind.entries) {
            val radio = Radio()
            val lobby = MobileBleLobbyHost(radio)
            val room = assertNotNull(lobby.host(kind, "中文参数".repeat(5), false, this))
            val payload = assertNotNull(OnlineQrPayload.decode(room.qrText))
            val host = async { room.awaitGuest() }
            var guest: OnlineGameSession? = null
            try {
                lobby.join(payload, kind, this) { if (it is JoinAttempt.Success) guest = it.session }
                val active = assertNotNull(guest)
                assertEquals("中文参数".repeat(5), active.resolvedRuleParam)
                assertFalse(active.resolvedHostFirst)
                val session = assertNotNull(host.await())
                assertEquals(OnlineConnState.Playing, session.state.value)
                assertEquals(1, radio.scans)
                room.close()
                assertFalse(radio.closed)
                session.close()
            } finally {
                guest?.close()
                room.close()
            }
        }
    }

    @Test fun rejectionNeverScansOrAdvertises() = runBlocking {
        val radio = Radio()
        val lobby = MobileBleLobbyHost(radio)
        val bad = OnlineQrPayload(game = "go", token = "test", ble = OnlineQrPayload.BleInfo("invalid"))
        lobby.join(bad, GameKind.GO, this) { assertFalse(it is JoinAttempt.Success) }
        radio.allowed = false
        assertNull(lobby.host(GameKind.GO, null, true, this))
        lobby.join(bad, GameKind.GO, this) { assertTrue(it is JoinAttempt.Failed) }
        assertEquals(0, radio.scans)
        assertNull(radio.profile)
    }

    @Test fun cancelledWaitClosesListener() = runBlocking {
        val radio = Radio().apply { wait = true }
        val room = assertNotNull(MobileBleLobbyHost(radio).host(GameKind.GO, null, true, this))
        val job = launch(start = CoroutineStart.UNDISPATCHED) { room.awaitGuest() }
        job.cancelAndJoin()
        assertTrue(radio.closed)
    }
}
