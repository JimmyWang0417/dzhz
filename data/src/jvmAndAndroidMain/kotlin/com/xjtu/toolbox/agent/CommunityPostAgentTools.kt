// l10n-ignore-file (LLM agent tool schema & result text)
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.GithubSession
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.community.postableCategories
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray

/**
 * 社区发帖（[AgentPostCard]）的三端共用实现：列出 `propose_post` 让模型能起草预览卡，
 * 执行只会来自预览卡上的「发布」——模型那边的同名调用被 [AgentRunner] 截成出卡，到不了这里。
 */
class CommunityPostAgentTools(private val isCurrent: () -> Boolean) : AgentTools {
    override val toolDefinitions: String =
        AppJson.encodeToString(JsonArray.serializer(), JsonArray(listOf(AgentPostCard.definition())))

    override fun rateLimitKeyOf(toolName: String): String? = null

    override suspend fun execute(name: String, argsJson: String): String {
        if (name != AgentPostCard.TOOL) return ToolReply.notFound("tool", name)
        val session = SecureGithubSession.available()
            ?: return "error: 社区账号存储暂时不可用，请解锁后重试"
        return publish(session, argsJson, isCurrent)
    }

    companion object {
        suspend fun publish(session: GithubSession?, argsJson: String, isCurrent: () -> Boolean): String {
            val post = AgentPostCard.parse(argsJson)
            val viewer = session?.viewer?.value
                ?: return "error: 还没登录 GitHub 账号，请先到「社区」用 GitHub 登录后再发"
            if (!isCurrent()) return "error: 账号已切换，未发布帖子"
            val repo = session.repositoryFor(viewer)
            val page = repo.list(CommunityRepo.OWNER, CommunityRepo.NAME, null)
                .getOrElse { return "error: 连不上社区：${it.message.orEmpty()}" }
            val categories = postableCategories(
                repo.categories(CommunityRepo.OWNER, CommunityRepo.NAME)
                    .getOrElse { return "error: 读不到社区板块：${it.message.orEmpty()}" },
                page.viewerPermission,
            )
            // 用户核对的是这个板块：找不到就报错，不悄悄换到别处公开发出
            val category = categories.firstOrNull { it.id == AgentPostCard.categoryId(post.category) }
                ?: return "error: 社区里找不到「${post.category}」板块，换一个板块再发"
            if (!isCurrent()) return "error: 账号已切换，未发布帖子"
            val created = repo.create(page.repositoryId, category.id, post.title, post.body + FOOTER)
                .getOrElse { return "error: 发帖失败：${it.message.orEmpty()}" }
            return "ok: #${created.number} ${created.url}"
        }

        private const val FOOTER = "\n\n<sub>由小岱协助整理</sub>"
    }
}
