package com.xjtu.toolbox.home

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.IconTile
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.feedback.EmptyState
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.components.SearchFromTop
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.ui.theme.serviceColor
import io.github.dzhz.ui.effect.PrivateContent

/** 顶栏和搜索展开状态由宿主管理。两端共用同一份目录、快捷词、匹配和结果列表。 */
@Composable
fun ServiceSearchContent(
    query: String,
    onQueryChange: (String) -> Unit,
    onRoute: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
    /** 结果从顶栏下面开始排，滚动时能滑到顶栏的模糊下面。 */
    topPadding: Dp = 0.dp,
    /** 非空时只展示当前宿主能打开的入口。 */
    openable: Set<String>? = null,
    accountType: AccountType? = null,
    /** 首页手上的数据：问余额、第几周、下节课、下场考试时直接答。 */
    home: HomeHost? = null,
    /** 各功能自己的目录，排在功能后面。传同一个对象，不要每次重组都新建。 */
    directories: List<SearchDirectory> = emptyList(),
    extraServices: List<AppService> = emptyList(),
    onAskAgent: ((String) -> Unit)? = null,
    onOpenUrl: (String) -> Unit = { onRoute(AppRoute.Browser(it)) },
    /** 由宿主将原始网址转换成 WebVPN 网址。未提供时隐藏这一项。 */
    onOpenWithWebVpn: ((String) -> Unit)? = null,
) {
    val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
    val results = remember(query, accountType, extraServices, openable, agentEnabled, AppLocale.current) {
        val routes = if (agentEnabled) openable else
            (openable ?: (AppServices.all + extraServices).mapTo(mutableSetOf()) { it.route.id }) - AppRoute.Agent.id
        GlobalSearchIndex.search(query, accountType, extraServices, routes)
    }
    val chips = remember(openable, AppLocale.current) { GlobalSearchIndex.quickChips(openable) }
    val now = rememberCampusNow()
    val answers = home?.let { searchAnswers(query, it, now) }.orEmpty().filter { openable == null || it.route.id in openable }
    val found by produceState<List<DirectoryGroup>?>(null, query, directories, AppLocale.current) {
        val subject = SearchWords.subjectOf(query)
        value = if (query.isBlank()) null else if (subject.isEmpty()) emptyList() else directories.mapNotNull { directory ->
            directory.find(subject).takeIf { it.isNotEmpty() }?.let { DirectoryGroup(directory, it) }
        }
    }
    val askAgent = onAskAgent.takeIf { agentEnabled && (openable == null || AppRoute.Agent.id in openable) }
    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        AnimatedContent(
            targetState = query.isBlank(),
            transitionSpec = {
                (fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 12 })
                    .togetherWith(fadeOut(tween(120)))
            },
            label = "searchBody",
            modifier = Modifier.fillMaxSize(),
        ) { blank ->
            if (blank) {
                SearchEmptyHints(
                    chips = chips,
                    onChip = onQueryChange,
                    onAskAgent = askAgent,
                    topPadding = topPadding,
                )
            } else {
                SearchResultList(
                    query = query,
                    answers = answers,
                    results = results,
                    found = found,
                    onNavigate = onRoute,
                    onOpenLink = { home?.onOpenLink(it) },
                    onAskAgent = askAgent,
                    onOpenUrl = onOpenUrl,
                    onOpenWithWebVpn = onOpenWithWebVpn,
                    topPadding = topPadding,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchEmptyHints(
    chips: List<String>,
    onChip: (String) -> Unit,
    onAskAgent: ((String) -> Unit)?,
    topPadding: Dp,
) {
    val strings = HomeStrings.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = topPadding + 20.dp)) {
        if (chips.isNotEmpty()) {
            SectionLabel(strings.searchSectionQuickAccess)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chips.forEach { chip ->
                    PillButton(chip, { onChip(chip) }, small = true)
                }
            }
        }
        if (onAskAgent != null) {
            if (chips.isNotEmpty()) Spacer(Modifier.height(24.dp))
            SectionLabel(strings.searchAgentTitle)
            ResultGroup {
                SearchResultRow(SearchIcon.Agent, strings.searchQuickQuestionCourses, "", onClick = { onAskAgent(strings.searchAgentCoursesPrompt) })
                SearchResultRow(SearchIcon.Agent, strings.searchAgentEmptyRoomPrompt, "", onClick = { onAskAgent(strings.searchAgentEmptyRoomPrompt) })
            }
        } else if (chips.isEmpty()) {
            EmptyState(strings.searchEmptyHint)
        }
    }
}

