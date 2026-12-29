package com.xjtu.toolbox.plugin

import android.os.Build
import com.xjtu.toolbox.agent.AgentWidget
import kotlinx.serialization.builtins.ListSerializer
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import androidx.core.app.NotificationCompat
import com.xjtu.toolbox.util.AppJson
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentToolRegistry
import com.xjtu.toolbox.agent.AgentTools
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.LoginCooldownException
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.auth.PluginCasSiteSession
import com.xjtu.toolbox.auth.ProcessLoginState
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.hello.HelloProfileStore
import com.xjtu.toolbox.jiaocai1.TextbookPluginBridge
import com.xjtu.toolbox.notification.AutoDndScheduler
import com.xjtu.toolbox.plugin.api.PluginContext
import com.xjtu.toolbox.plugin.api.PluginTimerHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.zip.ZipFile
import com.xjtu.toolbox.app.l10n.AppStrings

/** 插件站点会话的 siteKey：前缀避开内置站点命名，三段都无 `:`，可整键对照回收（#631）。 */
internal fun pluginSiteKey(pluginId: String, siteId: String): String = "plugin:$pluginId:$siteId"

/**
 * 一个插件实例的宿主上下文。
 *
 * 只把"只读学校取数"做成显式 API：登录、MFA、WebVPN、缓存、限流全部复用
 * [AgentToolRegistry]，不把 cookie / SiteSession 交给插件。写类工具不在白名单里。
 */
