// l10n-ignore-file
package com.xjtu.toolbox.dzpz

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeBusinessRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android 与桌面端保留既有站点会话、拦截器与 WebVPN 绑定。 */
class TranscriptApi(site: SiteSession, accountEpoch: Long? = null) : TranscriptSource {
    // OkHttp 响应体为阻塞读取，将读取与解析均留在 IO 调度器上执行。
    private val api = TranscriptApiCore(
        getUserId = { site.localToken["user_id"] ?: error("未登录") },
        exchange = { request ->
            // 表单接口大多只是查询，登录失效时照常重登重放；只有建单、提交这一个接口不重放
            site.executeBusinessRequest(
                request, readOnly = !request.url.endsWith(TranscriptApiCore.OPERATION), accountEpoch = accountEpoch,
            )
        },
    )

    override suspend fun loadCreateForm(workflowId: Int) =
        withContext(Dispatchers.IO) { api.loadCreateForm(workflowId) }

    override suspend fun getLinkageData(ctx: FormContext, typeValue: Int) =
        withContext(Dispatchers.IO) { api.getLinkageData(ctx, typeValue) }

    override suspend fun submitCreate(ctx: FormContext, linkage: LinkageResult, typeValue: Int) =
        withContext(Dispatchers.IO) { api.submitCreate(ctx, linkage, typeValue) }

    override suspend fun generatePreviewPdf(workflowId: Int, typeValue: Int, requestId: Int) =
        withContext(Dispatchers.IO) { api.generatePreviewPdf(workflowId, typeValue, requestId) }

    override suspend fun reloadAndForward(ctx: FormContext, firstResult: SubmitResult, typeValue: Int) =
        withContext(Dispatchers.IO) { api.reloadAndForward(ctx, firstResult, typeValue) }

    override suspend fun getDownloadInfo(secondResult: SubmitResult) =
        withContext(Dispatchers.IO) { api.getDownloadInfo(secondResult) }

    override suspend fun downloadPdf(url: String) =
        withContext(Dispatchers.IO) { api.downloadPdf(url) }
}
