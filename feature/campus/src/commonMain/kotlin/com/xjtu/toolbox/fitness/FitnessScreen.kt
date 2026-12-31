package com.xjtu.toolbox.fitness

import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.theme.SemanticColors
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalContentColor
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.ListRow
import androidx.compose.runtime.CompositionLocalProvider
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.motion.RollingNumberText
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.adaptive.isWideLayout
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@kotlinx.serialization.Serializable
private data class SavedFitness(val years: List<FitnessYear>, val year: String, val score: FitnessScore)

/** 体测查询。先显示上次的成绩，再去更新。 */
@Composable
fun FitnessScreen(
    source: FitnessSource,
    onBack: () -> Unit,
    onScoreLoaded: (FitnessYear, FitnessScore) -> Unit = { _, _ -> },
    onItemClick: ((FitnessYear, Int) -> Unit)? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val strings = CampusStrings.current
    var years by remember { mutableStateOf<List<FitnessYear>>(emptyList()) }
    var selectedYearId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedYear = years.firstOrNull { it.yearNum == selectedYearId }
    var score by remember { mutableStateOf<FitnessScore?>(null) }
    var latestYear by rememberSaveable { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val pages = remember(source) { com.xjtu.toolbox.cache.savedPages(source) }
    var savedAt by remember { mutableStateOf<Long?>(null) }

    suspend fun loadYears() {
        loading = true
        error = null
        try {
            // 用户自己选过的学年；先摆出来的上次那份不算，不然新学年的成绩出来了也不会换过去
            val chosenBefore = selectedYearId.takeIf { savedAt == null }
            if (score == null && chosenBefore == null) pages?.read<SavedFitness>(FITNESS_PAGE)?.let { last ->
                years = last.value.years
                selectedYearId = last.value.year
                score = last.value.score
                savedAt = last.at
            }
            years = source.years()
            val restored = years.firstOrNull { it.yearNum == chosenBefore }
            if (restored != null) {
                score = source.score(restored.yearNum)
                if (restored.yearNum == latestYear) score?.let { onScoreLoaded(restored, it) }
                return
            }
            // 不要信服务端 checked，也不要 years.first()：列表常把还没开测的下一学年排在最前。
            val candidates = orderedFitnessYears(years)
            var picked: Pair<FitnessYear, FitnessScore>? = null
            var fallback: Pair<FitnessYear, FitnessScore>? = null
            var lastError: String? = null
            for (year in candidates.take(3)) {
                val result = try { Result.success(source.score(year.yearNum)) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { if (e.isAuthExpiry()) throw e else Result.failure(e) }
                val s = result.getOrNull()
                if (s == null) {
                    lastError = result.exceptionOrNull()?.let { FriendlyError.of(it, strings.fitnessActionQuery) }
                        ?: strings.fitnessNoYearData
                    continue
                }
                if (s.hasResults()) {
                    picked = year to s
                    break
                }
                if (fallback == null) fallback = year to s
            }
            // 上次有成绩、这次只取到还没测的新学年：成绩留着
            val chosen = picked ?: fallback.takeIf { savedAt == null }
            if (chosen != null) {
                selectedYearId = chosen.first.yearNum
                score = chosen.second
                latestYear = chosen.first.yearNum
                savedAt = null
                onScoreLoaded(chosen.first, chosen.second)
                error = null
                if (chosen.second.hasResults()) pages?.write(FITNESS_PAGE, SavedFitness(years, chosen.first.yearNum, chosen.second))
            } else if (savedAt != null) {
                error = lastError
            } else {
                selectedYearId = candidates.firstOrNull()?.yearNum
                score = null
                error = lastError ?: strings.fitnessNoYearData
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e.isAuthExpiry()) {
                authExpiry.onAuthExpired(AppRoute.Fitness, hasContent = { score != null }, onBack)
                return
            }
            error = FriendlyError.of(e, strings.fitnessActionQuery)
        } finally {
            loading = false
        }
    }

    suspend fun selectYear(year: FitnessYear) {
        selectedYearId = year.yearNum
        loading = true
        error = null
        try {
            score = source.score(year.yearNum)
            savedAt = null
            if (year.yearNum == latestYear) score?.let { onScoreLoaded(year, it) }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            // 没取到就收起上一学年的成绩，登录失效也一样：页面留在原处，不能拿它顶着
            score = null
            savedAt = null
            if (e.isAuthExpiry()) {
                authExpiry.onAuthExpired(AppRoute.Fitness, onBack)
                return
            }
            error = FriendlyError.of(e, strings.fitnessActionQuery)
        } finally {
            loading = false
        }
    }

    suspend fun refreshCurrent() {
        isRefreshing = true
        try {
            // 还显示着上次那份时整个重查：可能已经有新学年的成绩了
            selectedYear?.takeIf { savedAt == null }?.let { year ->
                error = null
                try {
                    score = source.score(year.yearNum)
                    if (year.yearNum == latestYear) score?.let { onScoreLoaded(year, it) }
                } catch (e: CancellationException) { throw e
                } catch (e: Exception) {
                    if (e.isAuthExpiry()) {
                        authExpiry.onAuthExpired(AppRoute.Fitness, hasContent = { score != null }, onBack)
                        return
                    }
                    error = FriendlyError.of(e, strings.fitnessActionQuery)
                }
            } ?: loadYears()
        } finally {
            isRefreshing = false
        }
    }

    LaunchedEffect(source) { loadYears() }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.fitnessTitle, hint = strings.fitnessPidaiHint) {
        val s = score ?: return@ReportToPidai null
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(strings.fitnessPidaiFilterYear, selectedYear?.name)
            note(strings.fitnessPidaiTotal(s.totalScore, s.totalGrade, s.reportStatus.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()))
            if (s.items.isNotEmpty()) {
                section(strings.fitnessPidaiItems, s.items, max = 20) { "${it.name}：${it.value}（${it.grade}）" } // l10n-ignore
            }
        }
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt

    PageScaffold(
        title = strings.fitnessTitle,
        subtitle = com.xjtu.toolbox.cache.savedSubtitle(savedAt, updating = loading || isRefreshing, normal = selectedYear?.name),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        // 多个学年时要有切换入口：refreshCurrent() 只刷当前那一个，
        // 没这个菜单就只能看默认选中的学年，别的查不到。
        actions = {
            if (years.size > 1) {
                var yearMenuOpen by remember { mutableStateOf(false) }
                io.github.dzhz.ui.glass.GlassIconMenu(
                    expanded = yearMenuOpen,
                    onExpandedChange = { yearMenuOpen = it },
                    icon = { Icon(Icons.Default.DateRange, contentDescription = strings.fitnessSwitchYearDesc) },
                ) {
                    years.forEach { year ->
                        option(year.name, selected = year == selectedYear) {
                            if (!loading && !isRefreshing && year != selectedYear) scope.launch { selectYear(year) }
                        }
                    }
                }
            }
        },
    ) { page ->
        DropRefresh(
            refreshing = isRefreshing,
            onRefresh = { scope.launch { refreshCurrent() } },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                loading && score == null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                    LoadingState(strings.fitnessLoading, Modifier.fillMaxSize())
                }
                years.isEmpty() && error != null && score == null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                    ErrorState(strings.fitnessError(error.orEmpty()), onRetry = { scope.launch { loadYears() } }, modifier = Modifier.fillMaxSize())
                }
                years.isEmpty() -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                    EmptyState(strings.fitnessEmptyYears, modifier = Modifier.fillMaxSize())
                }
                else -> {
                    val wide = isWideLayout()
                    val itemsCard: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
                        score?.let { result ->
                            if (result.items.isNotEmpty()) {
                                item {
                                    SolidCard(Modifier.enterOnce().fillMaxWidth().padding(horizontal = 16.dp)) {
                                        Column {
                                            Text(
                                                strings.fitnessItemsTitle,
                                                style = DzhzTheme.type.body,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                            )
                                            if (result.items.any { it.value == "未测" }) { // l10n-ignore
                                                Text(
                                                    strings.fitnessUntestedNote,
                                                    style = DzhzTheme.type.note,
                                                    color = DzhzTheme.colors.muted,
                                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).offset(y = (-6).dp),
                                                )
                                            }
                                            // 卡片落位后，各项目再一行行跟上
                                            result.items.forEachIndexed { i, item ->
                                                FitnessItemRow(
                                        item,
                                        // 加载中点不动，样子不变
                                        if (onItemClick != null && selectedYear != null && !loading && !isRefreshing) ({ selectedYear?.let { onItemClick(it, i + 1) }; Unit }) else null,
                                    )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxSize()) {
                        PageList(
                            modifier = Modifier.then(if (wide) Modifier.width(460.dp) else Modifier.weight(1f)).fillMaxHeight(),
                            contentPadding = PaddingValues(top = page.top + 16.dp, bottom = 28.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            score?.let { result ->
                                item { Box(Modifier.enterOnce()) { ScoreHero(result) } }
                            }
                            if (!wide) itemsCard()
                            if (error != null && score == null) {
                                item {
                                    ErrorState(
                                        strings.fitnessError(error.orEmpty()),
                                        onRetry = { scope.launch { refreshCurrent() } },
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                    )
                                }
                            }
                        }
                        if (wide) {
                            PageList(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                contentPadding = PaddingValues(top = page.top + 16.dp, bottom = 28.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsCard()
                            }
                        }
                    } // Row
                }
            }
        }
    }
}

/** 会话失效的判据。 */
private fun Throwable.isAuthExpiry(): Boolean =
    this is com.xjtu.toolbox.error.SessionExpiredFailure

@Composable
private fun ScoreHero(score: FitnessScore) {
    val strings = CampusStrings.current
    val primary = DzhzTheme.colors.accent
    val summary = DzhzTheme.colors.muted
    SolidCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Box(Modifier.fillMaxWidth()) {
            io.github.dzhz.ui.motion.HeroMesh(
                base = io.github.dzhz.ui.surface.AppCardColor, accent = primary, modifier = Modifier.matchParentSize(),
            )
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(strings.fitnessTotalScore, color = summary, style = DzhzTheme.type.note)
                val total = score.totalScore.trim().toDoubleOrNull()
                if (total != null) {
                    RollingNumberText(value = total,
                        format = { if (score.totalScore.contains('.')) oneDecimal(it) else int0(it) },
                        color = primary, style = DzhzTheme.type.large, fontWeight = FontWeight.Bold)
                } else Text(score.totalScore, color = primary, style = DzhzTheme.type.large, fontWeight = FontWeight.Bold)
                if (score.totalGrade.isNotBlank()) Text(score.totalGrade, style = DzhzTheme.type.small)
            }
        }
    }
}
@Composable
private fun FitnessItemRow(item: FitnessItem, onClick: (() -> Unit)?) {
    // 学校没给成绩的项目（还没测、这一级不测）：整行灰掉、写「暂未测试」，不当成缺考的红字（#941）
    val strings = CampusStrings.current
    val untested = item.value == "未测" // l10n-ignore
    val muted = DzhzTheme.colors.muted
    val accent = when {
        untested -> muted.copy(alpha = 0.5f)
        item.tone.lowercase() == "green" -> SemanticColors.current.success.foreground
        item.tone.lowercase() == "red" -> DzhzTheme.colors.danger
        else -> DzhzTheme.colors.accent
    }
    CompositionLocalProvider(LocalContentColor provides if (untested) muted else DzhzTheme.colors.ink) {
        ListRow(item.name, Modifier.enterOnce(), leading = { Dot(accent, size = 9.dp) }, trailing = {
            Column(horizontalAlignment = Alignment.End) {
                    if (untested) {
                        Text(strings.fitnessUntested, style = DzhzTheme.type.small, color = muted)
                    } else {
                        Text(
                            item.value,
                            style = DzhzTheme.type.small,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            item.grade,
                            color = accent,
                            style = DzhzTheme.type.note
                        )
                    }
                }
        }, onClick = onClick)
    }
}

// ── 数字文案（Float 版，舍入口径与 formatFixed 不同，单独留着） ──

private fun int0(value: Float): String = value.roundToInt().toString()

private fun oneDecimal(value: Float): String {
    val negative = value < 0
    val scaled = kotlin.math.round(kotlin.math.abs(value) * 10).toLong()
    val body = "${scaled / 10}.${scaled % 10}"
    return if (negative) "-$body" else body
}

private const val FITNESS_PAGE = "fitness"
