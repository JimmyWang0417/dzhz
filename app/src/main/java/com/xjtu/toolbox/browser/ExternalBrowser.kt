package com.xjtu.toolbox.browser

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/**
 * 「在外部浏览器打开」（#1056、#1123）把网页交给本应用之外的浏览器，全部收在这一个文件里，纯逻辑可单测。
 *
 * 以前的做法是把原始 VIEW Intent 交给系统：默认解析到别的应用就隐式启动它，解析回本应用（或没有默认）就用
 * `createChooser` + `EXTRA_EXCLUDE_COMPONENTS` 排除本包。用户批准本应用接管学校域名后两条路都会出问题：
 * 系统对 `ACTION_VIEW` + http(s) 的解析会先做域名验证筛选（Android 14 起见 PMS 的
 * `CrossProfileIntentResolverEngine.filterCandidatesWithDomainPreferredActivitiesLPrBody`）：域名已被本应用接管时，
 * 带 `MATCH_DEFAULT_ONLY` 的查询只返回本应用、不再附带浏览器。系统选择器正是带这个标志查候选的——
 * 结果候选被筛空，再被排除列表去掉本应用，只剩「没有应用可执行此操作」（#1123 截图）；不排除或隐式启动则被系统
 * 解析回本应用（MainActivity 又接住学校链接重新进内置浏览器）。
 *
 * 所以这里不信系统的二次解析：只用不带 `MATCH_DEFAULT_ONLY` 的 [PackageManager.queryIntentActivities] 取原始候选
 * （域名验证筛选不生效），排除本包后**显式指定**外部浏览器的组件——显式 Intent 不过域名验证，系统也不会再把它解析回
 * 本应用。候选只有一个就直接拉起；有多个时由应用内选择单让用户挑（系统的 `createChooser` 在这条路上查不到浏览器）。
 */
internal sealed interface ExternalBrowserPlan {
    /** 直接显式拉起这一个外部浏览器。 */
    data class Launch(val component: ComponentName) : ExternalBrowserPlan

    /** 有多个外部浏览器：由应用内选择单让用户挑一个。 */
    data class Pick(val browsers: List<ComponentName>) : ExternalBrowserPlan

    /** 除了本应用没有别的应用能打开这条链接。 */
    data object Unavailable : ExternalBrowserPlan
}

/**
 * 决定「在外部浏览器打开」往哪走（纯逻辑可单测）。
 *
 * @param defaultHandler 系统此刻为这条链接解析出的默认处理者；没有默认时是系统选择器本身（包名 `android`，
 *   个别 ROM 的选择器在别的包名下，所以下面还要求它确实是这条链接的外部候选之一才认）。
 * @param ownPackage 本应用包名；它的组件（含别名、debug/dev 后缀包）一律不出现在去向里。
 * @param candidates 能打开这条链接的全部活动组件（[externalBrowserCandidates] 的原始结果）。
 *
 * - 默认处理者是外部候选里的浏览器（用户把 Chrome 等设成了默认浏览器）→ 显式交给它；
 * - 默认是本应用、是系统选择器（不在候选里）或没有默认 → 排除本包：只剩一个外部浏览器就显式拉起它，多个走应用内选择单；
 * - 一个外部浏览器都没有 → [ExternalBrowserPlan.Unavailable]。
 *
 * 同一个包可能有多个活动都能打开网页（如浏览器的主界面和独立标签页界面），按包去重只留第一个，免得选择单里
 * 同一个应用出现两行。
 */
internal fun planExternalBrowser(
    defaultHandler: ComponentName?,
    ownPackage: String,
    candidates: List<ComponentName>,
): ExternalBrowserPlan {
    // 按包名排序，选择单里的顺序不随系统返回候选的先后而变
    val others = candidates.filter { it.packageName != ownPackage }.distinctBy { it.packageName }.sortedBy { it.packageName }
    if (others.isEmpty()) return ExternalBrowserPlan.Unavailable
    val preferred = defaultHandler?.takeIf { d ->
        d.packageName != ownPackage && d.packageName != "android" && others.any { it.packageName == d.packageName }
    }
    if (preferred != null) return ExternalBrowserPlan.Launch(preferred)
    return if (others.size == 1) ExternalBrowserPlan.Launch(others.single()) else ExternalBrowserPlan.Pick(others)
}

