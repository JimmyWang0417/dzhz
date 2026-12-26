package com.xjtu.toolbox.browser

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.provider.Browser
import com.xjtu.toolbox.main.ExternalBrowserReturnBar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = android.app.Application::class)
class ExternalBrowserHandoffTest {
    private val chrome = ComponentName("com.android.chrome", "com.android.chrome.ChromeTabbedActivity")
    private val wechat = "com.tencent.mm"
    private val schoolUrl = "https://jwxt.xjtu.edu.cn/cjcx"
    private val ticketUrl = "https://jwxt.xjtu.edu.cn/auth?ticket=ST-synthetic-once-123"
    private val httpTicketUrl = "http://ywtb.xjtu.edu.cn/sso?ticket=ST-http-456"

    @Before
    fun setUp() {
        ExternalBrowserHandoff.clear()
        ExternalBrowserReturnBar.clear()
    }

    @After
    fun tearDown() {
        ExternalBrowserHandoff.clear()
        ExternalBrowserReturnBar.clear()
    }

    @Test
    fun recordsLeaseOnlyForEligibleSchoolUrlsAndBouncesUpToCircuitBreaker() {
        var now = 1_000L
        val tracker = ExternalBrowserHandoffTracker(nowMs = { now })

        // 非学校 URL 不建租约
        tracker.recordLaunch("https://example.com/", chrome)
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )

        // 校内 URL 建租约；前两次自动原样显式回跳（含 http 与一次性 ticket），第三次触发熔断并清租约
        tracker.recordLaunch(schoolUrl, chrome)
        now += 10_000L
        assertEquals(
            ExternalBrowserBounce.AutoReturn(ticketUrl, chrome, attempt = 1),
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
        now += 10_000L
        assertEquals(
            ExternalBrowserBounce.AutoReturn(httpTicketUrl, chrome, attempt = 2),
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = httpTicketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
        assertEquals(
            ExternalBrowserBounce.CircuitBroken(ticketUrl, chrome),
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
        // 熔断后租约已清空
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
    }

    @Test
    fun leaseExpiresAfter90Seconds() {
        var now = 5_000L
        val tracker = ExternalBrowserHandoffTracker(nowMs = { now })
        tracker.recordLaunch(schoolUrl, chrome)
        now += EXTERNAL_BROWSER_LEASE_MS + 1L
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
    }

    @Test
    fun mismatchedSystemCallerRejectsEvenWithSpoofedExtrasAndClearsLease() {
        val tracker = ExternalBrowserHandoffTracker(nowMs = { 0L })
        tracker.recordLaunch(schoolUrl, chrome)
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = wechat,
                appIdExtra = chrome.packageName,
                extraReferrer = ExtraReferrerInfo(packageName = chrome.packageName, webHost = "login.xjtu.edu.cn"),
            ),
        )
        // 已经被无关调用方清掉租约，后续同包也不再误判
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
    }

