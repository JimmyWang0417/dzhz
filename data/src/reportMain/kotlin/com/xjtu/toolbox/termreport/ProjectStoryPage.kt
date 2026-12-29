package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SmallTitle
import kotlinx.datetime.LocalDate
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.theme.DzhzTheme
import kotlin.math.ln

private const val REPO_URL = "https://github.com/xjtu-dzhz/dzhz"

/** 「设置 › 关于 › 岱宗盒子的故事」的正文：来历、你和它、星星、一起做它的人、写在最后。外壳由设置页给。 */
@Composable
fun ProjectStoryBody(
    openUrl: (String) -> Unit,
    installed: LocalDate?,
    load: suspend () -> ProjectStory?,
) {
    val story by produceState<ProjectStory?>(null) { value = load() }
    val p = story ?: run {
        Note(DataStrings.current.commonLoadingReading)
        return
    }
    val born = p.bornDate
    val asOf = LocalDate.parse(p.date)
    val multi = p.multiNames

    SmallTitle(DataStrings.current.projectStoryPageHowBegan)
    StoryCard {
        Text(
            DataStrings.current.projectStoryPageDateLabel(born.year, born.md()),
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = DzhzTheme.colors.accent,
        )
        Para(buildString {
            // 2026-02-18 是农历正月初二
            if (born == LocalDate(2026, 2, 18)) append(DataStrings.current.projectStoryPageSecondDayLunarNewYear)
            append(DataStrings.current.projectStoryPageEveningFirstCommitRead(p.born.drop(11), p.firstCommit.substringAfter(": ")))
        })
        p.firstStarGap()?.let { gap ->
            Para(when (gap) { 0L -> DataStrings.current.projectStoryPageThatDay; 1L -> DataStrings.current.projectStoryPageNextDay; else -> DataStrings.current.projectStoryPageDay(gap + 1) } + DataStrings.current.projectStoryPageRepositoryReceivedItsFirstStar)
        }
        if (p.releases.isNotEmpty()) Para(DataStrings.current.projectStoryPageThereHadBeenReleases(asOf.year, asOf.md(), p.releases.size))
    }

    installed?.takeIf { it >= born }?.let { d ->
        val then = p.releases.lastOrNull { LocalDate.parse(it.d) <= d }
        val after = p.releases.count { LocalDate.parse(it.d) > d }
        SmallTitle(DataStrings.current.projectStoryPageDzhz)
        StoryCard {
            // 安装日期按系统的首次安装时间，卸载重装会往后推，所以说「这一段」
            Para(DataStrings.current.projectStoryPageInstalledDzhzDayProject(d.year, d.md(), d.toEpochDays() - born.toEpochDays() + 1) +
                (then?.let { DataStrings.current.projectStoryPageBackVersionWasV(it.v) } ?: "") + "。")
            if (after > 0) Para(DataStrings.current.projectStoryPageVeSeenMoreUpdatesSince(after))
        }
    }

    if (p.stars.isNotEmpty()) {
        SmallTitle(DataStrings.current.projectStoryPageStars(p.stars.size))
        StoryCard {
            StarCurve(p.stars.map(LocalDate::parse), born, maxOf(asOf, LocalDate.parse(p.stars.last())))
            Para(p.starMilestones().joinToString("　") { (n, d) -> DataStrings.current.projectStoryPageStar(n, d.md()) })
        }
    }

    if (p.coders.isNotEmpty()) {
        SmallTitle(DataStrings.current.projectStoryPageCodeContributors(p.coders.size))
        StoryCard {
            Para(DataStrings.current.projectStoryPageCommitsAcrossDaysIncludingBetween(p.commits, p.commitDays, p.lateCommits))
            NameWall(p.coders, multi)
        }
    }
    if (p.askers.isNotEmpty()) {
        SmallTitle(DataStrings.current.projectStoryContributorsFeedback(p.askers.size))
        StoryCard {
            Para(buildString {
                append(DataStrings.current.projectStoryIssues(p.issues, p.issuesClosed))
                p.firstIssue?.let { f ->
                    append(DataStrings.current.projectStoryFirstIssue(f.n, LocalDate.parse(f.date).md(), f.title))
                    f.closeMinutes?.let { append(DataStrings.current.projectStoryClosedMinutes(it)) }
                    append("。")
                }
                p.hottestIssue?.takeIf { it.comments >= 5 }?.let { append(DataStrings.current.projectStoryMostReplies(it.comments)) }
            })
            NameWall(p.askers, multi)
        }
    }
    if (p.talkers.isNotEmpty()) {
        SmallTitle(DataStrings.current.projectStoryDiscussionMembers(p.talkers.size))
        StoryCard {
            Para(DataStrings.current.projectStoryPosts(p.discussions))
            NameWall(p.talkers, multi)
        }
    }
    Note(DataStrings.current.projectStoryCredits)

    SmallTitle(DataStrings.current.projectStoryClosing)
    StoryCard {
        Text(DataStrings.current.projectStoryQuote, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = DzhzTheme.colors.ink)
        Text(DataStrings.current.projectStoryAttribution, fontSize = 13.sp, color = DzhzTheme.colors.muted)
        Para(DataStrings.current.projectStoryMeaning)
        Para(DataStrings.current.projectStoryLicense)
    }
    SettingsCard {
        ArrowPreference(
            title = DataStrings.current.projectStoryStar,
            summary = "xjtu-dzhz/dzhz",
            onClick = { openUrl(REPO_URL) },
        )
    }
}

