// l10n-ignore-file
package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** `:shared:model` 的 [FeedbackSource] 在 `:data` 里的实现 —— 包住 [FeedbackApi]（Cloudflare Workers + D1）。 */
object AppFeedbackSource : FeedbackSource {

    override val isConfigured: Boolean
        get() = FeedbackApi.isConfigured

    override suspend fun submit(
        ticket: String,
        category: String,
        content: String,
        contact: String,
        anonId: String,
        version: String?,
    ) = FeedbackApi.submit(ticket, category, content, contact, anonId, version)

    override suspend fun submitForm(
        ticket: String, category: String, form: FeedbackFormPayload, anonId: String,
    ) = FeedbackApi.send(ticket, category, form.content, "", anonId, null, form.device)

    override suspend fun replies(tickets: List<String>): Map<String, FeedbackReply> =
        FeedbackApi.replies(tickets)

    /**
     * 优先读 Worker + D1 实时公开问答（边缘缓存 60s）；Worker 异常时降级读 announce 分支静态 `feedback-qa.json`。
     */
    override suspend fun publicQa(): List<FeedbackPublicQa> {
        val live = try {
            FeedbackApi.publicQa()
        } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (live != null) return live
        val ua = FeedbackApi.config?.versionLabel.orEmpty()
        return BulletinApi.fetchFile(QA_FILE, ua)?.let(::parseQa) ?: emptyList()
    }

    private fun parseQa(json: String): List<FeedbackPublicQa>? = runCatching {
        AppJson.parseToJsonElement(json).jsonObject["items"]!!.jsonArray.mapNotNull { e ->
            val o = e.jsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (s("q").isBlank() || s("a").isBlank()) null else FeedbackPublicQa(s("q"), s("a"), s("c"), s("b"))
        }
    }.getOrNull()

    private const val QA_FILE = "feedback-qa.json"

    override fun privateTerms(): List<Pair<String, String>> =
        runCatching { AccountStore().list() }.getOrDefault(emptyList()).flatMap { a ->
            listOfNotNull("账号" to a.accountId, a.nickname?.let { "姓名" to it })
        }
}
