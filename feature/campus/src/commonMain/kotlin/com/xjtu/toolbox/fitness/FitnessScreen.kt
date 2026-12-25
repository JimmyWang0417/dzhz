package com.xjtu.toolbox.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.FullPageState
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.RollingNumberText
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.withoutTop
import com.xjtu.toolbox.ui.isWideLayout
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical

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
                    lastError = result.exceptionOrNull()?.let { FriendlyError.of(it, "查询体测") }
                        ?: "该学年暂无体测数据"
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
                error = lastError ?: "该学年暂无体测数据"
            }
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            if (e.isAuthExpiry()) {
                authExpiry.onAuthExpired(AppRoute.Fitness, onBack)
                return
            }
            error = FriendlyError.of(e, "查询体测")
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
            if (e.isAuthExpiry()) {
                authExpiry.onAuthExpired(AppRoute.Fitness, onBack)
                return
            }
            score = null
            savedAt = null
            error = FriendlyError.of(e, "查询体测")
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
                        authExpiry.onAuthExpired(AppRoute.Fitness, onBack)
                        return
                    }
                    error = FriendlyError.of(e, "查询体测")
                }
            } ?: loadYears()
        } finally {
            isRefreshing = false
        }
    }

    LaunchedEffect(source) { loadYears() }
    com.xjtu.toolbox.ui.components.ReportToPidai("体测查询", hint = "要我帮你看看哪项最好提分吗？") {
        val s = score ?: return@ReportToPidai null
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter("学年", selectedYear?.name)
            note("总分：${s.totalScore}（${s.totalGrade}）${s.reportStatus.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}")
            if (s.items.isNotEmpty()) {
                section("体测分项", s.items, max = 20) { "${it.name}：${it.value}（${it.grade}）" }
            }
        }
    }

    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt

    PageScaffold(
        title = "体测查询",
        subtitle = com.xjtu.toolbox.cache.savedSubtitle(savedAt, updating = loading || isRefreshing, normal = selectedYear?.name),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        // 多个学年时要有切换入口：refreshCurrent() 只刷当前那一个，
        // 没这个菜单就只能看默认选中的学年，别的查不到。
        actions = {
            if (years.size > 1) {
                var yearMenuOpen by remember { mutableStateOf(false) }
                com.xjtu.toolbox.ui.glass.CouiIconMenu(
                    expanded = yearMenuOpen,
                    onExpandedChange = { yearMenuOpen = it },
                    icon = { Icon(Icons.Default.DateRange, contentDescription = "切换学年") },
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
        AppPullToRefresh(
            isRefreshing = isRefreshing,
            onRefresh = { scope.launch { refreshCurrent() } },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                loading && score == null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                    LoadingState("正在读取体测成绩…", Modifier.fillMaxSize())
                }
                years.isEmpty() && error != null && score == null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                    ErrorState("查询失败：$error", onRetry = { scope.launch { loadYears() } }, modifier = Modifier.fillMaxSize())
                }
                years.isEmpty() -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                    EmptyState("暂无可查询的体测学年", modifier = Modifier.fillMaxSize())
                }
                else -> {
                    val wide = isWideLayout()
                    val itemsCard: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
                        score?.let { result ->
                            if (result.items.isNotEmpty()) {
                                item {
                                    Card(
                                        modifier = Modifier.enterOnce(2).fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)),
                                        cornerRadius = 24.dp,
                                        colors = CardDefaults.defaultColors(
                                            color = com.xjtu.toolbox.ui.components.AppCardColor
                                        )
                                    ) {
                                        Column {
                                            Text(
                                                "项目成绩",
                                                style = MiuixTheme.textStyles.body1,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                            )
                                            if (result.items.any { it.value == "未测" }) {
                                                Text(
                                                    "灰色的项目学校还没有成绩：可能是这一年还没测，也可能是你这个年级不用测，以体育部的通知为准。",
                                                    style = MiuixTheme.textStyles.footnote1,
                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).offset(y = (-6).dp),
                                                )
                                            }
                                            // 卡片落位后，各项目再一行行跟上
                                            result.items.forEachIndexed { i, item ->
                                                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                                                Box(Modifier.enterOnce(i + 3).then(
                                                    if (onItemClick != null && selectedYear != null)
                                                        Modifier.clickable(enabled = !loading && !isRefreshing) { selectedYear?.let { onItemClick(it, i + 1) } }
                                                    else Modifier,
                                                )) { FitnessItemRow(item) }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = com.xjtu.toolbox.ui.glass.rememberReportedLazyListState(),
                            modifier = Modifier
                                .then(if (wide) Modifier.width(460.dp) else Modifier.weight(1f))
                                .fillMaxHeight()
                                .overScrollVertical(),
                            contentPadding = tabContentPadding(PaddingValues(top = page.top + 16.dp, bottom = 28.dp)),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            score?.let { result ->
                                item { Box(Modifier.enterOnce(1)) { ScoreHero(result) } }
                            }
                            if (!wide) itemsCard()
                            if (error != null && score == null) {
                                item {
                                    ErrorState(
                                        "查询失败：$error",
                                        onRetry = { scope.launch { refreshCurrent() } },
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                                    )
                                }
                            }
                        }
                        if (wide) {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxHeight().overScrollVertical(),
                                contentPadding = tabContentPadding(PaddingValues(top = page.top + 16.dp, bottom = 28.dp)),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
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
    val primary = MiuixTheme.colorScheme.primary
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(24.dp)),
        cornerRadius = 24.dp,
        colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor),
    ) {
        Box(Modifier.fillMaxWidth()) {
            com.xjtu.toolbox.ui.components.HeroMesh(
                base = com.xjtu.toolbox.ui.components.AppCardColor, accent = primary, modifier = Modifier.matchParentSize(),
            )
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("体测总分", color = summary, style = MiuixTheme.textStyles.footnote1)
                val total = score.totalScore.trim().toDoubleOrNull()
                if (total != null) {
                    RollingNumberText(value = total,
                        format = { if (score.totalScore.contains('.')) oneDecimal(it) else int0(it) },
                        color = primary, style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
                } else Text(score.totalScore, color = primary, style = MiuixTheme.textStyles.title1, fontWeight = FontWeight.Bold)
                if (score.totalGrade.isNotBlank()) Text(score.totalGrade, style = MiuixTheme.textStyles.body2)
            }
        }
    }
}
@Composable
private fun FitnessItemRow(item: FitnessItem) {
    // 学校没给成绩的项目（还没测、这一级不测）：整行灰掉、写「暂未测试」，不当成缺考的红字（#941）
    val untested = item.value == "未测"
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val accent = when {
        untested -> muted.copy(alpha = 0.5f)
        item.tone.lowercase() == "green" -> Color(0xFF2E7D32)
        item.tone.lowercase() == "red" -> MiuixTheme.colorScheme.error
        else -> MiuixTheme.colorScheme.primary
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(9.dp).clip(CircleShape).background(accent)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            item.name,
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = if (untested) muted else MiuixTheme.colorScheme.onSurface,
        )
        Column(horizontalAlignment = Alignment.End) {
            if (untested) {
                Text("暂未测试", style = MiuixTheme.textStyles.body2, color = muted)
            } else {
                Text(
                    item.value,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    item.grade,
                    color = accent,
                    style = MiuixTheme.textStyles.footnote1
                )
            }
        }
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
