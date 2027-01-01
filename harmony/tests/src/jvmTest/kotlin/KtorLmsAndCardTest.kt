package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.auth.CampusCardLogin
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.card.CampusCardApi
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.card.TodaySpendSummary
import com.xjtu.toolbox.widget.BalanceCardStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondRedirect
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorLmsAndCardTest {
    private val originalAccount = AccountContext.activeAccountId
    private val originalType = AccountContext.activeAccountType
    private val originalEpoch = AccountContext.switchEpoch
    private val vault = SyntheticAccountVault()
    private val store = AccountStore { vault }
    private val accountId = "lms-card-fixture-1"
    private val widgetDay = todayOnCampus()

    private val cookieVaults = mutableMapOf<String, SyntheticAccountVault>()
    private val accounts = KtorAccounts(
        store = store,
        clearBrowser = {},
        clearMemory = {},
        deleteData = {},
        clearAgentConfig = {},
        cookieStore = { cookieVaults.getOrPut(it) { SyntheticAccountVault() } },
        clientFactory = { cookies ->
            CasClient.create(cookies, engine = MockEngine { req ->
            val url = req.url.toString()
            when {
                url == CampusCardLogin.LOGIN_URL ->
                    respondRedirect("${CampusCardLogin.BASE_URL}/plat/?ticket=fixture")
                url == "${CampusCardLogin.BASE_URL}/plat/?ticket=fixture" ->
                    respond("landing")
                url == CampusCardLogin.TOKEN_URL ->
                    respond("""{"access_token":"tok"}""")
                url == CampusCardLogin.USER_URL ->
                    respond("""{"code":200,"data":{"cardAccount":"card-1","name":"测试","sno":"2200"}}""")
                url == CampusCardApi.CARD_URL ->
                    respond("""{"code":200,"data":{"card":[{"elec_accamt":12345,"unsettle_amount":50,"barflag":0,"freezeflag":0,"expdate":"20300901","cardname":"学生卡"}]}}""")
                url == XJTULogin.JWXT_URL ->
                    respondRedirect("https://login.xjtu.edu.cn/cas/login?service=fixture")
                req.url.encodedPath == "/cas/jwt/publicKey" -> respond(publicKey)
                req.url.encodedPath == "/cas/login" && req.method == HttpMethod.Get ->
                    respond("""<input name="execution" value="fixture"><script>mfaEnabled=false</script>""")
                req.url.encodedPath == "/cas/login" && req.method == HttpMethod.Post ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, XJTULogin.JWXT_URL + "?ticket=synthetic"))
                else -> error("Unexpected request: $url")
            }
        })
    })

    @BeforeTest fun setup() {
        AccountContext.activeAccountId = null
        BalanceCardStore(accountId).clear()
    }

    @AfterTest fun cleanup() {
        BalanceCardStore(accountId).clear()
        AccountContext.activeAccountId = originalAccount
        AccountContext.activeAccountType = originalType
        AccountContext.switchEpoch = originalEpoch
    }

    private suspend fun login(): Long {
        store.upsert(
            Account(accountId, "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()),
            setActive = true,
        )
        accounts.restore()
        return accounts.state.value.epoch
    }

    @Test fun ktorLmsSourceParsesIdentityCoursesTodosAndGuardsWebTransitions() {
        runBlocking {
        var profileId = 101
        val seen = mutableListOf<Pair<String, String?>>()
        val identity = KtorLmsIdentity()
        val source = KtorLmsSource(
            http = { url, form ->
                seen += url to form
                when {
                    url.endsWith(LmsIndexProfile.PROFILE) -> """{"id":$profileId}"""
                    url.endsWith(LMS_MY_COURSES_PATH) ->
                        """{"courses":[{"id":7,"name":"高等数学","course_code":"MATH101"}]}"""
                    url.endsWith(LMS_TODOS_PATH) ->
                        """{"todo_list":[{"type":"homework","id":9,"course_id":7,"course_name":"高等数学","title":"作业一","end_time":"2026-12-31T23:59:00Z"}]}"""
                    else -> error("Unexpected LMS url: $url")
                }
            },
            identity = identity,
            postReceipt = { 0 },
            rmsRequest = { null },
        )

        assertFalse(source.supportsDownload)
        assertFalse(source.supportsVideoQueue)
        assertNull(source.replayQueueChanges)

        assertEquals(101, source.currentUserId())
        val courses = source.myCourses()
        assertEquals(listOf(7 to "高等数学"), courses.map { it.id to it.name })
        val todos = source.todos()
        assertEquals(listOf(9 to "作业一"), todos.map { it.id to it.title })
        assertTrue(seen.any { it.first.endsWith(LMS_MY_COURSES_PATH) && it.second == "" })

        // Web browsing transition invalidates validated session and switches profile -> expired.
        identity.beginWeb()
        assertFailsWith<KtorLmsBusyException> { source.myCourses() }
        identity.endWeb()
        profileId = 202
        assertFailsWith<KtorLmsExpired> { source.myCourses() }
        }
    }

    @Test fun ktorLmsSourceDelegatesFilesAndReplayQueue() = runBlocking {
        val replayChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val savedJobs = mutableListOf<LmsDownloadJob>()
        val source = KtorLmsSource(
            http = { _, _ -> """{"id":42}""" },
            identity = KtorLmsIdentity(),
            files = object : KtorLmsFileDelegate {
                override suspend fun image(url: String) = byteArrayOf(1, 2, 3)
                override suspend fun preview(upload: LmsUpload) = byteArrayOf(4, 5)
                override suspend fun save(job: LmsDownloadJob): LmsDownloadResult {
                    savedJobs += job
                    return LmsDownloadResult.Ok
                }
            },
            replayDownloads = object : KtorLmsReplayDelegate {
                override val changes: Flow<Unit> = replayChanges
                override suspend fun enqueue(
                    courseName: String,
                    activityTitle: String,
                    activityId: Int,
                    videos: List<LmsReplayVideo>,
                ) = videos.size
                override suspend fun states(activityId: Int) = mapOf("k1" to "DONE")
            },
            postReceipt = { 0 },
            rmsRequest = { null },
        )

        assertTrue(source.supportsDownload)
        assertTrue(source.supportsVideoQueue)
        assertNotNull(source.replayQueueChanges)
        assertEquals(listOf<Byte>(1, 2, 3), source.imageBytes("https://lms.xjtu.edu.cn/a.png")?.toList())
        assertEquals(mapOf("k1" to "DONE"), source.replayDownloadStates(12))
        val job = LmsDownloadJob(
            url = "https://lms.xjtu.edu.cn/f.pdf",
            name = "f.pdf",
            mimeType = "application/pdf",
            folder = "高等数学",
            upload = LmsUpload(id = 1, name = "f.pdf", size = 2L, type = "document"),
        )
        assertEquals(LmsDownloadResult.Ok, source.saveDownload(job))
        assertEquals(1, savedJobs.size)
    }

    @Test fun ktorCampusCardScopesOwnerUpdatesWidgetAndGuardsStaleHomeOverwrite() = runBlocking {
        val epoch = login()
        var widgetUpdates = 0
        val card = KtorCampusCard(
            accounts = accounts,
            epoch = epoch,
            owner = accountId,
            summarizeToday = { txs, _ ->
                if (txs.isEmpty()) null
                else if (txs.first().description == "Updated") TodaySpendSummary(total = 15.0, breakfast = 3.0, lunch = 12.0, dinner = 0.0)
                else TodaySpendSummary(total = 12.5, breakfast = 3.0, lunch = 9.5, dinner = 0.0)
            },
            onWidgetUpdated = { widgetUpdates++ },
        )

        // Fetch card via KtorAccounts mock engine.
        val fetched = card.card()
        assertEquals(123.45, fetched.balance)
        assertEquals(0.5, fetched.pendingAmount)
        assertEquals("学生卡", fetched.cardType)

        // Prepare stale home store BEFORE detail write updates snapshot.
        val staleHome = card.homeSource()

        val newer = fetched.copy(balance = 88.8)
        card.persistCard(newer, accountId)
        assertEquals(88.8, card.snapshotFlow.value?.cardInfo?.balance)
        assertEquals(88.8, card.homeSnapshot(accountId)?.cardInfo?.balance)
        assertNull(card.homeSnapshot("other-account"))
        assertEquals(1, widgetUpdates)

        // Slow home write must not overwrite the newer detail snapshot.
        staleHome.persistCard(fetched.copy(balance = 1.0), accountId)
        assertEquals(88.8, card.homeSnapshot(accountId)?.cardInfo?.balance)
        assertEquals(1, widgetUpdates)

        // Full persist covering today updates transactions and widget summary.
        val tx = Transaction(
            time = "$widgetDay 12:00:00",
            merchant = "食堂",
            amount = -9.5,
            balance = 79.3,
            description = "午餐",
        )
        card.persist(fetched.copy(balance = 79.3), listOf(tx), widgetDay, widgetDay, accountId)
        assertEquals(79.3, card.snapshotFlow.value?.cardInfo?.balance)
        assertEquals(listOf(tx), card.snapshotFlow.value?.transactions)
        assertEquals(2, widgetUpdates)
        assertEquals(79.3f, BalanceCardStore(accountId).current(widgetDay).balance)
        assertEquals(12.5f, BalanceCardStore(accountId).current(widgetDay).todaySpend)

        val previous = assertNotNull(card.homeSnapshot(accountId))
        val balanceAt = BalanceCardStore(accountId).current(widgetDay).cacheTime
        val ledger = listOf(tx.copy(description = "Updated"))
        card.persistTransactions(ledger, widgetDay, widgetDay, accountId)
        staleHome.persistTransactions(emptyList(), widgetDay, widgetDay, accountId)
        card.persistTransactions(emptyList(), widgetDay, widgetDay, "other-account")
        assertEquals(previous.copy(transactions = ledger), card.homeSnapshot(accountId))
        assertEquals(3, widgetUpdates)
        val refreshed = BalanceCardStore(accountId).current(widgetDay)
        assertEquals(15f, refreshed.todaySpend)
        assertEquals(balanceAt, refreshed.cacheTime)
        assertEquals(79.3f, refreshed.balance)

        // A slow detail query may fill in its transactions, but never replace a newer home balance.
        val detail = fetched.copy(balance = 56.0)
        card.persistCard(detail, accountId)
        card.homeSource().persistCard(fetched.copy(balance = 62.5), accountId)
        val beforeLedger = widgetUpdates
        val latestBalanceAt = BalanceCardStore(accountId).current(widgetDay).cacheTime
        card.persist(detail, listOf(tx), widgetDay, widgetDay, accountId)
        assertEquals(62.5, card.homeSnapshot(accountId)?.cardInfo?.balance)
        assertEquals(listOf(tx), card.snapshotFlow.value?.transactions)
        assertEquals(62.5f, BalanceCardStore(accountId).current(widgetDay).balance)
        assertEquals(beforeLedger + 1, widgetUpdates)
        assertEquals(latestBalanceAt, BalanceCardStore(accountId).current(widgetDay).cacheTime)
        assertEquals(12.5f, BalanceCardStore(accountId).current(widgetDay).todaySpend)

        // An equal detail write does not replace StateFlow.value, but still supersedes the home read.
        val older = card.homeSource()
        val unchanged = assertNotNull(card.homeSnapshot(accountId))
        card.persistCard(unchanged.cardInfo.copy(), accountId)
        val afterEqual = widgetUpdates
        older.persistCard(fetched.copy(balance = 1.0), accountId)
        val sameBalance = assertNotNull(card.homeSnapshot(accountId))
        assertTrue(sameBalance.savedAt >= unchanged.savedAt)
        assertEquals(unchanged.copy(savedAt = sameBalance.savedAt), sameBalance)
        assertEquals(62.5f, BalanceCardStore(accountId).current(widgetDay).balance)
        assertEquals(beforeLedger + 2, afterEqual)
        assertEquals(afterEqual, widgetUpdates)

        // Switching epoch invalidates snapshot visibility and blocks stale writes.
        AccountContext.switchEpoch = epoch + 1
        assertNull(card.homeSnapshot(accountId))
        card.persistCard(fetched.copy(balance = 0.1), accountId)
        assertEquals(afterEqual, widgetUpdates)
    }

    @Test fun homeMayPublishItsOwnLedgerButLosesTheRightAfterAnotherWriter() = runBlocking {
        val card = KtorCampusCard(accounts, login(), accountId, { _, _ -> null })
        val home = card.homeSource()
        val first = Transaction(time = "$widgetDay 10:00:00", amount = -5.0)
        home.persistCard(CardInfo(balance = 41.0), accountId)
        val balanceAt = assertNotNull(card.homeSnapshot(accountId)).savedAt
        home.persistTransactions(listOf(first), widgetDay, widgetDay, accountId)
        assertEquals(listOf(first), card.homeSnapshot(accountId)?.transactions)
        assertEquals(balanceAt, card.homeSnapshot(accountId)?.savedAt)
        card.persistCard(CardInfo(balance = 25.0), accountId)
        home.persistTransactions(emptyList(), widgetDay, widgetDay, accountId)
        assertEquals(listOf(first), card.homeSnapshot(accountId)?.transactions)
        assertEquals(25.0, card.homeSnapshot(accountId)?.cardInfo?.balance)
    }

    @Test fun lateDetailResultsCannotRestoreAnOlderBalanceOrLedger() = runBlocking {
        val card = KtorCampusCard(accounts, login(), accountId, { _, _ -> null })
        val older = CardInfo(balance = 35.0)
        val newer = older.copy(balance = 28.0)
        val item = Transaction(time = "$widgetDay 12:00:00", amount = -7.0)
        card.persistCard(older, accountId)
        card.persistCard(newer, accountId)
        card.persist(newer, listOf(item), widgetDay, widgetDay, accountId)
        val latest = assertNotNull(card.homeSnapshot(accountId))
        assertEquals(listOf(item), latest.transactions)
        card.persist(older, emptyList(), widgetDay, widgetDay, accountId)
        assertEquals(latest, card.homeSnapshot(accountId))
        assertEquals(28f, BalanceCardStore(accountId).current(widgetDay).balance)
    }

    @Test fun homeLedgerFreshnessIsIndependentOfBalanceReadsAndRequiresAllThirtyDays() = runBlocking {
        val card = KtorCampusCard(accounts, login(), accountId, { _, _ -> null })
        val from = widgetDay.minus(29, DateTimeUnit.DAY)
        val info = CardInfo(balance = 45.0)
        val item = Transaction(time = "$widgetDay 10:00:00", amount = -5.0)
        card.persist(info, listOf(item), widgetDay, widgetDay, accountId)
        val short = assertNotNull(card.homeSnapshot(accountId))
        assertTrue(short.transactionsComplete)
        assertTrue(card.needsHomeLedger(accountId, from, widgetDay, short.savedAt))

        card.persist(info.copy(), listOf(item), from, widgetDay, accountId)
        val at = assertNotNull(card.homeSnapshot(accountId)).savedAt
        assertFalse(card.needsHomeLedger(accountId, from, widgetDay, at))
        card.homeSource().persistCard(info.copy(), accountId)
        assertFalse(card.needsHomeLedger(accountId, from, widgetDay, at + 59_999))
        assertTrue(card.needsHomeLedger(accountId, from, widgetDay, at + 60_000))
        assertTrue(card.needsHomeLedger(accountId, from, widgetDay, at - 1))
        val tomorrow = widgetDay.plus(1, DateTimeUnit.DAY)
        assertTrue(card.needsHomeLedger(accountId, tomorrow.minus(29, DateTimeUnit.DAY), tomorrow, at))
        card.homeSource().persistCard(info.copy(balance = 39.0), accountId)
        assertTrue(card.needsHomeLedger(accountId, from, widgetDay, at))
        assertEquals(listOf(item), card.homeSnapshot(accountId)?.transactions)
        card.homeSource().persistTransactions(emptyList(), from, widgetDay, accountId)
        assertFalse(card.needsHomeLedger(accountId, from, widgetDay, System.currentTimeMillis()))
    }

    @Test fun lateDetailBalanceAndItsCombinedWriteCannotUndoAResumeRefresh() = runBlocking {
        var updates = 0
        val card = KtorCampusCard(accounts, login(), accountId, { txs, _ ->
            TodaySpendSummary(total = -txs.sumOf { it.amount }, breakfast = 0.0, lunch = 0.0, dinner = 0.0)
        }, onWidgetUpdated = { updates++ })
        val older = CardInfo(account = "same-card", balance = 35.0)
        val recent = older.copy(balance = 28.0)
        val tx = Transaction(time = "$widgetDay 12:00:00", amount = -7.0)
        val detail = card.forRefresh()
        val resume = card.homeSource()
        resume.persistCard(recent, accountId)
        val fresh = assertNotNull(card.homeSnapshot(accountId))
        val at = BalanceCardStore(accountId).current(widgetDay).cacheTime
        detail.persistCard(older, accountId)
        assertEquals(fresh, card.homeSnapshot(accountId))
        assertEquals(1, updates)

        // No new ledger yet. The earlier request may fill it without restoring its old balance.
        detail.persist(older, listOf(tx), widgetDay, widgetDay, accountId)
        val merged = assertNotNull(card.homeSnapshot(accountId))
        assertEquals(recent, merged.cardInfo)
        assertEquals(fresh.savedAt, merged.savedAt)
        assertEquals(listOf(tx), merged.transactions)
        val widget = BalanceCardStore(accountId).current(widgetDay)
        assertEquals(28f, widget.balance)
        assertEquals(at, widget.cacheTime)
        assertEquals(7f, widget.todaySpend)
        assertTrue(card.needsHomeLedger(accountId, widgetDay, widgetDay, System.currentTimeMillis()))

        // An older ledger completion must not revoke the newer refresh's second write.
        val latest = tx.copy(amount = -10.0)
        resume.persistTransactions(listOf(latest), widgetDay, widgetDay, accountId)
        assertEquals(listOf(latest), card.homeSnapshot(accountId)?.transactions)
        assertEquals(10f, BalanceCardStore(accountId).current(widgetDay).todaySpend)
    }

    @Test fun lateDetailCannotReplaceEitherHalfOfAnAlreadyCompleteHomeRefresh() = runBlocking {
        var updates = 0
        val card = KtorCampusCard(accounts, login(), accountId, { _, _ -> null }, { updates++ })
        val detail = card.forRefresh()
        val resume = card.homeSource()
        val older = CardInfo(balance = 35.0)
        val tx = Transaction(time = "$widgetDay 12:00:00", amount = -7.0)
        resume.persistCard(older.copy(balance = 28.0), accountId)
        resume.persistTransactions(listOf(tx), widgetDay, widgetDay, accountId)
        val fresh = assertNotNull(card.homeSnapshot(accountId))
        val afterResume = updates
        detail.persistCard(older, accountId)
        detail.persist(older, emptyList(), widgetDay, widgetDay, accountId)
        assertEquals(fresh, card.homeSnapshot(accountId))
        assertEquals(afterResume, updates)
        assertEquals(28f, BalanceCardStore(accountId).current(widgetDay).balance)
    }

    @Test fun scopedDetailCompletionPreservesTheBalanceWriteAndOrdersOverlappingLedgers() = runBlocking {
        val card = KtorCampusCard(accounts, login(), accountId, { _, _ -> null })
        val first = card.forRefresh()
        val second = card.forRefresh()
        val sameCard = CardInfo(balance = 30.0)
        val tx = Transaction(time = "$widgetDay 12:00:00", amount = -5.0)
        first.persistCard(sameCard, accountId)
        second.persistCard(sameCard, accountId)
        val at = assertNotNull(card.homeSnapshot(accountId)).savedAt
        second.persist(sameCard, listOf(tx), widgetDay, widgetDay, accountId)
        first.persist(sameCard, emptyList(), widgetDay, widgetDay, accountId)
        val latest = assertNotNull(card.homeSnapshot(accountId))
        assertEquals(listOf(tx), latest.transactions)
        assertEquals(at, latest.savedAt)
        assertTrue(latest.transactionsComplete)
    }

    @Test fun failedDetailBalanceCannotLetItsLateLedgerOverwriteHomeOrWidget() = runBlocking {
        var updates = 0
        val card = KtorCampusCard(accounts, login(), accountId, { txs, _ ->
            TodaySpendSummary(total = -txs.sumOf { it.amount }, breakfast = 0.0, lunch = 0.0, dinner = 0.0)
        }, onWidgetUpdated = { updates++ })
        val item = Transaction(time = "$widgetDay 12:00:00", amount = -7.0)
        card.persistCard(CardInfo(balance = 35.0), accountId)
        val staleDetail = card.forRefresh()
        val home = card.homeSource()
        home.persistCard(CardInfo(balance = 28.0), accountId)
        home.persistTransactions(listOf(item), widgetDay, widgetDay, accountId)
        val fresh = assertNotNull(card.homeSnapshot(accountId))
        val afterHome = updates
        // The detail balance failed, so the completion has no CardInfo identity.
        staleDetail.persistTransactions(emptyList(), widgetDay, widgetDay, accountId)
        assertEquals(fresh, card.homeSnapshot(accountId))
        assertEquals(afterHome, updates)
        assertEquals(7f, BalanceCardStore(accountId).current(widgetDay).todaySpend)
        val next = card.forRefresh()
        val newer = item.copy(amount = -8.0)
        next.persistTransactions(listOf(newer), widgetDay, widgetDay, accountId)
        assertEquals(fresh.copy(transactions = listOf(newer)), card.homeSnapshot(accountId))
        assertEquals(8f, BalanceCardStore(accountId).current(widgetDay).todaySpend)
    }

    private companion object {
        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