@Composable
private fun StoryCard(content: @Composable ColumnScope.() -> Unit) {
    SettingsCard {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
private fun Para(text: String) =
    Text(text, fontSize = 15.sp, lineHeight = 22.sp, color = DzhzTheme.colors.ink)

@Composable
private fun Note(text: String) = Text(
    text,
    fontSize = 13.sp,
    lineHeight = 18.sp,
    color = DzhzTheme.colors.muted,
    modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
)

/** 名字墙：参与越多字越大；[multi] 里的名字后面带个小点。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NameWall(people: List<ProjectStory.Person>, multi: Set<String>) {
    val max = ln(people.maxOf { it.n } + 1.0)
    val primary = DzhzTheme.colors.accent
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        people.forEach { person ->
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(primary.copy(alpha = 0.10f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    person.name,
                    fontSize = (12 + 5 * ln(person.n + 1.0) / max).sp,
                    fontWeight = FontWeight.Medium,
                    color = DzhzTheme.colors.ink,
                )
                if (person.name.lowercase() in multi) {
                    Box(Modifier.padding(start = 4.dp).size(5.dp).clip(CircleShape).background(primary))
                }
            }
        }
    }
}

/** Star 累计曲线：横轴从 [from] 到 [until]，台阶式往上走。 */
@Composable
private fun StarCurve(dates: List<LocalDate>, from: LocalDate, until: LocalDate) {
    val color = DzhzTheme.colors.accent
    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val span = (until.toEpochDays() - from.toEpochDays()).coerceAtLeast(1).toFloat()
        val top = 8.dp.toPx()
        fun x(d: LocalDate) = (d.toEpochDays() - from.toEpochDays()) / span * size.width
        fun y(n: Int) = size.height - n.toFloat() / dates.size * (size.height - top)
        val line = Path().apply {
            moveTo(0f, size.height)
            dates.forEachIndexed { i, d ->
                lineTo(x(d), y(i))
                lineTo(x(d), y(i + 1))
            }
            lineTo(size.width, y(dates.size))
        }
        val area = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            close()
        }
        drawPath(area, color.copy(alpha = 0.14f))
        drawPath(line, color, style = Stroke(width = 2.5.dp.toPx()))
        drawCircle(color, radius = 4.dp.toPx(), center = Offset(x(dates.last()), y(dates.size)))
    }
}
