package com.xjtu.toolbox.sports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.SportsGymnastics
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.School
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.fitness.SportsFitnessDocument
import com.xjtu.toolbox.fitness.SportsFitnessRecord
import com.xjtu.toolbox.platform.CodeMatrix
import com.xjtu.toolbox.platform.qrCodeModules
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.media.CodeDots
import io.github.dzhz.ui.media.CodePicture
import io.github.dzhz.ui.media.CodePlate
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.theme.DzhzTheme
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val courseGroupColor = Color(0xFF346CC5)
private val runGroupColor = Color(0xFF288577)
private val fitnessGroupColor = Color(0xFF7860B4)

internal data class CampusSportsServiceEntry(
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val onOpen: () -> Unit,
)

internal data class CampusSportsServiceGroupEntry(
    val title: String,
    val color: Color,
    val services: List<CampusSportsServiceEntry>,
)

internal fun campusSportsHomeGroups(
    controller: CampusSportsController,
    s: CampusStringsTable,
): List<CampusSportsServiceGroupEntry> {
    fun fitness(title: String, summary: String, icon: ImageVector, target: CampusSportsDest, module: String) =
        CampusSportsServiceEntry(title, summary, icon) { controller.enterFitnessService(module, target) }

    return listOf(
        CampusSportsServiceGroupEntry(
            title = s.campusSportsDirRun,
            color = runGroupColor,
            services = listOf(
                CampusSportsServiceEntry(s.campusSportsDirRunScores, s.campusSportsDirRunScoresSub, Icons.Filled.BarChart) {
                    controller.enter(CampusSportsDest.Run())
                },
                CampusSportsServiceEntry(s.campusSportsDirRunRules, s.campusSportsDirRunRulesSub, Icons.Filled.FactCheck) {
                    controller.enter(CampusSportsDest.RunRules)
                },
            ),
        ),
        CampusSportsServiceGroupEntry(
            title = s.campusSportsDirFitness,
            color = fitnessGroupColor,
            services = listOf(
                fitness(s.campusSportsTitleFitness, s.campusSportsDirFitnessScoresSub, Icons.Filled.Assessment, CampusSportsDest.Fitness, "一年多测成绩"), // l10n-ignore
                fitness(s.campusSportsTitleGraduation, s.campusSportsDirFitnessGradSub, Icons.Outlined.School, CampusSportsDest.Graduation, "毕业分数"), // l10n-ignore
                CampusSportsServiceEntry(s.campusSportsDirStandards, s.campusSportsDirStandardsSub, Icons.Filled.Timeline) {
                    controller.enter(CampusSportsDest.Standards)
                },
                fitness(s.campusSportsTitleNotices, s.campusSportsDirNoticesSub, Icons.Outlined.Campaign, CampusSportsDest.Notices(), "体测公告"), // l10n-ignore
                fitness(s.campusSportsTitleQrcode, s.campusSportsDirQrSub, Icons.Filled.QrCode, CampusSportsDest.QrCode, "体测二维码"), // l10n-ignore
            ),
        ),
        CampusSportsServiceGroupEntry(
            title = s.campusSportsTitleCourses,
            color = courseGroupColor,
            services = listOf(
                CampusSportsServiceEntry(s.campusSportsDirCourseQuery, s.campusSportsDirCourseQuerySub, Icons.Filled.SportsGymnastics) {
                    controller.enter(CampusSportsDest.Courses())
                },
            ),
        ),
    )
}

internal fun LazyListScope.sportsServiceDirectory(groups: List<CampusSportsServiceGroupEntry>, enabled: Boolean) {
    groups.forEach { group ->
        item(key = group.title) {
            SportsDirectorySection(group, enabled)
        }
    }
}

@Composable
internal fun SportsStartRunButton(
    note: String?,
    onStartRun: () -> Unit,
    busy: () -> Boolean,
) {
    val s = CampusStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(note ?: s.campusSportsDirLiveRunNote, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        PillButton(
            onClick = { if (!busy()) onStartRun() },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            primary = true,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.DirectionsRun, contentDescription = null, modifier = Modifier.size(20.dp), tint = DzhzTheme.colors.onAccent)
                Text(s.campusSportsDirStartLiveRun, color = DzhzTheme.colors.onAccent)
            }
        }
    }
}

