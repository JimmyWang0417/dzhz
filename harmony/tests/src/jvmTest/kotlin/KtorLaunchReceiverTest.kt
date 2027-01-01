package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.mobile.KtorLaunchIntent
import com.xjtu.toolbox.mobile.KtorLaunchReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KtorLaunchReceiverTest {
    private var epoch = 1L
    private val session = LaunchSession { epoch }
    private val queue = Channel<KtorLaunchIntent>(Channel.UNLIMITED)
    private val receiver = KtorLaunchReceiver(queue::receive, session::generation)
    private val opened = mutableListOf<String>()

    private fun bind(owner: Long): () -> Unit {
        session.restored(owner)
        return receiver.bind({ owner == epoch }) { intent, valid ->
            assertTrue(valid())
            opened += intent.text
        }
    }

    @Test fun coldStartAndQueuedIntentsStayWithTheirGeneration() = runTest {
        backgroundScope.launch { receiver.collect() }
        queue.send(KtorLaunchIntent(true, "cold", session.generation()))
        epoch++
        bind(epoch)
        testScheduler.runCurrent()
        val old = session.generation()
        queue.send(KtorLaunchIntent(true, "old share", old, listOf(byteArrayOf(1))))
        queue.send(KtorLaunchIntent(false, "old link", old))
        epoch++
        bind(epoch)
        queue.send(KtorLaunchIntent(true, "new", session.generation()))
        testScheduler.runCurrent()
        assertEquals(listOf("cold", "new"), opened)
    }

    @Test fun shareArrivingBetweenWorkspacesIsNotLost() = runTest {
        val release = bind(epoch)
        backgroundScope.launch { receiver.collect() }
        testScheduler.runCurrent() // old workspace is waiting for a launch
        epoch++
        queue.send(KtorLaunchIntent(true, "new", session.generation()))
        testScheduler.runCurrent()
        assertTrue(opened.isEmpty())
        bind(epoch)
        release() // late disposal must not remove the new binding
        testScheduler.runCurrent()
        assertEquals(listOf("new"), opened)
    }

    @Test fun switchingDuringImageSaveInvalidatesCallbacksButKeepsReceiverAlive() = runTest {
        val saved = CompletableDeferred<Unit>()
        val owner = epoch
        session.restored(owner)
        var lateCallback: (() -> Boolean)? = null
        receiver.bind({ epoch == owner }) { _, valid ->
            lateCallback = valid
            saved.await()
            if (valid()) opened += "old"
            throw CancellationException("previous account")
        }
        backgroundScope.launch { receiver.collect() }
        queue.send(KtorLaunchIntent(true, "old", session.generation()))
        testScheduler.runCurrent()
        assertTrue(checkNotNull(lateCallback)())
        epoch++
        bind(epoch)
        assertFalse(checkNotNull(lateCallback)())
        saved.complete(Unit)
        queue.send(KtorLaunchIntent(false, "new", session.generation()))
        testScheduler.runCurrent()
        assertEquals(listOf("new"), opened)
    }
}
