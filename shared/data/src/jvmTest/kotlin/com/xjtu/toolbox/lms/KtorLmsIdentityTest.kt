package com.xjtu.toolbox.lms

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KtorLmsIdentityTest {
    @Test fun duplicateCloseDoesNotBlockLmsAndNestedPagesStillRequireClosing() = runTest {
        val identity = KtorLmsIdentity()
        identity.beginWeb()
        identity.beginWeb()
        identity.endWeb()
        assertFailsWith<KtorLmsBusyException> { identity.verify { 1 } }
        identity.endWeb()
        val version = identity.verify { 1 }
        identity.endWeb()
        assertEquals(version, identity.verify { error("already validated") })
        assertEquals(1, identity.checkProfile(version, 1))
    }

    @Test fun lateProfileCannotBindAfterWebLoginOrReplaceAnotherOwner() = runTest {
        val identity = KtorLmsIdentity()
        val started = CompletableDeferred<Unit>()
        val late = CompletableDeferred<Int>()
        val first = async {
            assertFailsWith<KtorLmsBusyException> {
                identity.verify { started.complete(Unit); late.await() }
            }
        }
        started.await()
        identity.beginWeb()
        identity.endWeb()
        val version = identity.verify { 2 }
        late.complete(1)
        first.await()
        assertEquals(2, identity.checkProfile(version, 2))
        identity.beginWeb()
        identity.endWeb()
        assertFailsWith<KtorLmsExpired> { identity.verify { 1 } }
    }
}
