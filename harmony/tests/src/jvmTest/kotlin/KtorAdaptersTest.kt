package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.KtorSports
import com.xjtu.toolbox.account.SyntheticAccountVault
import com.xjtu.toolbox.account.ktorFitnessSource
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CasClient
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ReminderSessions
import com.xjtu.toolbox.auth.SsLogin
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.auth.withReminderSession
import com.xjtu.toolbox.fitness.FitnessWire
import com.xjtu.toolbox.score.ScoreReportApi
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondRedirect
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.http.parseQueryString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KtorAdaptersTest {
    private val originalAccount = AccountContext.activeAccountId
    private val originalType = AccountContext.activeAccountType
    private val originalEpoch = AccountContext.switchEpoch
    private val vault = SyntheticAccountVault()
    private val store = AccountStore { vault }
    private val accountId = "adapter-fixture-1"
    private val activityActions = mutableListOf<Pair<String, String>>()
    private var detailJson = """
        {"code":"0","data":{"rows":[{"HDDM":"hd-1","HDMC":"测试讲座","HDKSSJ":"2099-12-30 14:00:00","HDJSSJ":"2099-12-30 16:00:00","SFXYBM":"1","BMFS":"1","BMKSSJ":"2020-12-20 00:00:00","BMJSSJ":"2099-12-29 23:59:59","BMSH":"1","HASAPPLY":"0","SFZBMSJN":"1","SFZQDSJN":"0","SFXCQD":"0"}]}}
    """.trimIndent()
    private var failFitness = false
    private var calls = 0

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
            calls++
            when {
                req.url.host == "jwxt.xjtu.edu.cn" && req.url.encodedPath == "/jwapp/sys/frReport2/show.do" -> {
                    val page = req.url.parameters["pn"]
                    if (page == null) {
                        respond("<script>FR.SessionMgr.register('9001', {});</script>")
                    } else {
                        respond(
                            """
                            <script>FR._p.reportTotalPage = 1;</script>
                            <table><tbody>
                                <tr><td>2025-2026 学年 秋季学期</td></tr>
                                <tr><td>高等数学</td><td>4.0</td><td>95</td></tr>
                            </tbody></table>
                            """.trimIndent(),
                        )
                    }
                }
                req.url.host == SsLogin.HOST -> {
                    val action = req.url.encodedPath.substringAfterLast('/')
                    when (action) {
                        "index.do" -> respond("landing")
                        "getSelRoleConfig.do", "getMenuInfo.do" -> respond("""{"code":"0"}""")
                        else -> {
                            val body = assertIs<OutgoingContent.ByteArrayContent>(req.body).bytes().decodeToString()
                            val data = requireNotNull(parseQueryString(body)["data"])
                            activityActions += action to data
                            when (req.url.toString()) {
                                SsActivityEndpoint.DETAIL.url -> respond(detailJson)
                                SsActivityEndpoint.LIST.url -> respond(
                                    """{"code":"0","data":{"rows":[{"HDDM":"hd-1","HDMC":"测试讲座","HDKSSJ":"2026-12-30 14:00:00","HDJSSJ":"2026-12-30 16:00:00"}]}}""",
                                )
                                else -> respond("""{"code":"0","data":{}}""")
                            }
                        }
                    }
                }
                req.url.toString() == FitnessWire.LOGIN_URL -> {
                    if (failFitness) respond("boom", HttpStatusCode.InternalServerError)
                    else respondRedirect("${FitnessWire.H5_HOME_URL}?uid=u&school_id=s&term_id=t&student_num=n&card_id=c&nonce=123456&user_type=2&token=tok")
                }
                req.url.toString() == FitnessWire.USER_INFO_URL -> respond("""{"status":1,"data":{"number":"n"}}""")
                req.url.toString() == "${FitnessWire.LEGACY_API_ROOT}/Index/checkLogin" -> respond("""{"status":1}""")
                req.url.toString() == "${FitnessWire.API_V3}/fitness/fitnessYear" ->
                    respond("""{"status":1,"data":{"list":[{"year_num":"2025","name":"2025-2026","checked":true}]}}""")
                req.url.parameters["service"]?.startsWith("https://ywtb.xjtu.edu.cn/") == true ->
                    respondRedirect("https://ywtb.xjtu.edu.cn/?ticket=fixture.eyJpZFRva2VuIjoiZml4dHVyZSJ9")
                req.url.host == "ywtb.xjtu.edu.cn" -> respond("fixture", HttpStatusCode.OK)
                req.url.parameters["ticket"] == "synthetic" -> respond("fixture", HttpStatusCode.OK)
                req.url.toString() == XJTULogin.JWXT_URL ->
                    respondRedirect("https://login.xjtu.edu.cn/cas/login?service=fixture")
                req.url.encodedPath == "/cas/jwt/publicKey" -> respond(publicKey)
                req.url.encodedPath == "/cas/login" && req.method == HttpMethod.Get ->
                    respond("""<input name="execution" value="fixture"><script>mfaEnabled=false</script>""")
                req.url.encodedPath == "/cas/login" && req.method == HttpMethod.Post ->
                    respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, XJTULogin.JWXT_URL + "?ticket=synthetic"))
                else -> error("Unexpected request: ${req.url}")
            }
        })
    })

    private suspend fun login(): Long {
        store.upsert(Account(accountId, "synthetic", rsaPublicKey = publicKey, rsaKeyTime = System.currentTimeMillis()), setActive = true)
        accounts.restore()
        return accounts.state.value.epoch
    }

    @BeforeTest fun setup() { AccountContext.activeAccountId = null }
    @AfterTest fun cleanup() {
        AccountContext.activeAccountId = originalAccount
        AccountContext.activeAccountType = originalType
        AccountContext.switchEpoch = originalEpoch
    }

    @Test fun readAgentGradesFormatsReportedGrades() = runBlocking {
        val epoch = login()
        val grades = accounts.withAccount(epoch) {
            ScoreReportApi(it.channel(LoginType.JWXT, interactive = false)).getReportedGrade(accountId, listOf("2025-2026-1"))
        }
        assertEquals(1, grades.size)
        assertEquals("高等数学", grades.single().courseName)
        assertEquals("95", grades.single().score)
    }

    @Test fun readAgentActivitiesUsesSafeStringOrNullAndGuardsOwner() = runBlocking {
        val epoch = login()
        val staleBefore = calls
        assertFailsWith<AccountSwitchedException> {
            accounts.withAccount(epoch + 1) {
                SsActivityAgentQuery(SsActivityApi(it.channel(LoginType.SS, interactive = false)))
                    .query("search")
            }
        }
        assertEquals(staleBefore, calls)

        val text = accounts.withAccount(epoch) {
            SsActivityAgentQuery(SsActivityApi(it.channel(LoginType.SS, interactive = false)))
                .query("search", keyword = "讲座", order = "hot")
        }
        assertTrue("测试讲座" in text, text)
        val listCall = activityActions.last { it.first == SsActivityEndpoint.LIST.path.substringAfterLast('/') }
        assertTrue("讲座" in listCall.second, listCall.second)
        assertTrue("CYRS" in listCall.second || "hot" in listCall.second || listCall.second.contains("orderColumns"), listCall.second)
    }

    @Test fun writeAgentActivityValidatesArgsAndHandlesApplyAndCancel() = runBlocking {
        val epoch = login()
        val api = accounts.withAccount(epoch) { SsActivityApi(it.channel(LoginType.SS, interactive = true)) }
        var shown: ActivityConfirmWidget? = null
        assertEquals(ToolReply.missing("id"), changeAgentActivity(api, "apply", "  ", confirmed = true, ensureCurrent = {}, show = { shown = it }))
        assertFailsWith<AccountSwitchedException> {
            changeAgentActivity(api, "apply", "hd-1", confirmed = true, ensureCurrent = { throw AccountSwitchedException("switched") }, show = { shown = it })
        }

        val applied = changeAgentActivity(api, "apply", "hd-1", confirmed = true, ensureCurrent = {}, show = { shown = it })
        assertTrue(applied.startsWith("ok: applied; 测试讲座"), applied)
        assertTrue("需审核" in applied, applied)
        assertNull(shown)

        detailJson = """
            {"code":"0","data":{"rows":[{"HDDM":"hd-1","HDMC":"测试讲座","HDKSSJ":"2099-12-30 14:00:00","HDJSSJ":"2099-12-30 16:00:00","SFXYBM":"1","BMFS":"1","HASAPPLY":"1","SFZBMSJN":"1","SFZQDSJN":"0","SFXCQD":"0"}]}}
        """.trimIndent()
        val cancelled = changeAgentActivity(api, "cancel", "hd-1", confirmed = true, ensureCurrent = {}, show = { shown = it })
        assertEquals("ok: cancelled; 测试讲座", cancelled)
    }

    @Test fun ktorSportsChecksOwnershipWrapsFailuresAndDelegatesFitness() = runBlocking {
        val epoch = login()
        val sports = KtorSports(accounts, epoch)
        assertFailsWith<CancellationException> { sports.runEntry("other-account") }

        failFitness = true
        val failed = KtorSports(accounts, epoch).runEntry(accountId)
        assertTrue(failed.isFailure)
        assertEquals("校园体育登录未完成，请返回后重试。", failed.exceptionOrNull()?.message)
        failFitness = false

        val entry = sports.runEntry(accountId).getOrThrow()
        assertTrue(entry.contains("token=tok"), entry)

        val years = ktorFitnessSource(accounts, epoch, interactive = false).years()
        assertEquals(listOf("2025"), years.map { it.yearNum })
    }

    @Test fun reminderSessionsDefaultCodecRoundTripsAndWithReminderSessionRejectsDemo() = runBlocking {
        val codec = CampusWebVpnCodec(::webVpnAesCfb128)
        val original = "https://jwxt.xjtu.edu.cn/jwapp/sys/emaphome/portal/index.do"
        assertEquals(original, codec.fromVpnUrl(codec.toVpnUrl(original)))
        assertNull(withReminderSession(DEMO_ACCOUNT_ID, { true }) { "never" })
        assertNull(withReminderSession("", { true }) { "never" })
        assertNull(ReminderSessions(store = AccountStore { error("vault opened") }).read(accountId, { false }) { "never" })
    }

    private companion object {
        val publicKey by lazy {
            val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            Base64.getEncoder().encodeToString(key.public.encoded)
        }
    }
}
