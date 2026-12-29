package com.xjtu.toolbox.community

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.glass.GlassMenuScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.community.l10n.CommunityStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.overlay.RoundDialog

internal fun closeReasons(strings: CommunityStringsTable): List<Pair<String, String>> = listOf(
    "RESOLVED" to strings.closeReasonResolved,
    "OUTDATED" to strings.closeReasonOutdated,
    "DUPLICATE" to strings.closeReasonDuplicate,
)

internal fun minimizeReasons(strings: CommunityStringsTable): List<Pair<String, String>> = listOf(
    "SPAM" to strings.minimizeReasonSpam,
    "ABUSE" to strings.minimizeReasonAbuse,
    "OFF_TOPIC" to strings.minimizeReasonOffTopic,
    "OUTDATED" to strings.minimizeReasonOutdated,
    "DUPLICATE" to strings.minimizeReasonDuplicate,
    "RESOLVED" to strings.minimizeReasonResolved,
    "LOW_QUALITY" to strings.minimizeReasonLowQuality,
)

/** 关闭原因（DiscussionCloseReason）。 */
val CLOSE_REASONS: List<Pair<String, String>> get() = closeReasons(CommunityStrings.current)

/** 折叠原因（ReportedContentClassifiers）。 */
val MINIMIZE_REASONS: List<Pair<String, String>> get() = minimizeReasons(CommunityStrings.current)

internal fun closeReasonLabel(reason: String, strings: CommunityStringsTable): String =
    closeReasons(strings).firstOrNull { it.first == reason }?.second ?: strings.closeReasonDefault

fun closeReasonLabel(reason: String): String = closeReasonLabel(reason, CommunityStrings.current)

internal fun minimizeReasonLabel(reason: String, strings: CommunityStringsTable): String =
    minimizeReasons(strings).firstOrNull { it.first == reason.uppercase().replace('-', '_') }?.second ?: strings.minimizeReasonDefault

/** GitHub 返回的折叠原因是小写加连字符（off-topic），这里统一成枚举名再查。 */
fun minimizeReasonLabel(reason: String): String = minimizeReasonLabel(reason, CommunityStrings.current)

/**
 * 引用某条回复，写成标准 Markdown 引用块，GitHub 网页和别的客户端上一样显示：
 * 取它自己的前 [maxLines] 行（跳过它引别人的部分和代码块，免得越套越深、围栏被截断），
 * 引用后空一行，@ 原作者写在引用外，保证对方收到通知。
 */
fun quoteMarkdown(comment: GithubDiscussionComment, maxLines: Int = 4): String {
    var fenced = false
    val own = comment.body.lines().map(String::trim).filter { line ->
        if (line.startsWith("```") || line.startsWith("~~~")) { fenced = !fenced; false }
        else !fenced && line.isNotEmpty() && !line.startsWith(">")
    }
    val quoted = (own.take(maxLines) + listOfNotNull("…".takeIf { own.size > maxLines })).joinToString("\n") { "> $it" }
    val mention = comment.author?.let { "@$it " }.orEmpty()
    return if (quoted.isEmpty()) mention else "$quoted\n\n$mention"
}

/** 菜单项；[danger] 用红字。给了 [options]（值 to 文案）就展开成二级菜单，选中后调 [onPick]。 */
data class MenuAction(
    val label: String,
    val danger: Boolean = false,
    val options: List<Pair<String, String>> = emptyList(),
    val onPick: (String) -> Unit = {},
    val onClick: () -> Unit = {},
)

/** 「…」按钮 + 弹出菜单；没有可用项时不显示。 */
@Composable
fun MoreMenu(actions: List<MenuAction>) {
    if (actions.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        AppIconButton({ open = true }) { Icon(Icons.Outlined.MoreHoriz, contentDescription = CommonStrings.current.more) }
        AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            menuActions(actions)
        }
    }
}

/** 把 [actions] 列进菜单；带 [MenuAction.options] 的展开成二级菜单。 */
internal fun GlassMenuScope.menuActions(actions: List<MenuAction>) = actions.forEach { action ->
    if (action.options.isEmpty()) option(action.label, danger = action.danger, onClick = action.onClick)
    else submenu(action.label) { action.options.forEach { (value, label) -> option(label) { action.onPick(value) } } }
}

/** 主帖的赞长按弹出的全部表情。 */
@Composable
fun ReactionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    reactions: List<GithubReaction>,
    canReact: Boolean,
    onReact: (String) -> Unit,
) {
    AppDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        val all = REACTION_EMOJI.entries.toList()
        emojis(all.map { it.value }, { reactions.mine(all[it].key) }, enabled = canReact) { onReact(all[it].key) }
    }
}

/** 二次确认。 */
@Composable
fun ConfirmDialog(
    title: String,
    summary: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    /** 删除、卸载这类做了回不去的操作：确认键换成红底白字。 */
    danger: Boolean = false,
) {
    RoundDialog(show = true, title = title, summary = summary, onDismissRequest = onDismiss) {
        DialogButtons(confirm, onConfirm, cancel = CommonStrings.current.cancel, onCancel = onDismiss, danger = danger)
    }
}

/** 被折叠的回复：只露一行原因，点开再看。 */
@Composable
fun MinimizedNotice(reason: String, onExpand: () -> Unit) {
    val strings = CommunityStrings.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            strings.minimizedNotice(minimizeReasonLabel(reason, strings)),
            style = DzhzTheme.type.small,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.weight(1f),
        )
        TextLink(strings.showAction, onExpand)
    }
}
