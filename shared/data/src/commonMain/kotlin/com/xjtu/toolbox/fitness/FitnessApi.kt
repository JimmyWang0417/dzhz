package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** SiteSession supplies the per-account transport for the shared fitness score source. */
class FitnessApi(private val site: SiteSession) : FitnessSource {
    private val source = FitnessScoreSource { path, fields, legacy ->
        val referer = site.localToken["referer_url"] ?: FitnessProtocol.H5_HOME_URL
        val session = FitnessProtocol.sessionFromTokens(site.localToken)
            ?: throw AuthExpiredException("体测查询", "体测会话未初始化")
        val request = FitnessWire.scoreRequest(session, referer, path, fields, legacy)
        site.executeWithReAuth(request.toFitnessRequest()).use {
            FitnessWire.checkNotServerError(it.code)
            if (!it.isSuccessful) throw RuntimeException("体测服务响应 ${it.code}")
            it.body.string()
        }
    }

    override suspend fun years() = withContext(Dispatchers.IO) { source.years() }
    override suspend fun score(yearNum: String) = withContext(Dispatchers.IO) { source.score(yearNum) }
}
