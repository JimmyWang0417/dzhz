package com.xjtu.toolbox.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.account.ProfileMenuGroup
import com.xjtu.toolbox.account.ProfileMenuRow
import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.CouiSectionDivider
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.ReportScrollPosition
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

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

/** [external]：要另登校外账号的站点，行尾换成外链图标，不再用文字解释「App 只放链接」。 */
internal data class ProofGroup(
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
internal val proofGroups = listOf(
    ProofGroup("学校开具", null, listOf(
        ProofItem("成绩单", "官方签章，在线申请", AppRoute.Transcript, undergradOnly = true),
        ProofItem(
            "在读证明（中文）", "官方签章，在线申请",
            AppRoute.Browser(EnrollmentCertificate.CHINESE.url), undergradOnly = true,
        ),
        ProofItem(
            "在读证明（中英文）", "出国交换、签证用",
            AppRoute.Browser(EnrollmentCertificate.BILINGUAL.url), undergradOnly = true,
        ),
        ProofItem("学籍证明", "官方签章，在线申请", AppRoute.Browser("https://dzpz.xjtu.edu.cn/"), undergradOnly = true),
    )),
    ProofGroup("学信网", "需学信网账号", external = true, items = listOf(
        ProofItem("学籍在线验证报告", "免费，即时生成", AppRoute.Browser("https://my.chsi.com.cn/archive/bab/xj/show.action")),
        ProofItem("学历证书电子注册备案表", "毕业后可用，免费", AppRoute.Browser("https://my.chsi.com.cn/archive/rzbg/index.action")),
        ProofItem("学信档案", "学籍、学历、学位查询", AppRoute.Browser("https://my.chsi.com.cn/archive/index.jsp")),
    )),
    ProofGroup("其他", null, external = true, items = listOf(
        ProofItem("四六级电子成绩单", "免费，可下载历次成绩", AppRoute.Browser("https://cjcx.neea.edu.cn/")),
    )),
)

/**
 * 证明材料聚合页（#720）：同类材料按用途分组，替换原来散在「我的」页的在读证明入口。
 * 纯静态清单，不发请求；dzpz 项走 Browser（自带统一认证），学信网/四六级开外部链接。
 */
@Composable
fun CertificatesScreen(accountType: AccountType, onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    val scroll = rememberCouiTopAppBarScrollBehavior()
    val listState = rememberLazyListState()
    ReportScrollPosition(listState, scroll)
    PageScaffold(title = "证明材料", onBack = onBack, scrollBehavior = scroll) { page ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(16.dp, page.top + 12.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            proofGroups.forEach { group ->
                val items = group.items.filter { !it.undergradOnly || accountType == AccountType.UNDERGRADUATE }
                if (items.isEmpty()) return@forEach
                item(key = "${group.title}-hint") {
                    // 分组名就是标题；需要额外条件的（学信网要另注册账号）跟一个短词
                    Text(
                        listOfNotNull(group.title, group.hint).joinToString(" · "),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                item(key = "${group.title}-group") {
                    ProfileMenuGroup {
                        items.forEachIndexed { index, item ->
                            if (index > 0) CouiSectionDivider()
                            ProfileMenuRow(
                                Icons.Default.Description,
                                MiuixTheme.colorScheme.primary,
                                item.title,
                                subtitle = item.subtitle,
                                onClick = { onNavigate(item.route) },
                                trailingIcon = if (group.external) Icons.AutoMirrored.Filled.OpenInNew
                                else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            )
                        }
                    }
                }
            }
            item(key = "grad-note") {
                if (accountType == AccountType.POSTGRADUATE) {
                    Text(
                        "在读证明、学籍证明暂只支持本科生",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}
