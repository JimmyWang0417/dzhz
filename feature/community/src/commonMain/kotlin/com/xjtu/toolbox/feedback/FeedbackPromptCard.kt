package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.community.l10n.CommunityStrings

import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.ui.Alignment
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.overlay.RoundSheet

/**
 * 主动询问：冷启动后问一次「最近用着怎么样」。
 *
 * 用 BottomSheet 而不是首页横幅——横幅占 Hero 位置、关了也还在信息流里晃；
 * Sheet 滑掉就结束。节流规则仍在 [FeedbackStore.shouldPrompt]：每版本至多一次、
 * 两次至少隔两周、且用户真的用过一阵子。答了或划走都记账，不会再追问。
 *
 * 延迟弹出，给启动公告 / 更新框先走，避免两层叠在一起。
 */
@Composable
fun FeedbackPromptSheet(
    source: FeedbackSource,
    /** 当前版本号：`BuildConfig.VERSION_CODE`（`:app` 在调用点传）。 */
    versionCode: Int,
    /** 当前版本名：`BuildConfig.VERSION_NAME`（`:app` 在调用点传），只用于弹窗标题。 */
    versionName: String,
) {
    val scope = rememberCoroutineScope()
    val strings = CommunityStrings.current

    var show by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val used = usageCount()
        if (!FeedbackStore.shouldPrompt(versionCode, used, source.isConfigured)) return@LaunchedEffect
        delay(2200)
        armed = true
        show = true
    }
    if (!armed) return

    var note by remember { mutableStateOf("") }
    var sent by remember { mutableStateOf(false) }
    /** 点了「有问题」但没写内容：光一个「有问题」排查不了，先请他写一句 */
    var needDetail by remember { mutableStateOf(false) }
    var privacyNotice by remember { mutableStateOf<String?>(null) }
    var beforeScrub by remember { mutableStateOf("") }
    var unguarded by remember { mutableStateOf<String?>(null) }

    /** 备注里有个人信息就先打码、停下说明，再点一次才发；恢复原文后这段原样内容不再检查。 */
    fun scrubbed(): String? {
        val raw = note.trim()
        if (raw == unguarded) return raw
        val r = PrivacyGuard.scrub(raw, source.privateTerms())
        if (r.found.isEmpty()) return r.text
        beforeScrub = raw
        note = r.text
        privacyNotice = PrivacyGuard.notice(r.found)
        return null
    }

    fun close() {
        FeedbackStore.markPrompted(versionCode)
        show = false
    }

    fun send(rating: String, text: String) {
        // 失败就静默丢弃：这是我们主动打扰用户换来的一句话，不值得再弹一个错误提示
        val ticket = FeedbackStore.newTicket()
        // 版本评价不算工单：后台只确认已读、必要时转 Issue，不回复，所以不记进「我提过的」
        scope.launch {
            runCatching {
                source.submit(
                    ticket = ticket,
                    category = "${FeedbackStore.VERSION_RATING} · $rating",
                    content = text.ifBlank { "（未填写）" }, // l10n-ignore
                    contact = "",
                    anonId = FeedbackStore.anonId(),
                )
            }
        }
        FeedbackStore.markPrompted(versionCode)
        sent = true
    }

    BackHandler(enabled = show) { close() }
    RoundSheet(
        halfFirst = false,
        show = show,
        title = strings.promptVersionTitle(versionName),
        onDismissRequest = { close() }
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 8.dp)
        ) {
            if (sent) {
                LaunchedEffect(Unit) { showBriefMessage(strings.promptReceivedToast); show = false }
                return@Column
            }

            // 备注框和评价按钮一开始就都在，点评价按钮带上当前备注一并提交
            Text(
                strings.feedbackPublicWarning,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
            )
            Spacer(Modifier.height(16.dp))
            TextField(
                value = note,
                onValueChange = { note = it; needDetail = false; privacyNotice = null },
                label = if (needDetail) strings.promptNeedDetailLabel else strings.promptNoteOptionalLabel,
                singleLine = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp),
            )
            val warn = privacyNotice
                ?: if (needDetail) strings.promptNeedDetailError else null
            if (warn != null) {
                Text(
                    warn,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.danger,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            if (privacyNotice != null) {
                TextLink(
                    text = strings.restoreOriginal,
                    onClick = { note = beforeScrub; unguarded = beforeScrub; privacyNotice = null },
                    modifier = Modifier.padding(top = 6.dp).align(Alignment.End),
                    contentPadding = TextLinkDefaults.TouchPadding,
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton(
                    text = strings.promptHasIssue,
                    onClick = {
                        if (note.isBlank()) needDetail = true else scrubbed()?.let { send("有问题", it) } // l10n-ignore
                    },
                    modifier = Modifier.weight(1f),
                )
                PillButton(
                    text = strings.promptWorksWell,
                    onClick = { scrubbed()?.let { send("好用", it) } }, // l10n-ignore
                    primary = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
/** 「这人到底用了多少」的估算：逐键读 `home_usage` 那份存储（旧键是早年的计数，路由 id 是现在记的）。 */
private fun usageCount(): Int {
    val store = keyValueStore("home_usage")
    return (TRACKED_KEYS + TRACKED_ROUTES).distinct().sumOf { store.getInt(it, 0) }
}

private val TRACKED_ROUTES = listOf(
    AppRoute.JwappScore, AppRoute.CampusCard, AppRoute.Library, AppRoute.EmptyRoom,
    AppRoute.Lms(), AppRoute.Attendance, AppRoute.Agent, AppRoute.Schedule,
).map { it.id }

// 只是用来估算"这人用了多少"，不需要跟服务列表严格同步
private val TRACKED_KEYS = listOf(
    "schedule", "score", "card", "library", "emptyroom",
    "lms", "attendance", "jiaocai1", "agent",
)
