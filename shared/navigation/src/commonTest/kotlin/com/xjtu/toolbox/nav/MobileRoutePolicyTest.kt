package com.xjtu.toolbox.nav

import kotlin.test.Test
import kotlin.test.assertEquals

class MobileRoutePolicyTest {
    @Test
    fun `演示会话已经切换时静默忽略旧路由请求`() {
        assertEquals(emptyList(), events(AppRoute.Schedule, demo = true, demoActive = false))
        assertEquals(emptyList(), events(AppRoute.Schedule, demo = false, demoActive = true))
    }

    @Test
    fun `演示入口先校验名单并保留插件例外`() {
        assertEquals(listOf("notice:演示模式下该功能暂不可用"), events(AppRoute.PaymentCode, demo = true))
        assertEquals(
            listOf("go:schedule"),
            events(AppRoute.Schedule, demo = true, maintenance = mapOf(AppRoute.Schedule to "教务")),
        )
        listOf(
            AppRoute.Plugins, AppRoute.Plugin("tools"), AppRoute.PluginDetail("tools"),
            AppRoute.PluginTools("tools"), AppRoute.PluginWeb("tools"),
        ).forEach { route ->
            assertEquals(listOf("go:${route.id}"), events(route, demo = true))
        }
    }

    @Test
    fun `维护中的路由只提示并且不会记账`() {
        assertEquals(
            listOf("intercept", "notice:教务 学校系统维护中，暂不可用"),
            events(AppRoute.Schedule, maintenance = mapOf(AppRoute.Schedule to "教务")),
        )
    }

    @Test
    fun `平台接管路由时停止处理避免重复记账`() {
        assertEquals(listOf("intercept"), events(AppRoute.Schedule, intercepted = true))
    }

    @Test
    fun `无需联网的本地页直接落地`() {
        assertEquals(
            listOf("intercept", "open:settings", "landed:settings", "go:settings"),
            events(AppRoute.Settings),
        )
    }

    @Test
    fun `无需登录的联网页先记账再检查一次网络`() {
        assertEquals(
            listOf("intercept", "open:empty_room", "network", "notice:该功能需要联网使用，请检查网络连接"),
            events(AppRoute.EmptyRoom, online = false),
        )
        assertEquals(
            listOf("intercept", "open:empty_room", "network", "landed:empty_room", "go:empty_room"),
            events(AppRoute.EmptyRoom, online = true),
        )
    }

    @Test
    fun `离线缓存页先进入再提示且不检查账号`() {
        assertEquals(
            listOf(
                "intercept", "open:schedule", "site:JWXT", "network", "landed:schedule", "go:schedule",
                "notice:无网络连接，展示已缓存数据",
            ),
            events(AppRoute.Schedule, online = false),
        )
    }

    @Test
    fun `离线且无缓存时优先提示网络`() {
        assertEquals(
            listOf(
                "intercept", "open:payment_code", "site:CAMPUS_CARD", "network",
                "notice:该功能需要联网使用，请检查网络连接",
            ),
            events(AppRoute.PaymentCode, online = false),
        )
    }

    @Test
    fun `联网时需要账号的路由按站点名称提示或进入`() {
        val beforeCredentials = listOf("intercept", "open:schedule", "site:JWXT", "network", "credentials")
        assertEquals(
            beforeCredentials + "notice:请先登录后使用教务系统",
            events(AppRoute.Schedule, online = true, hasCredentials = false),
        )
        assertEquals(
            beforeCredentials + listOf("landed:schedule", "go:schedule"),
            events(AppRoute.Schedule, online = true, hasCredentials = true),
        )
    }

    @Test
    fun `联网时可匿名使用的教材页跳过账号检查`() {
        assertEquals(
            listOf("intercept", "open:jiaocai1", "site:JIAOCAI", "network", "landed:jiaocai1", "go:jiaocai1"),
            events(AppRoute.Jiaocai1, online = true),
        )
    }

    @Test
    fun `带查询或路径参数的路由只跳过打开用量记录`() {
        val lms = AppRoute.Lms(courseId = 7)
        assertEquals(
            listOf("intercept", "site:LMS", "network", "credentials", "landed:${lms.id}", "go:${lms.id}"),
            events(lms, online = true, hasCredentials = true),
        )
        val post = AppRoute.CommunityPost(42)
        assertEquals(listOf("intercept", "landed:${post.id}", "go:${post.id}"), events(post))
    }

    @Test
    fun `站点记录写入失败不阻止进页`() {
        assertEquals(
            listOf("intercept", "open:jiaocai1", "site:JIAOCAI", "network", "landed:jiaocai1", "go:jiaocai1"),
            events(AppRoute.Jiaocai1, online = true, failSiteUse = true),
        )
    }

    @Test
    fun unknownNetworkDoesNotBypassAccountCheckOrForceCachedMode() {
        assertEquals(events(AppRoute.EmptyRoom, online = true), events(AppRoute.EmptyRoom))
        for (credentials in listOf(false, true)) {
            assertEquals(
                events(AppRoute.Schedule, online = true, hasCredentials = credentials),
                events(AppRoute.Schedule, hasCredentials = credentials),
            )
        }
    }

    private fun events(
        route: AppRoute,
        demo: Boolean = false,
        demoActive: Boolean = demo,
        maintenance: Map<AppRoute, String> = maintenanceRoutes,
        intercepted: Boolean = false,
        online: Boolean? = null,
        hasCredentials: Boolean? = null,
        failSiteUse: Boolean = false,
    ): List<String> = buildList {
        val policy = MobileRoutePolicy(
            demoRouteAvailable = { it == AppRoute.Schedule },
            demoUnavailableMessage = "演示模式下该功能暂不可用",
            maintenance = maintenance,
        )
        policy.open(
            route = route,
            demo = demo,
            demoActive = demoActive,
            isOnline = {
                add("network")
                online
            },
            hasCredentials = {
                add("credentials")
                checkNotNull(hasCredentials)
            },
            recordOpenUsage = { add("open:${it.id}") },
            recordSiteUse = {
                add("site:${it.name}")
                check(!failSiteUse)
            },
            recordLanded = { add("landed:${it.id}") },
            notify = { add("notice:$it") },
            intercept = {
                add("intercept")
                intercepted
            },
            navigate = { add("go:${it.id}") },
        )
    }
}
