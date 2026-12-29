package com.xjtu.toolbox.lms

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.lms.l10n.LmsStrings

/** 学堂自己按登录身份选择课程视图，客户端不拼接角色、个人标识或未确认的 AI 子路由。 */
internal fun courseToolsUrl(siteUrl: String, courseId: Int): String {
    require(courseId > 0)
    return "${siteUrl.trimEnd('/')}/course/$courseId"
}

/** 本课开启的 AI 功能与课程助手介绍；对话和答疑在学堂页面里进行。 */
@Composable
internal fun LmsAiAssistantSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    val strings = LmsStrings.current
    val sep = if (AppLocale.current == ResolvedLanguage.EN) ", " else "、"
    key(tools, courseId) {
        LearningRecordCard {
            RecordTitle(strings.aiFeaturesTitle)
            RecordResult({ tools.aiCapabilities(courseId) }) {
                RecordLine(it.joinToString(sep).ifBlank { strings.aiFeaturesEmpty })
            }
        }
        LearningRecordCard {
            RecordTitle(strings.aiAssistantIntro)
            RecordResult({ tools.assistant(courseId) }) { RecordLine(it) }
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
                if (nodes.isEmpty()) RecordLine(strings.knowledgeEmpty)
                for (node in nodes) key(node.id) {
                    RecordSection(node.title, { tools.nodeDetail(node.id) }) { RecordLine(it) }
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
                if (entries.isEmpty()) RecordLine(strings.correctionsEmpty)
                for (entry in entries) key(entry.id) {
                    RecordSection(entry.title, { tools.subject(entry.id) }) { RecordLine(it) }
                    entry.notebookId?.let { id ->
                        RecordSection(strings.correctionsRelatedPractice(entry.title), { tools.notebook(id) }) { RecordLine(it) }
                    }
                }
            }
        }
        CourseToolsLinks(source, courseId, onOpenUrl)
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
