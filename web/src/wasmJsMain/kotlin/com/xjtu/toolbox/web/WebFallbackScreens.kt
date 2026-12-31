package com.xjtu.toolbox.web
import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import com.xjtu.toolbox.home.AppServices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.ServiceCategory
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.web.l10n.WebStrings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.TextLink

/** Web 这一端做不到的那几格的落点，以及「学辅」那一格自己的页。 */

@Composable
internal fun WebConnectionScreen(failed: Boolean, onRetry: () -> Unit, onOpenSettings: () -> Unit, onOpenAccounts: () -> Unit) {
    val colors = DzhzTheme.colors
    val strings = WebStrings.current
    Box(
        modifier = Modifier.fillMaxSize().background(colors.page).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!failed) io.github.dzhz.ui.feedback.ThemedLoader()
            Text(
                if (failed) strings.connFailed else strings.connConnecting,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.ink,
                style = DzhzTheme.type.title,
                textAlign = TextAlign.Center,
            )
            PillButton(text = strings.connSettings, onClick = onOpenSettings)
            PillButton(text = strings.connAccounts, onClick = onOpenAccounts)
            if (failed) {
                Text(
                    strings.connCheckNetwork,
                    color = colors.muted,
                    style = DzhzTheme.type.small,
                    textAlign = TextAlign.Center,
                )
                PillButton(strings.connRetry, onClick = onRetry, primary = true)
            }
        }
    }
}

/** 网页版打不开的那一屏：标题 + 一句说明 + 可选的动作。 */
@Composable
internal fun WebUnavailableScreen(
    title: String,
    why: String,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    val cs = DzhzTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = cs.ink, fontSize = TextSizes.Title, fontWeight = FontWeight.Bold)
        Text(why, color = cs.muted, fontSize = TextSizes.Note)
        actions()
    }
}

/**
 * 支持清单（`WebSupport.openableRouteIds`）上有这一条、`AppPage` 却没有它的分支：清单与 `when` 分支
 * 必须同时改。对用户只说打不开，原因记日志。
 */
@Composable
internal fun WebSupportMismatchScreen(route: AppRoute, onNavigate: (WebTarget) -> Unit) {
    val strings = WebStrings.current
    WebUnavailableScreen(
        title = strings.pageUnavailableTitle,
        why = strings.pageUnavailableWhy(route.id),
    ) {
        PillButton(
            text = strings.pageUnavailableHome,
            onClick = { onNavigate(WebTarget.App(AppRoute.Main)) },
            primary = true,
        )
    }
}

/** 「学辅」那一格：web 这一端的可点目录。 */
@Composable
internal fun WebServicesScreen(
    serveMode: Boolean,
    onNavigate: (WebTarget) -> Unit,
    visibleRouteIds: Set<String> = WebSupport.usableRouteIds(serveMode),
) {
    val cs = DzhzTheme.colors
    val strings = WebStrings.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(strings.servicesTitle, color = cs.ink, fontSize = TextSizes.Title, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))

        ServiceCategory.entries.forEach { category ->
            val rows = WebSupport.openableCatalog.filter { it.route.id in visibleRouteIds && it.category == category }
            if (rows.isEmpty()) return@forEach
            Text(category.title, color = cs.accent, fontSize = TextSizes.Note, fontWeight = FontWeight.Bold)
            rows.forEach { service -> ServiceEntryRow(service, onNavigate) }
            Spacer(Modifier.height(6.dp))
        }

        val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
        val unusable = AppServices.all.filter { (agentEnabled || it.route != AppRoute.Agent) && it.route.id !in visibleRouteIds }
        if (unusable.isNotEmpty()) {
            Text(
                if (serveMode) strings.servicesUnsupportedWeb else strings.servicesUnsupportedServer,
                color = cs.accent,
                fontSize = TextSizes.Note,
                fontWeight = FontWeight.Bold,
            )
            Text(
                unusable.joinToString(" · ") { it.title },
                color = cs.muted,
                fontSize = TextSizes.Note,
            )
            Spacer(Modifier.height(6.dp))
        }

        // 会话屏只在 serve 模式下有意义；campus-api 形态凭据托管在反代进程里
        if (serveMode) {
            TextLink(text = strings.servicesLoginManager, onClick = { onNavigate(WebTarget.Serve) }, chevron = true)
        }
        TextLink(text = strings.servicesConnectionCheck, onClick = { onNavigate(WebTarget.Probe) }, chevron = true)
    }
}

/** 可点目录里的一行：标题 + 副标题，整行点进那一屏（标题与分类都来自 `:core` 的服务目录）。 */
@Composable
private fun ServiceEntryRow(service: AppService, onNavigate: (WebTarget) -> Unit) {
    val cs = DzhzTheme.colors
    SolidCard(
        onClick = { onNavigate(WebTarget.App(service.route)) },
        modifier = Modifier.fillMaxWidth(),
        padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(service.title, color = cs.ink, fontSize = TextSizes.Small, fontWeight = FontWeight.Bold)
        Text(service.subtitle, color = cs.muted, fontSize = TextSizes.Note)
    }
}

/** 一屏顶部的缺口说明。 */
@Composable
internal fun WebGapNote(text: String) {
    val cs = DzhzTheme.colors
    SolidCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), padding = PaddingValues(10.dp)) {
        Text(text, color = cs.muted, fontSize = TextSizes.Note)
    }
}

/**
 * 这一屏只认 serve 契约的端点（docs/api-contract.md）；当前后端是 campus-api 形态（凭据托管在
 * 同源反代进程里），那些端点不存在。
 */
@Composable
internal fun WebServeOnlyScreen(title: String) {
    WebUnavailableScreen(title = title, why = WebStrings.current.serveOnlyWhy)
}

/** 日程页顶部那一行缺口说明：只有 campus-api 形态才缺东西（调停补课 / 考试 / 教材那几条端点只认 serve 契约）。 */
@Composable
internal fun WebScheduleGapNote(mode: ApiMode) {
    if (mode == ApiMode.SERVE) return
    WebGapNote(WebStrings.current.scheduleGapNote)
}
