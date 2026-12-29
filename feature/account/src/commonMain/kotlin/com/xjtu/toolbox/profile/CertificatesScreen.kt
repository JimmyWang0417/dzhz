package com.xjtu.toolbox.profile

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.account.ProfileMenuRow
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.account.l10n.AccountStringsTable
import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

/**
 * 一张证明材料：去哪开（[route]），一行说明（[subtitle]）。
 * 说明只写用户点之前想知道的那一件事，多半是收不收费；标题看不出用途时才补几个字。
 */
internal data class ProofItem(
    val title: String,
    val subtitle: String?,
    val route: AppRoute,
    /** dzpz 那套流程只有本科生有；研究生走学信网，入口等研究生同学确认后再补（#720）。 */
    val undergradOnly: Boolean = false,
)

/** [external] 标记要另登校外账号的公开站点。 */
internal data class ProofGroup(
    val id: String,
    val title: String,
    val hint: String?,
    val items: List<ProofItem>,
    val external: Boolean = false,
)

/**
 * 证明材料的清单。学校开具的几样不写份数和价格：公开渠道查不到免费额度的口径
 * （教务处手册只写了「每一类资料当日仅允许申请一次」），写错了比不写更误导，以平台页面为准。
 * 学信网、四六级是外部站点，App 只放链接不代登录。
 */
internal val proofGroups: List<ProofGroup>
    get() = proofGroups(AccountStrings.current)

internal fun proofGroups(strings: AccountStringsTable): List<ProofGroup> = listOf(
    ProofGroup("school", strings.certificatesGroupSchool, null, listOf(
        ProofItem(strings.certificatesItemTranscriptTitle, strings.certificatesItemOfficialOnlineSubtitle, AppRoute.Transcript, undergradOnly = true),
        ProofItem(
            strings.certificatesItemEnrollmentZhTitle, strings.certificatesItemOfficialOnlineSubtitle,
            AppRoute.Browser(EnrollmentCertificate.CHINESE.url), undergradOnly = true,
        ),
        ProofItem(
            strings.certificatesItemEnrollmentBilingualTitle, strings.certificatesItemEnrollmentBilingualSubtitle,
            AppRoute.Browser(EnrollmentCertificate.BILINGUAL.url), undergradOnly = true,
        ),
        ProofItem(strings.certificatesItemStatusTitle, strings.certificatesItemOfficialOnlineSubtitle, AppRoute.Browser(EnrollmentCertificate.HOME), undergradOnly = true),
    )),
    ProofGroup("chsi", strings.certificatesGroupChsi, strings.certificatesGroupChsiHint, external = true, items = listOf(
        ProofItem(strings.certificatesItemChsiRecordTitle, strings.certificatesItemChsiRecordSubtitle, AppRoute.Browser("https://my.chsi.com.cn/archive/bab/xj/show.action")),
        ProofItem(strings.certificatesItemChsiDiplomaTitle, strings.certificatesItemChsiDiplomaSubtitle, AppRoute.Browser("https://my.chsi.com.cn/archive/rzbg/index.action")),
        ProofItem(strings.certificatesItemChsiArchiveTitle, strings.certificatesItemChsiArchiveSubtitle, AppRoute.Browser("https://my.chsi.com.cn/archive/index.jsp")),
    )),
    ProofGroup("other", strings.certificatesGroupOther, null, external = true, items = listOf(
        ProofItem(strings.certificatesItemCetTitle, strings.certificatesItemCetSubtitle, AppRoute.Browser("https://cjcx.neea.edu.cn/")),
    )),
)

/** 只匹配学校清单内的完整浏览器路由，包括工作流参数。 */
fun isSchoolCertificateLink(route: AppRoute.Browser): Boolean =
    proofGroups.any { group -> !group.external && group.items.any { it.route == route } }

/** 只返回清单本身的公开入口，网页当前地址和跳转参数都不会交给系统。 */
fun publicCertificateUrl(route: AppRoute): String? {
    if (route !is AppRoute.Browser || route.then.isNotEmpty()) return null
    for (group in proofGroups) {
        if (!group.external) continue
        for (item in group.items) {
            val entry = item.route as? AppRoute.Browser ?: continue
            if (entry == route && entry.url.startsWith("https://") && '?' !in entry.url && '#' !in entry.url) {
                return entry.url
            }
        }
    }
    return null
}

/** 只有清单原始入口可授权同源另存。跳转后的链接不能自行申请授权。 */
fun publicCertificateDownloadOrigin(entry: String): String? =
    publicCertificateUrl(AppRoute.Browser(entry))?.let { "https://" + it.removePrefix("https://").substringBefore('/') }

/**
 * 证明材料聚合页（#720）：同类材料按用途分组，替换原来散在「我的」页的在读证明入口。
 * 纯静态清单，不发请求；dzpz 项走 Browser（自带统一认证），学信网/四六级开外部链接。
 */
@Composable
fun CertificatesScreen(
    accountType: AccountType,
    onBack: () -> Unit,
    onOpenExternal: ((String) -> Unit)? = null,
    onNavigate: (AppRoute) -> Unit,
) {
    val strings = AccountStrings.current
    val visible = LocalPageVisible.current
    val scroll = rememberGlassTopAppBarScrollBehavior()
    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scroll)
    PageScaffold(title = strings.certificatesTitle, onBack = onBack, scrollBehavior = scroll) { page ->
        PageList(
            state = listState,
            contentPadding = PaddingValues(16.dp, page.top + 12.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            proofGroups(strings).forEach { group ->
                val items = group.items.filter { !it.undergradOnly || accountType == AccountType.UNDERGRADUATE }
                if (items.isEmpty()) return@forEach
                item(key = "${group.id}-hint") {
                    // 分组名就是标题；需要额外条件的（学信网要另注册账号）跟一个短词
                    Text(
                        listOfNotNull(group.title, group.hint).joinToString(" · "),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
                item(key = "${group.id}-group") {
                    ProfileMenuGroup {
                        items.forEachIndexed { index, item ->
                            if (index > 0) SectionDivider()
                            ProfileMenuRow(
                                Icons.Default.Description,
                                DzhzTheme.colors.accent,
                                item.title,
                                subtitle = item.subtitle,
                                onClick = { onNavigate(item.route) },
                                trailingIcon = if (group.external) Icons.AutoMirrored.Filled.OpenInNew else null,
                            )
                            if (onOpenExternal != null) publicCertificateUrl(item.route)?.let { url ->
                                TextLink(
                                    text = strings.certificatesOpenInBrowser,
                                    modifier = Modifier.align(Alignment.End).padding(end = 8.dp),
                                    onClick = { if (visible.value) onOpenExternal(url) },
                                )
                            }
                        }
                    }
                }
            }
            item(key = "grad-note") {
                if (accountType == AccountType.POSTGRADUATE) {
                    Text(
                        strings.certificatesPostgradNote,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
            }
        }
    }
}
