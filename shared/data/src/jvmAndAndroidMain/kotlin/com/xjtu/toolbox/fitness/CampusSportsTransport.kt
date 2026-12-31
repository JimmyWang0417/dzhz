// l10n-ignore-file
package com.xjtu.toolbox.fitness

import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.RequestBody
import okio.BufferedSink

/** OkHttp 自动后续请求不得重放写操作，即使收到 Retry-After: 0 也不例外。 */
internal class SportsWriteBody(internal val delegate: RequestBody) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    override fun isOneShot() = true
}

internal class CampusSportsHttp(private val site: SiteSession) : CampusSportsTransport {
    override suspend fun moduleUrl(module: SportsFitnessModule): String {
        return site.whileOpen { FitnessProtocol.buildModuleUrl(site.localToken.toMap(), module.url) }
    }

    override suspend fun request(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement = site.whileOpen {
        withContext(Dispatchers.IO) {
            val loginEpoch = site.loginEpoch
            try {
                execute(path, fields, legacy, write)
            } catch (e: AuthExpiredException) {
                if (write) throw e
                site.ensureLogin(force = true, staleEpoch = loginEpoch)
                // 使用新令牌重新构建加密载荷，绝不重放旧密文。
                execute(path, fields, legacy, write = false)
            }
        }
    }

    private suspend fun execute(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement {
        val client = site.client
        val tokens = site.localToken.toMap()
        val request = sportsRequest(tokens, path, fields, legacy).toFitnessRequest(write)
        // 报名与预约请求绝不在登录后自动重试、跟随重定向或重放；查询的认证恢复在上层完成，重新登录后会重建该请求。
        val sender = if (!write) client else client.newBuilder().retryOnConnectionFailure(false)
            .followRedirects(false).followSslRedirects(false).build()
        val call = sender.newCall(site.decorateRequest(request.newBuilder()).build())
        // 加密请求要一会儿，期间切了账号就不发了
        currentCoroutineContext().ensureActive()
        val response = try {
            call.execute()
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            if (write) throw SportsWriteUncertainException(e)
            throw e
        }
        response.use {
            val text = try {
                it.body.string()
            } catch (e: java.io.IOException) {
                if (write) throw SportsWriteUncertainException(e)
                throw e
            }
            if (site.isAuthFailureResponse(it, text) || sportsAuthFailure(text)) {
                throw AuthExpiredException("校园体育")
            }
            if (!it.isSuccessful) {
                if (write) throw SportsWriteUncertainException(java.io.IOException("HTTP ${it.code}"))
                FitnessProtocol.checkNotServerError(it.code)
                throw CampusSportsFailure("学校体育服务响应 ${it.code}")
            }
            return try {
                decodeSportsResponse(text, requireAcknowledgement = write,
                    keepEnvelope = path == FitnessEndpoint.GRADUATION.path)
            } catch (e: CampusSportsFailure) {
                throw e
            } catch (e: Exception) {
                if (write) throw SportsWriteUncertainException(e)
                throw CampusSportsFailure("学校体育服务返回的数据无法解析")
            }
        }
    }
}