@Composable
private fun SportsDirectorySection(group: CampusSportsServiceGroupEntry, enabled: Boolean) {
    val s = CampusStrings.current
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SportsSectionTitle(group.title)
        SolidCard(Modifier.fillMaxWidth()) {
            group.services.forEach { service ->
                ListRow(
                    title = service.title,
                    note = service.summary,
                    leading = { IconTile(service.icon, group.color, size = 40.dp) },
                    chevron = true,
                    titleLines = Int.MAX_VALUE,
                    noteLines = Int.MAX_VALUE,
                    onClickLabel = s.campusSportsDirOpenService(service.title),
                    onClick = service.onOpen.takeIf { enabled },
                )
            }
        }
    }
}

internal fun LazyListScope.sportsFitnessNotices(
    rows: List<SportsFitnessRecord>,
    target: CampusSportsDest.Notices,
    controller: CampusSportsController,
) {
    val s = CampusStrings.current
    if (rows.isEmpty()) item("notices-empty") { EmptyState(s.campusSportsFitnessNoticesEmpty) }
    else item("notices-head") { SportsSectionTitle(s.campusSportsFitnessSchoolNotices) }
    itemsIndexed(rows, key = { index, row -> "${row.id}_$index" }) { _, row ->
        SportsChoice(row.title, row.summary, onClick = { controller.open(CampusSportsDest.Notice(row.id)) })
    }
    val hasPrevious = target.page > 1
    val hasNext = rows.size >= 10
    if (hasPrevious || hasNext) {
        item("notices-pager") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasPrevious) {
                    PillButton(
                        text = s.campusSportsFitnessPrevPage,
                        onClick = { controller.open(target.copy(page = target.page - 1), replace = true) },
                        modifier = Modifier.weight(1f),
                        small = true,
                    )
                }
                if (hasNext) {
                    PillButton(
                        text = s.campusSportsFitnessNextPage,
                        onClick = { controller.open(target.copy(page = target.page + 1), replace = true) },
                        modifier = Modifier.weight(1f),
                        small = true,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SportsDocument(document: SportsFitnessDocument, onOpenWeb: (String) -> Unit) {
    val s = CampusStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SportsFields(document.information.fields, document.information.title)
        if (document.links.isNotEmpty()) SportsSectionTitle(s.campusSportsFitnessAttachments)
        document.links.forEachIndexed { index, raw ->
            val parsed = runCatching { Url(raw) }.getOrNull()
            if (parsed != null && parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank()) {
                val tail = parsed.segments.lastOrNull { it.isNotBlank() }.orEmpty()
                SportsChoice(
                    title = s.campusSportsFitnessAttachmentIdx(index + 1),
                    summary = tail,
                    onClick = { onOpenWeb(raw) },
                    icon = Icons.Outlined.AttachFile,
                )
            }
        }
    }
}

@Composable
internal fun SportsQrCodePlate(value: String) {
    val s = CampusStrings.current
    var matrix by remember(value) { mutableStateOf<CodeMatrix?>(null) }
    var failed by remember(value) { mutableStateOf(false) }

    LaunchedEffect(value) {
        failed = false
        matrix = null
        val encoded = withContext(Dispatchers.Default) { qrCodeModules(value) }
        if (encoded == null) failed = true else matrix = encoded
    }

    when {
        failed -> ErrorState(s.campusSportsFitnessQrFailed, compact = true)
        matrix != null -> {
            val dots = remember(matrix) {
                val m = matrix!!
                CodeDots(m.width, m.height) { x, y -> m[x, y] }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CodePlate(value) {
                    CodePicture(dots, Modifier.size(240.dp), quiet = 1)
                    Text(s.campusSportsFitnessStudentId(value), style = DzhzTheme.type.small)
                }
            }
        }
        else -> Box(Modifier.fillMaxWidth().padding(vertical = 48.dp), contentAlignment = Alignment.Center) {
            LoadingState(message = null, compact = true)
        }
    }
}