internal class PluginRuntime(
    private val appContext: Context,
    override val pluginId: String,
    private val loginState: AppLoginState,
    private val apkFile: File,
    /** 插件包解压后的目录（`files/plugins/<id>/<versionCode>`），[openPackageFile] 从这里读。 */
    private val packageDir: File,
    /** 本运行时加载的插件版本：[siteRequest] 的注册闸门拿它对照当前记录，旧版本残留的运行时被拒。 */
    private val versionCode: Int,
    /** 清单里声明的统一认证站点（#631），[siteRequest] 按它校验 siteId 与域名。 */
    private val casSites: List<PluginCasSite> = emptyList(),
    private val demo: DemoScheduleHost?,
    private val current: () -> Boolean,
) : PluginContext, PluginTimerHost {

    @Volatile override var isDarkTheme: Boolean = false
    @Volatile override var primaryColor: Int = 0

    override val appVersionCode: Int get() = BuildConfig.VERSION_CODE
    override val applicationContext: Context get() = appContext

    private val mainHandler = Handler(Looper.getMainLooper())
    fun applyTheme(dark: Boolean, colorArgb: Int) {
        isDarkTheme = dark
        primaryColor = colorArgb
    }

    override fun schoolTool(name: String, argsJson: String): String {
        val tool = name.trim()
        if (TextbookPluginBridge.handles(tool)) {
            if (pluginId != TextbookPluginBridge.ID) return errorJson(tool, "not_allowed")
            if (Looper.myLooper() == Looper.getMainLooper()) return errorJson(tool, "main_thread")
            if (!current() || demo != null) return errorJson(tool, "session_changed")
            val manager = PluginManager.get(appContext)
            val response = TextbookPluginBridge.call(appContext, tool, argsJson, manager.inAgentToolCall())
            return if (current()) response else errorJson(tool, "session_changed")
        }
        if (tool !in READ_ONLY_TOOLS) {
            return errorJson(tool, "not_allowed")
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return errorJson(tool, "main_thread")
        }
        if (!current()) return errorJson(tool, "session_changed")
        if (demo != null && tool in TOOLS_WITHOUT_DEMO_DATA) return errorJson(tool, "demo_unavailable")
        return try {
            val registry = registry()
            val text = runBlocking {
                withSessionGuard(current) {
                    registry.execute(tool, argsJson.ifBlank { "{}" }).also { checkSessionGuard() }
                }
            }
            // 工具会往 registry 里塞结构化卡片（课表、成绩、空教室……）。给小岱用的时候这些被丢掉，
            // 但插件要拿它们画界面——所以取出来一并回给插件。没有卡片的工具这里就是空数组。
            val widgets = runCatching { registry.drainWidgets() }.getOrDefault(emptyList())
            buildJsonObject {
                put("ok", true)
                put("tool", tool)
                put("text", text)
                put(
                    "widgets",
                    AppJson.encodeToJsonElement(ListSerializer(AgentWidget.serializer()), widgets),
                )
            }.toString()
        } catch (_: StaleSessionOperation) {
            errorJson(tool, "session_changed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorJson(tool, e.message?.take(200) ?: e.javaClass.simpleName)
        }
    }

    // Each call owns its widget buffer, including concurrent calls from the same plugin.
    private fun registry(): AgentTools = AgentToolRegistry(
        env = if (demo == null) com.xjtu.toolbox.agent.AndroidAgentToolEnv(appContext, loginState)
        else DemoPluginToolEnv(appContext, demo),
        host = AgentHost.None,
        allowInteractiveLogin = demo == null,
        demo = demo,
    )

    private fun errorJson(tool: String, reason: String): String = buildJsonObject {
        put("ok", false)
        put("tool", tool)
        put("error", reason)
    }.toString()

    // ── 统一认证站点（#631） ────────────────────────────────────────────────

    override fun siteRequest(siteId: String, method: String, url: String, headersJson: String, body: String?): String {
        if (Looper.myLooper() == Looper.getMainLooper()) return siteErrorJson("main_thread")
        if (demo != null) return siteErrorJson("demo_unavailable")
        if (!current()) return siteErrorJson("session_changed")
        val site = casSites.firstOrNull { it.id == siteId.trim() }
            ?: return siteErrorJson("unknown_site")
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return siteErrorJson("bad_url")
        if (!httpUrl.isHttps) return siteErrorJson("bad_url")
        // 白名单：显式声明的域名（含其子域）；没声明就只放行入口主机本身（CodeRabbit #149）
        val host = httpUrl.host
        val allowed = if (site.domains.isEmpty()) {
            site.entryUrl.toHttpUrlOrNull()?.host == host
        } else {
            host in site.domains || site.domains.any { host.endsWith(".$it") }
        }
        if (!allowed) return siteErrorJson("domain_not_allowed")
        val methodUpper = method.trim().uppercase()
        if (methodUpper !in SITE_METHODS) return siteErrorJson("bad_method")
        if (body != null && methodUpper in SITE_BODYLESS_METHODS) return siteErrorJson("bad_request")

        val headers = runCatching {
            AppJson.decodeFromString<JsonObject>(headersJson.ifBlank { "{}" })
        }.getOrNull() ?: return siteErrorJson("bad_headers")
        if (headers.size > SITE_HEADER_MAX) return siteErrorJson("bad_headers")
        val request = try {
            val builder = okhttp3.Request.Builder().url(httpUrl)
            headers.forEach { (name, value) ->
                val v = (value as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: return siteErrorJson("bad_headers")
                // 名称先归一化再判敏感头：`{" Cookie ": …}` 这种变体不能绕过（CodeRabbit #165）。
                // Cookie 会带会话；Host 能把请求路由到白名单外的虚拟主机（CodeRabbit 六轮）；
                // Proxy-* 是代理控制头。一律拒绝，普通请求头照常放行。
                val trimmed = name.trim()
                if (trimmed.equals("Cookie", ignoreCase = true) ||
                    trimmed.equals("Host", ignoreCase = true) ||
                    trimmed.startsWith("Proxy-", ignoreCase = true)
                ) return siteErrorJson("bad_headers")
                builder.header(trimmed, v)
            }
            // POST / PUT / PATCH 省略正文就发空正文，OkHttp 要求这几种方法必须带正文
            val requestBody = (body ?: "".takeIf { methodUpper in SITE_BODY_REQUIRED_METHODS })?.toRequestBody(null)
            when (methodUpper) {
                "GET" -> builder.get()
                "HEAD" -> builder.head()
                "DELETE" -> if (requestBody != null) builder.delete(requestBody) else builder.delete()
                else -> builder.method(methodUpper, requestBody)
            }
            builder.build()
        } catch (_: Exception) {
            return siteErrorJson("bad_headers")
        }

        val mgr = loginState.sessionManager ?: return siteErrorJson("unavailable")
        val silent = PluginManager.get(appContext).inAgentToolCall()
        return try {
            runBlocking { withSessionGuard(current) { siteCall(site, request, mgr, silent) } }
        } catch (_: StaleSessionOperation) {
            siteErrorJson("session_changed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            siteErrorJson(siteErrorReason(e))
        }
    }

    private suspend fun siteCall(
        site: PluginCasSite,
        request: okhttp3.Request,
        mgr: com.xjtu.toolbox.auth.SessionManager,
        silent: Boolean,
    ): String {
        val session = PluginManager.get(appContext).siteSession(mgr, pluginId, versionCode, site)
            ?: return siteErrorJson("plugin_disabled")
        return session.requestMutex.withLock {
            // 排队等锁期间可能切了号：读凭据前再确认一次，旧账号发起的请求不能以新账号身份发出
            checkSessionGuard()
            session.reAuthSilent = silent
            try {
                // 凭据与代数取原子快照（CodeRabbit 五轮）：必然同属一个账号。整个
                // 「登录 → 请求 → 失效重认证 → 重放」都绑定在这份代数上，中途切号立即报错
                val (creds, accountEpoch) = mgr.credentialsWithEpoch()
                    ?: return siteErrorJson("not_logged_in")
                session.ensureLogin(
                    creds.first, creds.second,
                    silent = silent, userInitiated = !silent,
                    accountEpoch = accountEpoch,
                )
                // 不跟随重定向：声明站点的 302 能把请求带到未声明主机，3xx 原样回给插件自己判（CodeRabbit #195）
                val response = session.executeWithReAuth(request, followRedirects = false, accountEpoch = accountEpoch)
                val (status, responseBody) = response.use { resp ->
                    val source = resp.body.source()
                    source.request(SITE_RESPONSE_MAX_BYTES + 1)
                    val bytes = source.readByteArray(minOf(source.buffer.size, SITE_RESPONSE_MAX_BYTES.toLong()))
                    resp.code to String(bytes, Charsets.UTF_8)
                }
                // 正文读取也可能横跨切号：返回前最后校验一次，旧账号的响应绝不交给插件（CodeRabbit 七轮）
                if (com.xjtu.toolbox.account.AccountContext.switchEpoch != accountEpoch) {
                    throw AccountSwitchedException(site.id)
                }
                buildJsonObject {
                    put("ok", true)
                    put("status", status)
                    put("body", responseBody)
                }.toString()
            } finally {
                session.reAuthSilent = false
            }
        }
    }

    private fun siteErrorJson(reason: String): String = buildJsonObject {
        put("ok", false)
        put("error", reason)
    }.toString()

    private fun siteErrorReason(e: Exception): String = when (e) {
        is MfaRequiredException -> "mfa_required"
        is MfaCancelledException -> "mfa_cancelled"
        is AccountSwitchedException -> "account_switched"
        is PasswordInvalidatedException -> "password_invalidated"
        is LoginCooldownException -> "cooldown"
        is AuthExpiredException -> "auth_expired"
        else -> e.message?.take(200)?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    override fun currentUserProfile(): String {
        if (!current()) return pluginUserProfileError("session_changed")
        val result = try {
            if (demo != null) pluginUserProfileJson(demo.student.let {
                com.xjtu.toolbox.hello.HelloProfile(
                    name = it.name, sno = it.studentId, departmentName = it.department,
                    professionName = it.major, className = it.className, academyName = it.academy,
                    campusName = it.campus, grade = it.grade, schoolingLen = it.schoolingYears, cardId = it.cardNumber,
                )
            }, identityType = "undergraduate")
            else ProcessLoginState.get(appContext).accountManager.withCommittedAccount { _, activation ->
                pluginUserProfileJson(HelloProfileStore.cached(appContext, activation.accountId))
            } ?: pluginUserProfileError(if (loginState.isLoggedIn) "profile_unavailable" else "not_logged_in")
        } catch (_: Exception) {
            pluginUserProfileError("profile_unavailable")
        }
        return if (current()) result else pluginUserProfileError("session_changed")
    }

    override fun openAsset(name: String): ByteArray? = runCatching {
        ZipFile(apkFile).use { zip ->
            val entry = zip.getEntry("assets/${name.trimStart('/')}") ?: return null
            zip.getInputStream(entry).use { it.readBytes() }
        }
    }.getOrNull()

    override fun openPackageFile(path: String): ByteArray? = runCatching {
        val relative = path.trimStart('/')
        if (!PluginPackages.isSafePath(relative)) return null
        val root = packageDir.canonicalFile
        val target = File(root, relative).canonicalFile
        // 防 ../ 跳出包目录：解析完的真实路径必须还在包里
        if (!target.path.startsWith(root.path + File.separator)) return null
        if (!target.isFile) return null
        target.readBytes()
    }.getOrNull()

    override fun hasTimerDndAccess(): Boolean = AutoDndScheduler.hasAccess(appContext)

    override fun scheduleTimer(endsAtMs: Long, focusDnd: Boolean): Boolean =
        PluginManager.get(appContext).scheduleTimer(this, endsAtMs, focusDnd)

    override fun cancelTimer(): Boolean = PluginManager.get(appContext).cancelTimer(this)

    override fun notify(title: String, text: String) = notify(title, text, headsUp = false)

    override fun notify(title: String, text: String, headsUp: Boolean) {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val channel = ensureChannel(manager, headsUp)
        val launch = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
        val pending = launch?.let {
            PendingIntent.getActivity(
                appContext,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val notification = NotificationCompat.Builder(appContext, channel)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(
                if (headsUp) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .apply { if (pending != null) setContentIntent(pending) }
            .build()
        runCatching { manager.notify(pluginId.hashCode(), notification) }
    }

    /** 建渠道并返回它的 id。渠道建过之后重要级别就改不动了，所以要按需重建。 */
    private fun ensureChannel(manager: NotificationManager, headsUp: Boolean): String {
        val id = if (headsUp) CHANNEL_ID_ALERTS else CHANNEL_ID
        val wanted = if (headsUp) {
            NotificationManager.IMPORTANCE_HIGH
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }
        val existing = manager.getNotificationChannel(id)
        if (existing != null) {
            if (existing.importance >= wanted) return id
            // 重要级别建的时候定死，想升只能删了重建（用户改过的设置会跟着重置）
            manager.deleteNotificationChannel(id)
        }
        manager.createNotificationChannel(
            NotificationChannel(
                id,
                if (headsUp) AppStrings.current.pluginNotifChannelHeadsup else AppStrings.current.pluginNotifChannelNormal,
                wanted,
            ).apply {
                description = if (headsUp) {
                    AppStrings.current.pluginNotifChannelHeadsupDesc
                } else {
                    AppStrings.current.pluginNotifChannelNormalDesc
                }
                if (headsUp) enableVibration(true)
            },
        )
        return id
    }

    override fun dataDir(): String = PluginRegistry.dataDir(appContext, pluginId).absolutePath

    override fun toast(message: String) {
        mainHandler.post {
            runCatching { com.xjtu.toolbox.platform.showBriefMessage(message) }
        }
    }

    override fun log(message: String) {
        Log.d("Plugin/$pluginId", message)
    }

    companion object {
        /** 普通插件通知的渠道 id。 */
        private const val CHANNEL_ID = "plugin_notifications"

        /** 会悬浮的插件通知渠道 id（重要级别 HIGH）。 */
        private const val CHANNEL_ID_ALERTS = "plugin_alerts"

        private val TOOLS_WITHOUT_DEMO_DATA = setOf(
            "get_coupons", "get_fitness_score",
        )

        /**
         * 只读学校工具白名单。写入类（add_schedule_event / set_alarm / preference /
         * app_setting / save_file / activity）刻意不在这里，插件硬调会回 not_allowed。
         */
        private val READ_ONLY_TOOLS = setOf(
            "get_calendar",
            "get_schedule",
            "get_exam_schedule",
            "search_school_courses",
            "get_empty_rooms",
            "get_attendance",
            "get_grades",
            "get_card_info",
            "get_notifications",
            "search_yellow_page",
            "find_faculty",
            "get_library",
            "list_zyxf",
            "read_zyxf_file",
            "get_textbooks",
            "get_coupons",
            "get_lms",
            "get_lms_activity",
            "get_fitness_score",
        )

        /** [siteRequest] 允许的 HTTP 方法。 */
        private val SITE_METHODS = setOf("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD")

        /** 不带请求体的方法。 */
        private val SITE_BODYLESS_METHODS = setOf("GET", "HEAD")
        private val SITE_BODY_REQUIRED_METHODS = setOf("POST", "PUT", "PATCH")

        /** [siteRequest] 自定义请求头数量上限。 */
        private const val SITE_HEADER_MAX = 32

        /** [siteRequest] 响应体读入上限（字节），超出截断。 */
        private const val SITE_RESPONSE_MAX_BYTES = 2L * 1024 * 1024
    }
}
