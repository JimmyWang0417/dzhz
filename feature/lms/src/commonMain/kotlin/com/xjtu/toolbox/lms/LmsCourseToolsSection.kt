package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 学堂自己按登录身份选择课程视图，客户端不拼接角色、个人标识或未确认的 AI 子路由。 */
internal fun courseToolsUrl(siteUrl: String, courseId: Int): String {
    require(courseId > 0)
    return "${siteUrl.trimEnd('/')}/course/$courseId"
}

/** 本课开启的 AI 功能与课程助手介绍；对话和答疑在学堂页面里进行。 */
@Composable
internal fun LmsAiAssistantSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    key(tools, courseId) {
        LearningRecordCard {
            RecordTitle("本课 AI 功能")
            RecordResult({ tools.aiCapabilities(courseId) }) {
                RecordLine(it.joinToString("、").ifBlank { "本课暂无已开启的 AI 功能" })
            }
        }
        LearningRecordCard {
            RecordTitle("课程助手介绍")
            RecordResult({ tools.assistant(courseId) }) { RecordLine(it) }
        }
        if (onOpenUrl != null) Text(
            "请在学堂课程页使用已开通的 AI 对话和答疑，字幕和章节请在对应视频中查看。",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        CourseToolsLinks(source, courseId, onOpenUrl)
    }
}

@Composable
internal fun LmsKnowledgeSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    key(tools, courseId) {
        LearningRecordCard {
            RecordResult({ tools.nodes(courseId) }) { nodes ->
                if (nodes.isEmpty()) RecordLine("暂无知识点")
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
    key(tools, courseId) {
        LearningRecordCard {
            RecordResult({ tools.corrections(courseId) }) { entries ->
                if (entries.isEmpty()) RecordLine("暂无错题")
                for (entry in entries) key(entry.id) {
                    RecordSection(entry.title, { tools.subject(entry.id) }) { RecordLine(it) }
                    entry.notebookId?.let { id ->
                        RecordSection("${entry.title} · 关联练习", { tools.notebook(id) }) { RecordLine(it) }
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
    ExtraAction("在学堂打开本课程", Modifier.fillMaxWidth()) { onOpenUrl(courseToolsUrl(source.siteUrl, courseId)) }
    ExtraAction("无法直达？从学堂首页选课", Modifier.fillMaxWidth()) { onOpenUrl("${source.siteUrl.trimEnd('/')}/user/index") }
}
