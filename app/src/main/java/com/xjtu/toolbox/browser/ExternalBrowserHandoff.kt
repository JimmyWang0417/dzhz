package com.xjtu.toolbox.browser

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 从内置浏览器「在外部浏览器打开」后，允许自动弹回原浏览器的最长租约时长。 */
internal const val EXTERNAL_BROWSER_LEASE_MS = 90_000L

/** 同一外放租约内最多自动显式弹回原浏览器的次数；超出后触发熔断改弹底部回跳提示条。 */
internal const val EXTERNAL_BROWSER_MAX_AUTO_BOUNCES = 2

/** `MainActivity` 收到学校域名 `ACTION_VIEW` 时对外放回调的判定结果。 */
internal sealed interface ExternalBrowserBounce {
    /** 非外放回弹（普通默认打开、微信/QQ 点入、租约过期等），照常走现有深链逻辑。 */
    data object PassThrough : ExternalBrowserBounce

    /** 命中外放租约且未达熔断上限：不进内置浏览器、不消耗一次性 `ticket`，直接原样显式转回原浏览器。 */
    data class AutoReturn(val url: String, val component: ComponentName, val attempt: Int) : ExternalBrowserBounce

    /** 同一流程自动弹回已达上限：仍拦住不消耗一次性 `ticket`，由底部提示条交给用户手动回跳。 */
    data class CircuitBroken(val url: String, val component: ComponentName) : ExternalBrowserBounce
}

/** 从 `Intent.EXTRA_REFERRER` / `EXTRA_REFERRER_NAME` 解析出的来源信息。 */
internal data class ExtraReferrerInfo(
    val packageName: String? = null,
    val webHost: String? = null,
)

/** 是否是允许参与外放租约与回弹判定的纯 HTTP(S) 学校域名 URL（拒绝带 userinfo 的地址）。 */
internal fun isBounceEligibleSchoolUrl(raw: String?): Boolean {
    if (raw.isNullOrBlank()) return false
    val parsed = raw.toHttpUrlOrNull() ?: return false
    val isWebScheme = parsed.scheme == "http" || parsed.scheme == "https"
    return isWebScheme && parsed.username.isEmpty() && parsed.password.isEmpty() && isSchoolHost(parsed.host)
}

/** 解析来源 URI：区分 `android-app://<pkg>` 应用来源与 `http(s)://` 网页来源。 */
internal fun parseExtraReferrer(uri: Uri?): ExtraReferrerInfo {
    if (uri == null) return ExtraReferrerInfo()
    return when {
        uri.scheme.equals("android-app", ignoreCase = true) ->
            ExtraReferrerInfo(packageName = uri.authority?.takeIf { it.isNotBlank() })
        uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true) ->
            ExtraReferrerInfo(webHost = uri.toString().toHttpUrlOrNull()?.host)
        else -> ExtraReferrerInfo()
    }
}

/**
 * 判定回调是否来自租约内拉起的那个外部浏览器。
 *
 * 优先信任系统提供的调用方包名（Android 15+ `currentCaller` 或 `Activity.referrer`）：
 * 若系统明确给出了别的包名（如微信、QQ），即使对方伪造 `EXTRA_APPLICATION_ID` 或网页 `EXTRA_REFERRER` 也一律拒绝。
 * 仅在系统未提供调用方包名（如部分国产 ROM / 容器剥离 `mReferrer`）时，才按
 * `EXTRA_APPLICATION_ID` → `android-app://` → 校内网页 `EXTRA_REFERRER` 依次兜底。
 */
internal fun isFromLeasedBrowser(
    leasePackage: String,
    systemCallerPackage: String?,
    appIdExtra: String?,
    extraReferrerPackage: String?,
    extraReferrerWebHost: String?,
): Boolean {
    if (!systemCallerPackage.isNullOrBlank()) return systemCallerPackage == leasePackage
    if (!appIdExtra.isNullOrBlank()) return appIdExtra == leasePackage
    if (!extraReferrerPackage.isNullOrBlank()) return extraReferrerPackage == leasePackage
    return extraReferrerWebHost != null && isSchoolHost(extraReferrerWebHost)
}

/** 外放租约与回弹熔断状态机（纯逻辑可注入时钟单测）。 */
internal class ExternalBrowserHandoffTracker(
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class Lease(
        val component: ComponentName,
        val expiresAtMs: Long,
        val bounces: Int = 0,
    )

    private val lock = Any()
    private var lease: Lease? = null

    fun recordLaunch(url: String, component: ComponentName) {
        if (!isBounceEligibleSchoolUrl(url)) return
        synchronized(lock) {
            lease = Lease(component = component, expiresAtMs = nowMs() + EXTERNAL_BROWSER_LEASE_MS, bounces = 0)
        }
    }

    fun clear() {
        synchronized(lock) {
            lease = null
        }
    }

    fun inspectIncoming(
        action: String?,
        rawUrl: String?,
        launchedFromHistory: Boolean,
        isInternalOrAlias: Boolean,
        systemCallerPackage: String?,
        appIdExtra: String?,
        extraReferrer: ExtraReferrerInfo,
    ): ExternalBrowserBounce {
        val eligible = action == Intent.ACTION_VIEW &&
            !launchedFromHistory &&
            !isInternalOrAlias &&
            isBounceEligibleSchoolUrl(rawUrl)
        if (!eligible || rawUrl == null) {
            clear()
            return ExternalBrowserBounce.PassThrough
        }
        return synchronized(lock) {
            val current = lease ?: return@synchronized ExternalBrowserBounce.PassThrough
            if (nowMs() > current.expiresAtMs || !matchesLease(current.component.packageName, systemCallerPackage, appIdExtra, extraReferrer)) {
                lease = null
                return@synchronized ExternalBrowserBounce.PassThrough
            }
            if (current.bounces < EXTERNAL_BROWSER_MAX_AUTO_BOUNCES) {
                val next = current.bounces + 1
                lease = current.copy(bounces = next)
                ExternalBrowserBounce.AutoReturn(rawUrl, current.component, next)
            } else {
                lease = null
                ExternalBrowserBounce.CircuitBroken(rawUrl, current.component)
            }
        }
    }

    private fun matchesLease(
        leasePackage: String,
        systemCallerPackage: String?,
        appIdExtra: String?,
        extraReferrer: ExtraReferrerInfo,
    ): Boolean = isFromLeasedBrowser(
        leasePackage = leasePackage,
        systemCallerPackage = systemCallerPackage,
        appIdExtra = appIdExtra,
        extraReferrerPackage = extraReferrer.packageName,
        extraReferrerWebHost = extraReferrer.webHost,
    )
}

/** 进程级外放租约实例：由 `launchExternalBrowser` 写入，由 `MainActivity.consumeLaunchIntent` 核验。 */
internal object ExternalBrowserHandoff {
    private val tracker = ExternalBrowserHandoffTracker()

    fun recordLaunch(url: String, component: ComponentName) = tracker.recordLaunch(url, component)

    fun clear() = tracker.clear()

    fun inspectIncoming(
        action: String?,
        rawUrl: String?,
        launchedFromHistory: Boolean,
        isInternalOrAlias: Boolean,
        systemCallerPackage: String?,
        appIdExtra: String?,
        extraReferrer: ExtraReferrerInfo,
    ): ExternalBrowserBounce = tracker.inspectIncoming(
        action = action,
        rawUrl = rawUrl,
        launchedFromHistory = launchedFromHistory,
        isInternalOrAlias = isInternalOrAlias,
        systemCallerPackage = systemCallerPackage,
        appIdExtra = appIdExtra,
        extraReferrer = extraReferrer,
    )
}
