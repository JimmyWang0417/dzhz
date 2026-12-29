package com.xjtu.toolbox.browser

import android.content.Context
import android.content.Intent
import android.content.pm.verify.domain.DomainVerificationManager
import android.net.Uri
import android.provider.Settings
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 学校链接接管（#1056）的 Android 系统交互封装。
 * 纯 URL 校验、中转还原、授权状态归纳与文案已抽离至 `:shared:network`（`SchoolLinksRules.kt`）。
 */

/** 系统「按域名管理链接」的设置页。没有公开常量，只能写字面量（Android 12+ 可用）。 */
internal const val ACTION_MANAGE_DOMAIN_URLS = "android.settings.MANAGE_DOMAIN_URLS"

/**
 * 读系统此刻给本应用的域名授权状态（Android 12+ `DomainVerificationManager`）。
 * 任何异常（厂商没实现、权限限制）都当作「读不到」，不崩、不瞎猜。
 */
internal fun readSchoolLinksSummary(context: Context): SchoolLinksSummary {
    val state = runCatching {
        val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return@runCatching null
        manager.getDomainVerificationUserState(context.packageName)
    }.getOrNull() ?: return summarizeSchoolLinks(null, null)
    return summarizeSchoolLinks(state.isLinkHandlingAllowed, state.hostToStateMap)
}

/** 问系统此刻的授权状态，得出 [host] 的闸门结论；任何异常都当作读不到（[SchoolLinkGate.UNKNOWN]）。 */
internal fun readSchoolLinkGate(context: Context, host: String?): SchoolLinkGate = readSchoolLinkGateResolver(context)(host)

/**
 * 读一次系统授权状态，返回「按主机查闸门」的函数（同一份快照）。学校链接解析时原始链接与还原后的目标
 * 各要查一次，共用一次读取（#1056 审查：目标域名也必须获准）。
 */
internal fun readSchoolLinkGateResolver(context: Context): (String?) -> SchoolLinkGate {
    val state = runCatching {
        val manager = context.getSystemService(DomainVerificationManager::class.java) ?: return@runCatching null
        manager.getDomainVerificationUserState(context.packageName)
    }.getOrNull() ?: return { SchoolLinkGate.UNKNOWN }
    return { host -> schoolLinkGate(host, state.isLinkHandlingAllowed, state.hostToStateMap) }
}

/**
 * 进系统设置的候选 Intent 链，按顺序尝试，第一个能拉起的就用。
 *
 * - 非三星：`ACTION_APP_OPEN_BY_DEFAULT_SETTINGS` 带 `package:`，直达本应用的「打开支持的链接」；
 * - 三星（One UI 4 / Android 12 起已知问题）：那个 Action 会直接把设置弄崩，**根本不尝试**，改走
 *   `MANAGE_DOMAIN_URLS`（按域名管理链接）；
 * - 再不行退回应用详情页，至少让用户能自己找到入口。
 *
 * 全部带 `FLAG_ACTIVITY_NEW_TASK`：调用方可能是非 Activity 的 Context。
 */
internal fun appLinksSettingsIntents(packageName: String, manufacturer: String?): List<Intent> {
    val byDefault = Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, Uri.parse("package:$packageName"))
    val domainUrls = Intent(ACTION_MANAGE_DOMAIN_URLS)
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    val chain = if (isSamsungManufacturer(manufacturer)) listOf(domainUrls, details) else listOf(byDefault, domainUrls, details)
    return chain.map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}

/** 打开系统设置；整条链都拉不起来时给一句明确的去处。 */
internal fun openAppLinksSettings(
    context: Context,
    manufacturer: String? = android.os.Build.MANUFACTURER,
): Boolean {
    for (intent in appLinksSettingsIntents(context.packageName, manufacturer)) {
        if (runCatching { context.startActivity(intent) }.isSuccess) return true
    }
    showFailure(AppStrings.current.schoolLinksSettingsError)
    return false
}
