package com.xjtu.toolbox.community

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.lists.PreferenceItem
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.community.l10n.CommunityStringsTable
import io.github.dzhz.ui.controls.TextLink

// GitHub 的公开分类接口不返回所属分区，按仓库网页端对照；名字和 slug 会改，按分类 ID 认。
enum class DiscussionSection(internal val categoryIds: List<String> = emptyList()) {
    CHAT(listOf("DIC_kwDORTKuMs4DGRrg")), // 校园闲聊
    ANNOUNCEMENTS(listOf("DIC_kwDORTKuMs4DL2Fk", ANNOUNCEMENT_CATEGORY_ID)), // 用户反馈、通知公告
    FEEDBACK(listOf("DIC_kwDORTKuMs4DGRrf", "DIC_kwDORTKuMs4DGBYQ")), // 功能建议、求助与反馈
    DEVELOPMENT(listOf("DIC_kwDORTKuMs4DMHmN", "DIC_kwDORTKuMs4DMKO_")), // 加入我们、开发讨论
    // 插件公告、插件开发与发布、插件请求
    PLUGINS(listOf("DIC_kwDORTKuMs4DMKQP", "DIC_kwDORTKuMs4DME9G", "DIC_kwDORTKuMs4DMKQO")),
    OTHER;

    val title: String get() = localizedTitle(CommunityStrings.current)
}

internal fun DiscussionSection.localizedTitle(strings: CommunityStringsTable): String = when (this) {
    DiscussionSection.CHAT -> strings.sectionChat
    DiscussionSection.ANNOUNCEMENTS -> strings.sectionAnnouncements
    DiscussionSection.FEEDBACK -> strings.sectionFeedback
    DiscussionSection.DEVELOPMENT -> strings.sectionDevelopment
    DiscussionSection.PLUGINS -> strings.sectionPlugins
    DiscussionSection.OTHER -> strings.sectionOther
}

/** 已知写死的分区列表（不含仅在出现未知分类时才显示的 OTHER），用于分类尚未加载时第一帧直接展示。 */
internal val DEFAULT_DISCUSSION_SECTIONS: List<DiscussionSection> =
    DiscussionSection.entries.filter { it != DiscussionSection.OTHER }

/** 按分类 ID 反查所属分区，用于列表分类标签的语义配色。 */
internal fun sectionForCategory(categoryId: String): DiscussionSection =
    DiscussionSection.entries.firstOrNull { categoryId in it.categoryIds } ?: DiscussionSection.OTHER

/** 各分区的低饱和语义色；未知分区返回 null，由调用方回退到主题主色。 */
internal fun categoryAccentColor(categoryId: String): Color? = when (sectionForCategory(categoryId)) {
    DiscussionSection.CHAT -> Color(0xFF0284C7)
    DiscussionSection.ANNOUNCEMENTS -> Color(0xFFD97706)
    DiscussionSection.FEEDBACK -> Color(0xFF7C3AED)
    DiscussionSection.DEVELOPMENT -> Color(0xFF4F46E5)
    DiscussionSection.PLUGINS -> Color(0xFF059669)
    DiscussionSection.OTHER -> null
}

internal fun discussionSections(categories: List<GithubDiscussionCategory>): Map<DiscussionSection, List<GithubDiscussionCategory>> {
    val byId = categories.associateBy { it.id }
    val knownIds = DiscussionSection.entries.flatMap { it.categoryIds }.toSet()
    return buildMap {
        for (section in DiscussionSection.entries) {
            val matches = if (section == DiscussionSection.OTHER) {
                byId.values.filter { it.id !in knownIds }
            } else {
                section.categoryIds.mapNotNull { byId[it] }
            }
            if (matches.isNotEmpty()) put(section, matches)
        }
    }
}

@Composable
internal fun DiscussionSectionSidebar(
    sections: Set<DiscussionSection>,
    selected: Set<DiscussionSection>,
    categoriesError: Boolean,
    onSelect: (Set<DiscussionSection>) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = CommunityStrings.current
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        DiscussionSectionRow(strings.allDiscussions, sectionIcon(null), selected.isEmpty(), toggle = false) { onSelect(emptySet()) }
        for (section in sections) {
            DiscussionSectionRow(section.localizedTitle(strings), sectionIcon(section), section in selected, toggle = true) { onSelect(selected.toggle(section)) }
        }
        if (categoriesError) {
            TextLink(
                text = strings.categoriesLoadFailedRetry,
                onClick = onRetry,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

private fun Set<DiscussionSection>.toggle(section: DiscussionSection) = if (section in this) this - section else this + section

private fun sectionIcon(section: DiscussionSection?): ImageVector = when (section) {
    null -> Icons.Outlined.Forum
    DiscussionSection.CHAT -> Icons.Outlined.ChatBubbleOutline
    DiscussionSection.ANNOUNCEMENTS -> Icons.Outlined.Campaign
    DiscussionSection.FEEDBACK -> Icons.Outlined.Lightbulb
    DiscussionSection.DEVELOPMENT -> Icons.Outlined.Code
    DiscussionSection.PLUGINS -> Icons.Outlined.Extension
    DiscussionSection.OTHER -> Icons.Outlined.MoreHoriz
}

@Composable
private fun DiscussionSectionRow(title: String, icon: ImageVector, selected: Boolean, toggle: Boolean, onClick: () -> Unit) {
    val colors = DzhzTheme.colors
    PreferenceItem(
        title,
        // 「全部讨论」是单选一页，下面几个分区能同时勾几个：角色和选没选中照实念
        Modifier.clip(ContinuousRoundedShape(Corners.Block)).semantics {
            if (toggle) { role = Role.Checkbox; toggleableState = ToggleableState(selected) } else { role = Role.Tab; this.selected = selected }
        },
        icon = {
            Icon(icon, null, Modifier.size(20.dp), tint = if (selected) colors.accent else colors.muted)
            Spacer(Modifier.width(12.dp))
        },
        onClick = onClick, selected = selected,
    )
}