package com.xjtu.toolbox.telemetry

import android.content.Context
import com.xjtu.toolbox.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Android 宿主的阶段 1 遥测入口：只上报每个自然日的一条活跃事件及版本信息。
 *
 * - 默认未选择：不生成安装 ID、不排事件、不发请求；弹窗中「允许」默认勾选，仍需用户确认。
 * - 允许后上报每日活跃与版本；暂不开启或之后关闭时只上报同一匿名 ID 的 opt_out 状态。
 * - 之后重新开启沿用同一 ID 并恢复正常统计；可在设置 → 数据与隐私里随时切换。
 * - 普通本地 debug 构建不上报；CI 发布的 Dev 预览包（debug + 预览后缀）标 dev，
 *   release 变体的预览包标 beta，正式版标 release。每种渠道都必须用户明确同意后才启用。
 * - 所有网络失败都被吞掉并留在本机队列，绝不影响启动、公告或反馈。
 */
object TelemetryRecorder {
    private const val PREFS = "telemetry"
    private val RETRY_START_MS = 30_000L
    private const val RETRY_ROUNDS = 4
    private const val RETRY_MAX_MS = 10 * 60_000L

    private var engine: TelemetryEngine? = null
    private var scope: CoroutineScope? = null
    private var store: TelemetryStore? = null
    private var retryJob: Job? = null

    /** 当前构建是否允许把数据发到遥测后端。只有普通本地 debug 包被排除。 */
    val isAvailable: Boolean
        get() = telemetryAvailableFor(
            debug = BuildConfig.DEBUG,
            preview = BuildConfig.IS_PREVIEW,
            baseUrl = BuildConfig.TELEMETRY_BASE_URL,
        )

    val isEnabled: Boolean
        get() = isAvailable && store?.isEnabled() == true

    internal val consent: TelemetryConsent?
        get() = store?.consent()

    /** 需要在用户协议之后询问一次匿名统计意愿；已有选择或被拒/同意都不再询问。 */
    fun needsConsent(): Boolean = isAvailable && consent == null

    /** 在 XjtuApp.onCreate 中、AppForeground.install 之前调用一次。 */
    fun install(context: Context, applicationScope: CoroutineScope) {
        if (engine != null) return
        val app = context.applicationContext
        val state = TelemetryStore(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
        val transport = OkHttpTelemetryTransport(BuildConfig.TELEMETRY_BASE_URL)
        val info = TelemetryVersionInfo(
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            channel = telemetryChannelFor(
                debug = BuildConfig.DEBUG,
                preview = BuildConfig.IS_PREVIEW,
                devApp = BuildConfig.IS_DEV_APP,
            ),
        )
        store = state
        scope = applicationScope
        engine = TelemetryEngine(state, transport, info)
    }

    /**
     * 首启提示按钮或设置开关调用。关闭时丢弃未发活跃事件、保留同一匿名 ID，并请求服务端记为暂不开启。
     * 该入口内部异步执行，不让磁盘或网络阻塞界面；UI 的开关状态由用户选择直接驱动。
     */
    fun setEnabled(enabled: Boolean) {
        if (!isAvailable) return
        val target = engine ?: return
        val hostScope = scope ?: return
        hostScope.launch(Dispatchers.IO) {
            val ok = runCatching { target.setEnabled(enabled) }.getOrDefault(false)
            handleAttempt(ok)
        }
    }

    /** AppForeground.onStart 调用：允许时每日排入 app_active；任何状态都重试待发 opt_out/旧版删除请求。 */
    fun onAppForeground() {
        if (!isAvailable) return
        val target = engine ?: return
        val hostScope = scope ?: return
        hostScope.launch(Dispatchers.IO) {
            val ok = runCatching { target.onForeground() }.getOrDefault(false)
            handleAttempt(ok)
        }
    }

    /**
     * 失败后仅在本次进程存活期间做有限指数退避：30s、60s、120s、240s。
     * 全部失败也没关系，队列/旧版删除请求已落盘，下次进程启动或回到前台继续重试。
     */
    @Synchronized
    private fun handleAttempt(ok: Boolean) {
        if (ok) {
            retryJob?.cancel()
            retryJob = null
            return
        }
        if (retryJob?.isActive == true) return
        val hostScope = scope ?: return
        val target = engine ?: return
        retryJob = hostScope.launch(Dispatchers.IO) {
            var waitMs = RETRY_START_MS
            repeat(RETRY_ROUNDS) {
                delay(waitMs)
                val done = runCatching { target.onForeground() }.getOrDefault(false)
                if (done) return@launch
                waitMs = (waitMs * 2).coerceAtMost(RETRY_MAX_MS)
            }
        }
    }
}
