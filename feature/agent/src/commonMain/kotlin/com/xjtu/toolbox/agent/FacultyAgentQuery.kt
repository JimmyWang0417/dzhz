package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.faculty.FacultyMember
import com.xjtu.toolbox.faculty.FacultySearchQuery
import com.xjtu.toolbox.util.collapseWhitespace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

object FacultyAgentQuery {
    /**
     * 查教师主页。
     *
     * 不需要任何登录——faculty.xjtu.edu.cn 是公开站点。
     *
     * 结果按精确同名优先重排：服务端的 `teacherName` 是模糊匹配且规则不可推断
     * （实测「刘」255 条、「刘进军」234 条，加字反而变多），直接取前几条经常
     * 给出的是别人。同名的按点击量排，通常是用户想找的那位。
     *
     * 只回文本字段，不回头像；联系方式照原样给出——这是学校公开发布的信息，
     * 不做二次加工也不猜哪个电话是私人的。
     */
    suspend fun query(
        args: JsonObject,
        failure: (Exception) -> String = { ToolReply.failed("find_faculty", null) },
        search: suspend (FacultySearchQuery, Int) -> List<FacultyMember>,
    ): String {
        currentCoroutineContext().ensureActive()
        checkSessionGuard()
        val name = args.argStr("name").orEmpty()
        val college = args.argStr("college")
        val limit = args.argInt("limit") ?: 3
        if (name.isBlank()) return ToolReply.missing("name")
        val n = limit.coerceIn(1, 8)
        val all = try {
            search(FacultySearchQuery(name = name), 60)
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            currentCoroutineContext().ensureActive()
            checkSessionGuard()
            return failure(e)
        }
        currentCoroutineContext().ensureActive()
        checkSessionGuard()
        val members = college?.takeIf { it.isNotBlank() }
            ?.let { c -> all.filter { it.collegeName.contains(c) }.ifEmpty { all } }
            ?: all
        if (members.isEmpty()) return ToolReply.empty("name: $name")

        val exact = members.filter { it.name == name }
        val picked = (if (exact.isNotEmpty()) exact else members)
            .sortedByDescending { it.clickTimes }
            .take(n)

        return buildString {
            if (exact.isEmpty()) {
                append("无同名，相近结果：\n")
            } else if (exact.size > 1) {
                append("有 ${exact.size} 位同名老师：\n")
            }
            picked.forEachIndexed { i, m ->
                if (i > 0) append("\n")
                append("【${m.name}】")
                listOfNotNull(
                    m.collegeName.takeIf { it.isNotBlank() },
                    m.proRank.takeIf { it.isNotBlank() },
                    m.tutorLabel.takeIf { it.isNotBlank() },
                ).takeIf { it.isNotEmpty() }?.let { append(" " + it.joinToString(" · ")) }
                append("\n")
                m.researchDirections.takeIf { it.isNotEmpty() }?.let {
                    append("研究方向：${it.joinToString("、")}\n")
                }
                m.officeLocation.takeIf { it.isNotBlank() }?.let { append("办公地点：$it\n") }
                m.email.takeIf { it.isNotBlank() }?.let { append("邮箱：$it\n") }
                listOfNotNull(
                    m.phone.takeIf { it.isNotBlank() },
                    m.mobilePhone.takeIf { it.isNotBlank() },
                    m.contact.takeIf { it.isNotBlank() },
                ).distinct().takeIf { it.isNotEmpty() }?.let {
                    append("电话：${it.joinToString(" / ")}\n")
                }
                m.homepageUrl.takeIf { it.isNotBlank() }?.let { append("主页：$it\n") }
                m.profile.takeIf { it.isNotBlank() }?.let {
                    append("简介：${it.collapseWhitespace().take(200)}\n")
                }
            }
        }.trim()
    }
}
