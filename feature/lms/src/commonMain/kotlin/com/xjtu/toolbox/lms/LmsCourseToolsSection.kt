package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton

/** 学堂自己按登录身份选择课程视图，客户端不拼接角色、个人标识或未确认的 AI 子路由。 */
internal fun courseToolsUrl(siteUrl: String, courseId: Int): String {
    require(courseId > 0)
    return "${siteUrl.trimEnd('/')}/course/$courseId"
}

@Composable
internal fun LmsCourseToolsSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val tools = source.courseTools ?: return
    if (courseId <= 0) return
    key(tools, courseId) {
        var open by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            TextButton(
                text = if (open) "收起学习工具" else "AI 助手、知识图谱与错题本",
                onClick = { open = !open },
                modifier = Modifier.fillMaxWidth(),
            )
            if (!open) return@Column
            LearningRecordCard {
                RecordSection("本课 AI 功能", { tools.aiCapabilities(courseId) }) {
                    Text(it.joinToString("、").ifBlank { "本课暂无已开启的 AI 功能" })
                }
                RecordSection("课程助手介绍", { tools.assistant(courseId) }) { Text(it) }
                RecordSection("知识图谱", { tools.nodes(courseId) }) { nodes ->
                    if (nodes.isEmpty()) Text("暂无知识点")
                    for (node in nodes) key(node.id) {
                        RecordSection(node.title, { tools.nodeDetail(node.id) }) { Text(it) }
                    }
                }
                RecordSection("我的错题本", { tools.corrections(courseId) }) { entries ->
                    if (entries.isEmpty()) Text("暂无错题")
                    for (entry in entries) key(entry.id) {
                        RecordSection(entry.title, { tools.subject(entry.id) }) { Text(it) }
                        entry.notebookId?.let { id ->
                            RecordSection("${entry.title} · 关联练习", { tools.notebook(id) }) { Text(it) }
                        }
                    }
                }
                if (onOpenUrl != null) {
                    Text("请在学堂课程页使用已开通的 AI 对话和答疑，字幕和章节请在对应视频中查看。")
                    TextButton(
                        text = "在学堂打开本课程",
                        onClick = { onOpenUrl(courseToolsUrl(source.siteUrl, courseId)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        text = "无法直达？从学堂首页选课",
                        onClick = { onOpenUrl("${source.siteUrl.trimEnd('/')}/user/index") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
