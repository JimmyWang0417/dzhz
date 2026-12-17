package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** SiteSession supplies the per-account transport for the shared fitness score source. */
class FitnessApi(private val site: SiteSession) : FitnessSource {
    private val source = FitnessScoreSource { path, fields, legacy ->
        val referer = site.localToken["referer_url"] ?: FitnessProtocol.H5_HOME_URL
        if (FitnessProtocol.sessionFromTokens(site.localToken) == null) {
            throw AuthExpiredException("体测查询", "体测会话未初始化")
        }
        if (!legacy) {
            val extra = if (path == "fitness/fitnessYear") mapOf("from" to 1) else fields
            FitnessProtocol.postEncrypted(site, path, extra, referer)
        } else {
            val request = FitnessWire.formRequest(path, fields.toList(), legacy = true, referer = referer)
            site.executeWithReAuth(request.toFitnessRequest()).use {
                FitnessWire.checkNotServerError(it.code)
                if (!it.isSuccessful) throw RuntimeException("体测服务响应 ${it.code}")
                it.body.string()
            }
        }
    }

    override suspend fun years() = withContext(Dispatchers.IO) { source.years() }
    override suspend fun score(yearNum: String) = withContext(Dispatchers.IO) { source.score(yearNum) }
}
