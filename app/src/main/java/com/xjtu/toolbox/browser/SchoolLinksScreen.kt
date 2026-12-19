package com.xjtu.toolbox.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.adaptive.AdaptiveTwoColumns
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 「学校链接」（#1056）独立功能页：不是设置页里的一行。
 *
 * 顶部一个输入框：粘贴或输入学校链接直接交给内置浏览器打开（辅助入口）；
 * 其余篇幅是说明：默认打开是什么、当前系统授权状态、怎么去系统设置开启、域名被其他应用占用怎么办、
 * 各厂商入口与叫法的差异。不做首启强引导——用户自己打开这一页才会看到这些。
 *
 * @param onOpen 把校验通过的学校网址交给导航层（会以 `Browser(url, external = true)` 打开）
 * @param stateReader 读系统授权状态；默认问 `DomainVerificationManager`，单测可注入
 * @param settingsOpener 跳系统设置；默认走 [openAppLinksSettings] 的回退链，单测可注入
 */
@Composable
fun SchoolLinksScreen(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    stateReader: (android.content.Context) -> SchoolLinksSummary = ::readSchoolLinksSummary,
    settingsOpener: (android.content.Context) -> Boolean = { openAppLinksSettings(it) },
) {
    val context = LocalContext.current
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    // 系统授权状态只能问 DomainVerificationManager：首次组合读一次，从系统设置返回（ON_RESUME）再读一次
    var summary by remember { mutableStateOf(stateReader(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        summary = stateReader(context)
    }

    fun submit() {
        when (val parsed = parseSchoolLinkInput(input)) {
            is SchoolLinkInput.Invalid -> error = parsed.message
            is SchoolLinkInput.Open -> {
                error = null
                // 从粘贴入口打开时顺带确认一次授权状态：没开启就给一句轻提示告诉用户去哪儿开，不拦着打开
                val fresh = stateReader(context)
                summary = fresh
                if (fresh.status != SchoolLinksStatus.ACTIVE) {
                    showBriefMessage("已用内置浏览器打开。想让学校链接以后默认进这里：在本页点「去系统设置开启」")
                }
                onOpen(parsed.url)
            }
        }
    }

    PageScaffold(
        title = "学校链接",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        val scroll = rememberReportedScrollState(scrollBehavior)
        Column(
            Modifier
                .fillMaxSize()
                .overScrollVertical()
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(page.top + 8.dp))
            // 宽屏两栏：左边是输入框和当前授权状态，右边放说明与厂商差异；窄屏按这个顺序竖着排
            AdaptiveTwoColumns(
                verticalSpacing = 12.dp,
                firstWeight = 1f,
                secondWeight = 1f,
                first = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OpenLinkCard(
                            input = input,
                            onInputChange = {
                                input = it
                                error = null
                            },
                            error = error,
                            onClear = {
                                input = ""
                                error = null
                            },
                            onSubmit = { submit() },
                        )
                        StatusCard(
                            summary = summary,
                            onOpenSettings = { settingsOpener(context) },
                        )
                    }
                },
                second = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        WhatItDoesCard()
                        HowToEnableCard()
                        VendorDifferencesCard()
                    }
                },
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 顶部输入框：粘贴 / 输入学校链接，直接打开。 */
@Composable
private fun OpenLinkCard(
    input: String,
    onInputChange: (String) -> Unit,
    error: String?,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Language,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "粘贴链接，直接打开",
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "粘贴或输入 xjtu.edu.cn 的网址，直接交给内置浏览器打开，带着统一认证登录态。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.height(12.dp))
            TextField(
                value = input,
                onValueChange = onInputChange,
                label = "学校链接（如 jwxt.xjtu.edu.cn）",
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onSubmit() }),
                trailingIcon = if (input.isNotEmpty()) {
                    {
                        IconButton(onClick = onClear, modifier = Modifier.padding(end = 8.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "清空输入")
                        }
                    }
                } else null,
            )
            if (error != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    error,
                    color = MiuixTheme.colorScheme.error,
                    style = MiuixTheme.textStyles.footnote1,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onSubmit,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("打开链接", color = MiuixTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** 当前系统授权状态 + 去系统设置 + 域名被占用时的明确指引。 */
@Composable
private fun StatusCard(
    summary: SchoolLinksSummary,
    onOpenSettings: () -> Unit,
) {
    val copy = schoolLinksCopy(summary)
    val active = summary.status == SchoolLinksStatus.ACTIVE
    val tone = if (active) SemanticColors.current.success else SemanticColors.current.warning
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (active) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = tone.foreground,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "当前状态",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                copy.title,
                style = MiuixTheme.textStyles.subtitle,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                copy.detail,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            if (summary.showOccupiedHint) {
                Spacer(Modifier.height(12.dp))
                // 不能只显示一个灰掉的开关：把「可能被别的应用占用、先去关掉它」说清楚
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(tone.container)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        SCHOOL_LINKS_OCCUPIED_TITLE,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.SemiBold,
                        color = tone.foreground,
                    )
                    Text(
                        SCHOOL_LINKS_OCCUPIED_HINT + "。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = tone.foreground,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(copy.actionLabel, color = MiuixTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** 说明一：开启后是什么、对哪些网址生效、没开启时怎样。 */
@Composable
private fun WhatItDoesCard() {
    SectionCard(icon = Icons.Default.Info, title = "开启后会怎样") {
        TipLine("点学校链接时，系统直接交给岱宗盒子的内置浏览器打开，不用先选浏览器；已经登录过的校内服务带着统一认证登录态，不用再输一次密码。")
        TipLine("只对 xjtu.edu.cn 和它的子域名（如 jwxt、ywtb、library）的 https 链接生效；其它网站、http 链接照旧由原来的应用打开。")
        TipLine("没开启时，学校链接照常走系统浏览器。盒子不会拦截，也不会弹窗——只有你亲手批准过，系统才会把链接交给盒子。")
        TipLine("学校网站没有提供自动验证文件，所以不能自动开启，只能由你在系统设置里手动批准。")
    }
}

/** 说明二：开启步骤。 */
@Composable
private fun HowToEnableCard() {
    SectionCard(icon = Icons.Default.Language, title = "怎么开启") {
        StepLine("1", "点上面状态卡里的按钮，会跳到系统里本应用的链接设置。")
        StepLine("2", "打开「允许岱宗盒子打开支持的链接」这个总开关（不同系统叫法不同，有的叫「默认打开」）。只打开它还不够：学校域名不会因此自动交给岱宗盒子。")
        StepLine("3", "在同一个页面（或点里面的「添加链接」）把 xjtu.edu.cn 和 *.xjtu.edu.cn 都加进来、并选中岱宗盒子。没有自动验证的链接，要在这里逐条手动批准。")
        StepLine("4", "返回本页，状态会自动刷新。两个域名都批准后才会显示「已设为默认打开方式」；只批准了一部分会显示已部分开启，一条都没批准仍是「还没设为默认打开」。")
        Spacer(Modifier.height(2.dp))
        Text(
            "在系统设置里找不到入口时：设置 → 应用 → 岱宗盒子 → 默认打开（或「打开支持的链接」）。",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** 说明三：各厂商入口、叫法与限制不同，引导不假设每台手机都能看到域名开关。 */
@Composable
private fun VendorDifferencesCard() {
    SectionCard(icon = Icons.Default.Info, title = "不同手机，入口和叫法不一样") {
        Text(
            "下面只是常见位置，具体名称和层级因系统版本而异；不一定每台手机都能看到 xjtu.edu.cn 的单独开关。",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        VendorRow(
            "三星（One UI）",
            "部分 Android 12 机型上系统的「默认打开」页会闪退，所以本应用在这里改跳到「按域名管理链接」：在列表里找到 xjtu.edu.cn，选中岱宗盒子。",
        )
        VendorRow(
            "小米 / 红米",
            "应用信息 → 默认打开 → 打开支持的链接。HyperOS / MIUI 有的版本把入口放在「应用管理 → 默认应用」里。",
        )
        VendorRow(
            "华为",
            "应用信息 → 默认打开 → 打开支持的链接；部分 HarmonyOS / EMUI 版本要先在「应用启动管理」里允许关联启动，或只在「默认应用」里给总开关。",
        )
        VendorRow(
            "OPPO / 一加 / realme",
            "应用信息 → 默认打开 → 打开支持的链接；有的 ColorOS 版本只在「默认应用」里给总开关。",
        )
        VendorRow(
            "vivo / iQOO",
            "应用信息 → 默认打开 → 打开支持的链接；部分 OriginOS 版本叫「关联启动」，或只提供总开关。",
        )
        Text(
            "如果只有总开关、没有单个域名的列表，打开它即可；但多数系统还要求你在列表里逐条把 xjtu.edu.cn 和 *.xjtu.edu.cn 添加（或选中）给岱宗盒子，" +
                "只开总开关不会生效。如果本应用的开关是灰的、打不开，或列表里找不到岱宗盒子，多半是学校域名被其他应用占用了：" +
                SCHOOL_LINKS_OCCUPIED_HINT + "。",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SectionCard(
    icon: ImageVector,
    title: String,
    tint: Color = MiuixTheme.colorScheme.primary,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth(), cornerRadius = 14.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            content()
        }
    }
}

@Composable
private fun TipLine(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "·",
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.primary,
        )
        Text(
            text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun StepLine(index: String, text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            index,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.primary,
        )
        Text(
            text,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun VendorRow(name: String, detail: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            name,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Text(
            detail,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
