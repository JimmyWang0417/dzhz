package com.xjtu.toolbox.main

import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinLevel
import com.xjtu.toolbox.bulletin.BulletinStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** 首页的投票：没发出去的不能算投过；在同一台手机的另一个盒子里投过的不再提示。 */
class LaunchBulletinsPollTest {
    private val poll = Bulletin(
        id = "p1", level = BulletinLevel.INFO, title = "晚饭吃什么", body = "", mustAck = false, block = false, options = listOf("面", "饭"),
    )
    private val feed = """{"bulletins":[{"id":"p1","title":"晚饭吃什么","body":"选一个","options":["面","饭"]}]}"""

    @BeforeTest
    fun clear() = keyValueStore("bulletin_store").clear()

    private fun launch(
        vote: suspend (String, List<String>) -> Unit = { _, _ -> },
        votesOf: (suspend (List<String>) -> Map<String, List<String>>)? = null,
    ) = LaunchBulletins(
        versionName = "6.7.0", versionCode = 120, scope = CoroutineScope(Dispatchers.Unconfined),
        updates = object : LaunchUpdateHost {
            override fun heroNotice(): Bulletin? = null
            override fun dismissHeroNotice(id: String) = Unit
            override fun openUpdate(fallbackUrl: String?) = Unit
        },
        fetch = { feed }, vote = vote, openUrl = {}, votesOf = votesOf,
    )

    @Test
    fun `没发出去的投票不记成投过，发出去的才记`() {
        launch(vote = { _, _ -> error("没有网络") }).submitPoll(poll, listOf("面"))
        assertNull(BulletinStore().myVote("p1"))
        assertTrue("p1" !in BulletinStore().ackedIds, "首页那条还要留着，让人能再投")

        launch().submitPoll(poll, listOf("面"))
        assertEquals(listOf("面"), BulletinStore().myVote("p1"))
    }

    @Test
    fun `别的盒子投过的不再提示，问过一次就不再问`() = runBlocking {
        var asked = 0
        val answered = launch(votesOf = { ids -> asked++; ids.associateWith { listOf("饭") } })
        answered.present(answered.refresh())
        assertEquals(emptyList(), answered.hero.map { it.id })
        assertEquals(listOf("饭"), BulletinStore().myVote("p1"))

        clear()
        val open = launch(votesOf = { ids -> asked++; ids.associateWith { emptyList() } })
        open.present(open.refresh())
        open.present(open.refresh())
        assertEquals(listOf("p1"), open.hero.map { it.id })
        assertEquals(2, asked)
    }

    @Test
    fun `问不到时照常提示，下次再问`() = runBlocking {
        var asked = 0
        val bulletins = launch(votesOf = { asked++; error("没有网络") })
        repeat(2) { bulletins.present(bulletins.refresh()) }
        assertEquals(listOf("p1"), bulletins.hero.map { it.id })
        assertEquals(2, asked)
    }
}
