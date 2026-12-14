package com.xjtu.toolbox.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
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
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 一张证明材料：去哪开（[route]）、干什么用、收不收费。 */
internal data class ProofItem(
    val title: String,
    val note: String,
    val cost: String,
    val route: AppRoute,
    /** dzpz 那套流程只有本科生有；研究生走学信网，入口等研究生同学确认后再补（#720）。 */
    val undergradOnly: Boolean = false,
)

internal data class ProofGroup(val title: String, val hint: String, val items: List<ProofItem>)

/**
 * 证明材料的清单。收费与免费额度的口径来自教务处指引（dzpz 在校生成绩单、在读证明等
 * 各免费 1 套，之后成绩单 ¥10/套、在读证明 ¥5/套）；学信网是外部站点，App 只放链接不代登录。
 */
internal val proofGroups = listOf(
    ProofGroup("学校开具", "电子凭证平台在线申请，带统一认证登录", listOf(
        ProofItem(
            "成绩单", "升学、求职、留学申请常用", "在校生免费 1 套，之后 ¥10/套", AppRoute.Transcript, undergradOnly = true,
        ),
        ProofItem(
            "在读证明（中文）", "办护照、签证、实习证明常用", "免费 1 套，之后 ¥5/套",
            AppRoute.Browser(EnrollmentCertificate.CHINESE.url), undergradOnly = true,
        ),
        ProofItem(
            "在读证明（中英文）", "出国交换、签证材料用", "免费 1 套，之后 ¥5/套",
            AppRoute.Browser(EnrollmentCertificate.BILINGUAL.url), undergradOnly = true,
        ),
        ProofItem(
            "学籍证明", "证明在读身份，在 dzpz 平台自助选择对应流程", "在校生免费 1 套",
            AppRoute.Browser("https://dzpz.xjtu.edu.cn/"), undergradOnly = true,
        ),
    )),
    ProofGroup("学信网", "教育部平台，需单独注册学信网账号，App 只放链接", listOf(
        ProofItem(
            "学籍在线验证报告", "考试报名、就业等场景验证学籍状态", "免费，在线申请实时生成",
            AppRoute.Browser("https://my.chsi.com.cn/archive/bab/xj/show.action"),
        ),
        ProofItem(
            "学历证书电子注册备案表", "毕业后验证学历信息", "免费，在线申请实时生成",
            AppRoute.Browser("https://my.chsi.com.cn/archive/rzbg/index.action"),
        ),
        ProofItem(
            "学信档案", "学籍、学历、学位一站式查询", "免费",
            AppRoute.Browser("https://my.chsi.com.cn/archive/index.jsp"),
        ),
    )),
    ProofGroup("其他", "校外机构的官方入口", listOf(
        ProofItem(
            "四六级电子成绩单", "历次四六级成绩报告，考研复试、求职用", "免费，成绩发布后可查询下载",
            AppRoute.Browser("https://cjcx.neea.edu.cn/"),
        ),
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
                    Text(
                        group.hint,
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
                                subtitle = "${item.note} · ${item.cost}",
                                onClick = { onNavigate(item.route) },
                                subtitleMaxLines = 2,
                            )
                        }
                    }
                }
            }
            item(key = "grad-note") {
                if (accountType == AccountType.POSTGRADUATE) {
                    Text(
                        "学校开具的在读证明、学籍证明目前只对本科生开放；研究生院入口待确认后补上（#720）",
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}