@Composable
private fun SearchResultList(
    query: String,
    answers: List<SearchAnswer>,
    results: List<SearchEntry>,
    /** null 是还在查，先不说「没有匹配」。 */
    found: List<DirectoryGroup>?,
    onNavigate: (AppRoute) -> Unit,
    onOpenLink: (String) -> Unit,
    onAskAgent: ((String) -> Unit)?,
    onOpenUrl: (String) -> Unit,
    onOpenWithWebVpn: ((String) -> Unit)?,
    topPadding: Dp,
) {
    val strings = HomeStrings.current
    val url = remember(query) { searchUrlOf(query) }
    val screens = results.filterIsInstance<SearchEntry.Screen>()
    val prompts = results.filterIsInstance<SearchEntry.AgentPrompt>()
    // 要点进去才查得到的，只在手上什么都没找到时出
    val known = found?.filter { group -> group.hits.none { it.lastResort } }
    val groups = known?.ifEmpty { if (screens.isEmpty() && answers.isEmpty() && url == null) found else known }

    // 末尾让出小白条和键盘，最后一条结果能滚到它们上面
    val bottomInset = WindowInsets.navigationBars.union(WindowInsets.ime).asPaddingValues().calculateBottomPadding()
    val listState = rememberLazyListState()
    SearchFromTop(listState, query, Triple(answers, results, found))
    LazyColumn(state = listState, contentPadding = PaddingValues(top = topPadding + 16.dp, bottom = 12.dp + bottomInset)) {
        if (answers.isNotEmpty()) {
            item(key = "answers") {
                ResultGroup { answers.forEach { answer -> AnswerRow(answer) { onNavigate(answer.route) } } }
                Spacer(Modifier.height(SEARCH_GROUP_GAP))
            }
        }
        if (url != null) {
            item(key = "url") {
                SectionLabel(strings.searchSectionUrl)
                ResultGroup {
                    SearchResultRow(SearchIcon.Link, strings.searchUrlOpenDirect, url, onClick = { onOpenUrl(url) })
                    if (onOpenWithWebVpn != null) {
                        SearchResultRow(SearchIcon.Link, strings.searchUrlOpenWebvpn, strings.searchUrlOpenWebvpnDesc, onClick = { onOpenWithWebVpn(url) })
                    }
                }
                Spacer(Modifier.height(SEARCH_GROUP_GAP))
            }
        }
        if (screens.isNotEmpty()) {
            item(key = "screens") {
                SectionLabel(strings.searchSectionFeatures)
                ResultGroup {
                    screens.forEach { entry ->
                        SearchResultRow(SearchIcon.Route(entry.route), entry.title, entry.subtitle, onClick = { onNavigate(entry.route) })
                    }
                }
                Spacer(Modifier.height(SEARCH_GROUP_GAP))
            }
        }
        for (group in groups.orEmpty()) item(key = "directory_${group.directory.owner.id}") {
            SectionLabel(group.directory.title)
            ResultGroup {
                group.hits.forEach { hit ->
                    SearchResultRow(
                        SearchIcon.Route(group.directory.owner), hit.title, hit.note,
                        // 同名的楼靠校区区分，说明也要念
                        spoken = listOf(hit.title, hit.note).filter { it.isNotEmpty() }.joinToString(", "),
                        onClickLabel = strings.searchA11yCall.takeIf { hit.route == null },
                    ) { hit.route?.let(onNavigate) ?: hit.link?.let(onOpenLink) }
                }
            }
            Spacer(Modifier.height(SEARCH_GROUP_GAP))
        }
        if (onAskAgent != null) {
            item(key = "agent") {
                SectionLabel(strings.searchAgentTitle)
                ResultGroup {
                    prompts.forEach { entry ->
                        SearchResultRow(SearchIcon.Agent, entry.prompt, "", onClick = { onAskAgent(entry.prompt) })
                    }
                    SearchResultRow(SearchIcon.Agent, query, strings.searchAskWithQuery, onClick = { onAskAgent(query) })
                }
            }
        } else if (url == null && screens.isEmpty() && answers.isEmpty() && groups?.isEmpty() == true) {
            item(key = "empty") { EmptyState(strings.searchNoMatches) }
        }
    }
}

/** 结果行前面的图标：功能用它自己的图标和配色，网址与提问各一种。 */
private sealed interface SearchIcon {
    data class Route(val route: AppRoute) : SearchIcon
    data object Agent : SearchIcon
    data object Link : SearchIcon
}

/** 一个目录找到的几条。 */
private class DirectoryGroup(val directory: SearchDirectory, val hits: List<DirectoryHit>)

private val SEARCH_GROUP_GAP = 20.dp

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = DzhzTheme.type.note,
        fontWeight = FontWeight.SemiBold,
        color = DzhzTheme.colors.muted,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
    )
}

/** 一组结果收进一张卡，行间细线。 */
@Composable
private fun ResultGroup(content: @Composable ColumnScope.() -> Unit) = SolidCard(Modifier.fillMaxWidth(), content = content)

@Composable
private fun AnswerValue(answer: SearchAnswer, value: String) {
    if (answer.amount) PrivateContent(PrivateThings.Amounts, answer.title, color = DzhzTheme.colors.ink) { AnswerText(value) }
    else AnswerText(value)
}

@Composable
private fun AnswerText(text: String) = Text(text, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)

@Composable
private fun AnswerRow(answer: SearchAnswer, onClick: () -> Unit) = ListRow(
    answer.title,
    overline = answer.overline,
    note = answer.note,
    noteLines = 1,
    leading = { IconTile(HomeIcons.of(answer.route), serviceColor(answer.route.id), size = 34.dp) },
    trailing = if (answer.value == null) null else ({ AnswerValue(answer, answer.value) }),
    chevron = true,
    onClick = onClick,
)

@Composable
private fun SearchResultRow(
    icon: SearchIcon,
    title: String,
    subtitle: String,
    spoken: String = title,
    onClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val strings = HomeStrings.current
    val primary = DzhzTheme.colors.accent
    val (vector, tint) = when (icon) {
        is SearchIcon.Route -> HomeIcons.of(icon.route) to serviceColor(icon.route.id)
        SearchIcon.Agent -> Icons.Default.TravelExplore to primary
        SearchIcon.Link -> Icons.Default.Language to primary
    }
    ListRow(
        title,
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = if (icon == SearchIcon.Agent) strings.searchA11yAskAgent(title) else spoken
        },
        note = subtitle,
        noteLines = 1,
        leading = { IconTile(vector, tint, size = 34.dp) },
        chevron = true,
        onClickLabel = onClickLabel,
        onClick = onClick,
    )
}
