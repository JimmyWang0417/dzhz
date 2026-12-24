package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ss.SsActivity
import com.xjtu.toolbox.ss.SsActivityDetail
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsActivityStatus
import com.xjtu.toolbox.ss.SsApplyMode
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentSharedContractsTest {
    @Test fun hashedAgentMemoryStorePersistsAcrossRestartsWithoutRowRouting() {
        val account = "20260001"
        val name = "agent_memory_" + casSha256(account.encodeToByteArray()).toHexString()
        assertFalse(isPhoneSessionStore(name))
        assertNull(CollectionRows.layout(name))
        assertTrue(isPhoneSessionStore("agent_memory_session_0"))

        val store = keyValueStore(name)
        try {
            store.putString("k", "v")
            assertEquals("v", keyValueStore(name).getString("k"))
            store.clear()
            assertNull(keyValueStore(name).getString("k"))
        } finally {
            store.clear()
        }
    }

    @Test fun selfTodoPartitionsKeepSyncedItemsSeparateFromLocalAndAgentTodos() {
        val id = System.nanoTime().toString()
        val a = "agent_todo_a_$id"
        val b = "agent_todo_b_$id"
        try {
            val added = assertNotNull(SelfTodoStore.create("交实验报告", source = "agent", account = a))
            val synced = assertNotNull(SelfTodoStore.create("滴答同步", source = "dida", account = a))
            assertTrue(SelfTodoStore.open(b).isEmpty())
            val localA = SelfTodoStore.open(a).filter { it.source == "local" || it.source == "agent" }
            assertEquals(listOf(added.id), localA.map { it.id })
            SelfTodoStore.complete(added.id, account = a)
            assertTrue(SelfTodoStore.open(a).none { it.id == added.id })
            assertTrue(SelfTodoStore.open(a).any { it.id == synced.id })
        } finally {
            keyValueStore("self_todos${com.xjtu.toolbox.platform.collectionSuffix(a)}").clear()
            keyValueStore("self_todos${com.xjtu.toolbox.platform.collectionSuffix(b)}").clear()
        }
    }

    @Test fun ssActivityEndpointsAndApplyBlockersEnforceWriteBoundaries() {
        assertTrue(SsActivityEndpoint.LIST.readOnly)
        assertTrue(SsActivityEndpoint.DETAIL.readOnly)
        assertTrue(SsActivityEndpoint.MINE.readOnly)
        assertFalse(SsActivityEndpoint.CHECK.readOnly)
        assertFalse(SsActivityEndpoint.APPLY.readOnly)
        assertFalse(SsActivityEndpoint.CANCEL.readOnly)
        assertFalse(SsActivityEndpoint.SIGN.readOnly)

        val base = SsActivity(
            id = "hd-1", title = "讲座", type = "学术", org = "教务",
            start = "2026-12-30 14:00:00", end = "2026-12-30 16:00:00",
            status = SsActivityStatus.UPCOMING, participants = 10, points = "1", cover = null,
        )
        val open = SsActivityDetail(
            base = base, contentHtml = "", notice = "", place = "主楼",
            needApply = true, applyMode = SsApplyMode.ONE_CLICK,
            applyStart = "2026-12-20 00:00:00", applyEnd = "2026-12-29 23:59:59",
            quota = 100, needReview = false, applied = false, canCancel = false, onsiteSignIn = false,
        )
        val now = LocalDateTime(2026, 12, 24, 12, 0)
        assertNull(open.applyBlocker(now))
        assertNotNull(open.copy(applied = true).applyBlocker(now))
        assertNotNull(open.copy(needApply = false).applyBlocker(now))
        assertNotNull(open.copy(applyMode = SsApplyMode.GROUP).applyBlocker(now))
        assertNotNull(open.copy(applyEnd = "2026-12-23 23:59:59").applyBlocker(now))
        assertNotNull(open.copy(base = base.copy(status = SsActivityStatus.ENDED)).applyBlocker(now))
    }
}
