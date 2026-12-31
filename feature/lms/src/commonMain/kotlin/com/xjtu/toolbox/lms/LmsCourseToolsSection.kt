package com.xjtu.toolbox.lms

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.lms.l10n.LmsStrings
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.lists.QuoteBlock
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme

/** 学堂自己按登录身份选择课程视图，客户端不拼接角色、个人标识或未确认的 AI 子路由。 */
internal fun courseToolsUrl(siteUrl: String, courseId: Int): String {
    require(courseId > 0)
    return "${siteUrl.trimEnd('/')}/course/$courseId"
}

/** 本课开启的 AI 功能与课程助手介绍；对话和答疑在学堂页面里进行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LmsAiAssistantSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    val strings = LmsStrings.current
    key(tools, courseId) {
        LearningRecordCard {
            RecordTitle(strings.aiFeaturesTitle)
            RecordResult({ tools.aiCapabilities(courseId) }) { items ->
                val labels = items.filter { it.isNotBlank() }
                if (labels.isEmpty()) {
                    EmptyState(strings.aiFeaturesEmpty, compact = true)
                } else {
                    FlowRow(
                        modifier = Modifier.clearAndSetSemantics { contentDescription = labels.joinToString(strings.interactionListSep) },
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        labels.forEach { Tag(it, color = DzhzTheme.colors.accent) }
                    }
                }
            }
        }
        LearningRecordCard {
            RecordTitle(strings.aiAssistantIntro)
            RecordResult({ tools.assistant(courseId) }) {
                QuoteBlock { RecordLine(it) }
            }
        }
        if (onOpenUrl != null) Text(
            strings.aiAssistantHint,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
        CourseToolsLinks(source, courseId, onOpenUrl)
    }
}

@Composable
internal fun LmsKnowledgeSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    val strings = LmsStrings.current
    key(tools, courseId) {
        LearningRecordCard {
            RecordResult({ tools.nodes(courseId) }) { nodes ->
                if (nodes.isEmpty()) EmptyState(strings.knowledgeEmpty, compact = true)
                for (node in nodes) key(node.id) {
                    RecordSection(node.title, { tools.nodeDetail(node.id) }) { InsetDetailText(it) }
                }
            }
        }
        CourseToolsLinks(source, courseId, onOpenUrl)
    }
}

@Composable
internal fun LmsCorrectionsSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    val strings = LmsStrings.current
    key(tools, courseId) {
        LearningRecordCard {
            RecordResult({ tools.corrections(courseId) }) { entries ->
                if (entries.isEmpty()) EmptyState(strings.correctionsEmpty, compact = true)
                for (entry in entries) key(entry.id) {
                    RecordSection(entry.title, { tools.subject(entry.id) }) { InsetDetailText(it) }
                    entry.notebookId?.let { id ->
                        RecordSection(strings.correctionsRelatedPractice(entry.title), { tools.notebook(id) }) { InsetDetailText(it) }
                    }
                }
            }
        }
        CourseToolsLinks(source, courseId, onOpenUrl)
    }
}

@Composable
private fun InsetDetailText(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedShape(Corners.Block))
            .background(AppInsetColor)
            .padding(10.dp),
    ) {
        RecordLine(text)
    }
}

/** 去学堂网页继续；没接浏览器的端不出现。 */
@Composable
private fun CourseToolsLinks(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    if (onOpenUrl == null) return
    val strings = LmsStrings.current
    ExtraAction(strings.openCourseInLms, Modifier.fillMaxWidth()) { onOpenUrl(courseToolsUrl(source.siteUrl, courseId)) }
    ExtraAction(strings.openLmsHomeFallback, Modifier.fillMaxWidth()) { onOpenUrl("${source.siteUrl.trimEnd('/')}/user/index") }
}