    @Test
    fun fallbacksWhenSystemCallerIsNullUseStrictPrecedence() {
        // 1. appIdExtra 匹配 / 不匹配
        val tracker = ExternalBrowserHandoffTracker(nowMs = { 0L })
        tracker.recordLaunch(schoolUrl, chrome)
        assertTrue(
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = null,
                appIdExtra = chrome.packageName,
                extraReferrer = ExtraReferrerInfo(),
            ) is ExternalBrowserBounce.AutoReturn,
        )
        tracker.recordLaunch(schoolUrl, chrome)
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = null,
                appIdExtra = wechat,
                extraReferrer = ExtraReferrerInfo(webHost = "login.xjtu.edu.cn"),
            ),
        )

        // 2. android-app:// EXTRA_REFERRER 匹配 / 不匹配
        tracker.recordLaunch(schoolUrl, chrome)
        val chromeRef = parseExtraReferrer(Uri.parse("android-app://${chrome.packageName}"))
        assertTrue(
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = null,
                appIdExtra = null,
                extraReferrer = chromeRef,
            ) is ExternalBrowserBounce.AutoReturn,
        )
        tracker.recordLaunch(schoolUrl, chrome)
        val wechatRef = parseExtraReferrer(Uri.parse("android-app://$wechat"))
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = null,
                appIdExtra = null,
                extraReferrer = wechatRef,
            ),
        )

        // 3. 仅网页 EXTRA_REFERRER：校内域匹配，非校内域拒绝
        tracker.recordLaunch(schoolUrl, chrome)
        val schoolRef = parseExtraReferrer(Uri.parse("https://login.xjtu.edu.cn/cas/login"))
        assertTrue(
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = null,
                appIdExtra = null,
                extraReferrer = schoolRef,
            ) is ExternalBrowserBounce.AutoReturn,
        )
        tracker.recordLaunch(schoolUrl, chrome)
        val nonSchoolRef = parseExtraReferrer(Uri.parse("https://weixin.qq.com/"))
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            tracker.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = null,
                appIdExtra = null,
                extraReferrer = nonSchoolRef,
            ),
        )
    }

    @Test
    fun rejectsHistoryReplayNonViewInternalAliasAndUserinfoUrls() {
        val tracker = ExternalBrowserHandoffTracker(nowMs = { 0L })
        val cases = listOf(
            Triple(Intent.ACTION_VIEW, ticketUrl, true to false),
            Triple(Intent.ACTION_SEND, ticketUrl, false to false),
            Triple(Intent.ACTION_VIEW, ticketUrl, false to true),
            Triple(Intent.ACTION_VIEW, "https://example.com/", false to false),
            Triple(Intent.ACTION_VIEW, "https://user@jwxt.xjtu.edu.cn/cjcx", false to false),
        )
        for ((action, url, flags) in cases) {
            tracker.recordLaunch(schoolUrl, chrome)
            assertEquals(
                "expected pass-through for action=$action url=$url flags=$flags",
                ExternalBrowserBounce.PassThrough,
                tracker.inspectIncoming(
                    action = action,
                    rawUrl = url,
                    launchedFromHistory = flags.first,
                    isInternalOrAlias = flags.second,
                    systemCallerPackage = chrome.packageName,
                    appIdExtra = Browser.EXTRA_APPLICATION_ID,
                    extraReferrer = ExtraReferrerInfo(),
                ),
            )
        }
    }

    @Test
    fun launchExternalBrowserRecordsLeaseOnlyWhenRequestedAndSupportsNewTask() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        // 未注册组件时 startActivity 抛错 → 不应写租约（Robolectric 默认允许显式 startActivity，故先测正常调用）
        assertTrue(launchExternalBrowser(activity, schoolUrl, chrome))
        val firstStart = shadowOf(activity).nextStartedActivity
        assertNotNull(firstStart)
        assertEquals(0, firstStart.flags and Intent.FLAG_ACTIVITY_NEW_TASK)

        val bounce1 = ExternalBrowserHandoff.inspectIncoming(
            action = Intent.ACTION_VIEW,
            rawUrl = ticketUrl,
            launchedFromHistory = false,
            isInternalOrAlias = false,
            systemCallerPackage = chrome.packageName,
            appIdExtra = null,
            extraReferrer = ExtraReferrerInfo(),
        )
        assertEquals(ExternalBrowserBounce.AutoReturn(ticketUrl, chrome, attempt = 1), bounce1)

        // 自动回跳调用带 recordLease=false、newTask=true：设置 FLAG_ACTIVITY_NEW_TASK 且不重置计数
        assertTrue(launchExternalBrowser(activity, ticketUrl, chrome, recordLease = false, newTask = true))
        val returnStart = shadowOf(activity).nextStartedActivity
        assertNotNull(returnStart)
        assertTrue(returnStart.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertEquals(ticketUrl, returnStart.dataString)

        val bounce2 = ExternalBrowserHandoff.inspectIncoming(
            action = Intent.ACTION_VIEW,
            rawUrl = ticketUrl,
            launchedFromHistory = false,
            isInternalOrAlias = false,
            systemCallerPackage = chrome.packageName,
            appIdExtra = null,
            extraReferrer = ExtraReferrerInfo(),
        )
        assertEquals(ExternalBrowserBounce.AutoReturn(ticketUrl, chrome, attempt = 2), bounce2)
    }

    @Test
    fun failedLaunchDoesNotRecordLease() {
        val failingContext = object : android.content.ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startActivity(intent: Intent?) {
                throw android.content.ActivityNotFoundException("missing")
            }
        }
        assertFalse(launchExternalBrowser(failingContext, schoolUrl, chrome))
        assertEquals(
            ExternalBrowserBounce.PassThrough,
            ExternalBrowserHandoff.inspectIncoming(
                action = Intent.ACTION_VIEW,
                rawUrl = ticketUrl,
                launchedFromHistory = false,
                isInternalOrAlias = false,
                systemCallerPackage = chrome.packageName,
                appIdExtra = null,
                extraReferrer = ExtraReferrerInfo(),
            ),
        )
    }

    @Test
    fun returnBarExposesOnlyNormalizedHostAndClearsCleanly() {
        ExternalBrowserReturnBar.show(ticketUrl, chrome, "Chrome")
        val pending = ExternalBrowserReturnBar.pending
        assertNotNull(pending)
        assertEquals("jwxt.xjtu.edu.cn", pending!!.host)
        assertEquals("Chrome", pending.browserLabel)
        assertEquals(ticketUrl, pending.url)
        ExternalBrowserReturnBar.clear()
        assertNull(ExternalBrowserReturnBar.pending)
    }
}
