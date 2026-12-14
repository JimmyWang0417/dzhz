package com.xjtu.toolbox.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** An operation became obsolete, without cancelling its caller's periodic loop. */
class StaleSessionOperation : CancellationException("业务会话已切换")

private class SessionGuard(val current: () -> Boolean) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SessionGuard>
}

suspend fun <T> withSessionGuard(isCurrent: () -> Boolean, block: suspend () -> T): T {
    val parent = currentCoroutineContext()[SessionGuard]
    return withContext(SessionGuard { isCurrent() && parent?.current?.invoke() != false }) {
        checkSessionGuard()
        block()
    }
}

suspend fun checkSessionGuard() {
    if (currentCoroutineContext()[SessionGuard]?.current?.invoke() == false) throw StaleSessionOperation()
}