/** 问系统要这条链接的原始候选（flags 0，不带 `MATCH_DEFAULT_ONLY`，不做域名验证筛选）。 */
internal fun externalBrowserCandidates(context: Context, url: String): List<ComponentName> {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    val all = runCatching { context.packageManager.queryIntentActivities(view, 0) }.getOrDefault(emptyList())
    return all.mapNotNull { ri -> ri.activityInfo?.let { ai -> ComponentName(ai.packageName, ai.name) } }
}

/** 系统此刻为这条链接解析出的默认处理者；没有默认时返回系统选择器的组件（包名 `android`），读不到返回 null。 */
internal fun externalBrowserDefaultHandler(context: Context, url: String): ComponentName? {
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    return runCatching {
        context.packageManager.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    }.getOrNull()?.let { ComponentName(it.packageName, it.name) }
}

/** 按系统当前状态算出这条链接在外部浏览器里的去向。 */
internal fun planExternalBrowser(context: Context, url: String): ExternalBrowserPlan =
    planExternalBrowser(externalBrowserDefaultHandler(context, url), context.packageName, externalBrowserCandidates(context, url))

/** 显式拉起 [component] 打开 [url]；组件在查询之后被卸载或停用时返回 false，由调用方提示。 */
internal fun launchExternalBrowser(
    context: Context,
    url: String,
    component: ComponentName,
    recordLease: Boolean = true,
    newTask: Boolean = false,
): Boolean {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setComponent(component).apply {
        if (newTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val launched = runCatching { context.startActivity(intent); true }.getOrDefault(false)
    if (launched && recordLease) ExternalBrowserHandoff.recordLaunch(url, component)
    return launched
}

/** 取外部浏览器显示名；取不到时退回包名。 */
internal fun externalBrowserLabel(context: Context, component: ComponentName): String {
    val pm = context.packageManager
    return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(component.packageName, 0)).toString() }
        .getOrDefault(component.packageName)
}

/** 应用内「选择浏览器」单里的一行。 */
internal data class ExternalBrowserOption(val component: ComponentName, val label: String, val icon: ImageBitmap?)

/** 选择单的内容：要打开的地址 + 可挑的外部浏览器（图标与名称在这里一次性取好，组合期不再读包管理器）。 */
internal data class ExternalBrowserPicker(
    val url: String,
    val options: List<ExternalBrowserOption>,
    val onLaunched: () -> Unit,
)

/** 网页和考勤共用同一套外部浏览器选择逻辑。用户取消选择或启动失败不算离开应用。 */
internal class ExternalBrowserLauncher(private val context: Context) {
    var picker by mutableStateOf<ExternalBrowserPicker?>(null)
        private set

    fun open(url: String, onLaunched: () -> Unit = {}) {
        when (val plan = runCatching { planExternalBrowser(context, url) }.getOrDefault(ExternalBrowserPlan.Unavailable)) {
            is ExternalBrowserPlan.Launch -> launch(url, plan.component, onLaunched)
            is ExternalBrowserPlan.Pick -> picker = ExternalBrowserPicker(
                url, plan.browsers.map { externalBrowserOption(context, it) }, onLaunched,
            )
            ExternalBrowserPlan.Unavailable -> unavailable()
        }
    }

    fun dismiss() {
        picker = null
    }

    fun choose(option: ExternalBrowserOption) {
        val choice = picker ?: return
        if (option !in choice.options) return
        dismiss()
        launch(choice.url, option.component, choice.onLaunched)
    }

    private fun launch(url: String, component: ComponentName, onLaunched: () -> Unit) {
        if (runCatching { launchExternalBrowser(context, url, component) }.getOrDefault(false)) onLaunched()
        else unavailable()
    }

    private fun unavailable() = com.xjtu.toolbox.platform.showBriefMessage("没有可用的浏览器")
}

/** 取外部浏览器在选择单里显示的名称与图标；取不到时退回包名、不显示图标。 */
internal fun externalBrowserOption(context: Context, component: ComponentName): ExternalBrowserOption {
    val label = externalBrowserLabel(context, component)
    val icon = runCatching { context.packageManager.getApplicationIcon(component.packageName).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    return ExternalBrowserOption(component, label, icon)
}
