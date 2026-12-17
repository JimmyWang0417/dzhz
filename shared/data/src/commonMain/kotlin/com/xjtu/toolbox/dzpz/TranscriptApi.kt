package com.xjtu.toolbox.dzpz

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Android and desktop keep the existing site session, interceptors and WebVPN binding. */
class TranscriptApi(site: SiteSession, accountEpoch: Long? = null) : TranscriptSource {
    // OkHttp exposes a blocking body; keep both reading and parsing on the I/O dispatcher.
    private val api = TranscriptApiCore(
        getUserId = { site.localToken["user_id"] ?: error("未登录") },
        exchange = { request ->
            val read = request.form == null
            site.executeWithReAuth(
                request.toOkHttpRequest(oneShot = !read),
                followRedirects = read,
                accountEpoch = accountEpoch,
                replayOnAuthFailure = read,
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
