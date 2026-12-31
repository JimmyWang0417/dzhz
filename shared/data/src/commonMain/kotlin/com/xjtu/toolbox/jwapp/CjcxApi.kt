// l10n-ignore-file
package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.safeDouble
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.stringValue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonObject
import kotlin.concurrent.Volatile
import kotlin.time.Clock

private const val TAG = "CjcxApi"
private const val PAGE_SIZE = 100
private const val MAX_PAGES = 50
private const val SESSION_TTL_MS = 5 * 60 * 1000L
private const val VALID_SCORE_QUERY =
    """[{"name":"SFYX","caption":"是否有效","linkOpt":"AND","builderList":"cbl_m_List","builder":"m_value_equal","value":"1","value_display":"是"}]"""

/**
 * 通过教务会话发送请求并返回响应文本。表单值未编码，发送端负责表单编码。
 * [form] 为 null 时发送应用初始化 GET，可关闭正文并返回空串。
 * [form] 非 null 时发送 POST，发送端在 HTTP 非成功状态时抛错，否则返回正文。
 */
internal fun interface CjcxRequest {
    suspend fun request(url: String, form: Map<String, String>?, headers: Map<String, String>): String
}

/** JWXT 的精确总评与绩点查询，每个实例绑定一个教务会话。 */
class CjcxApi internal constructor(private val request: CjcxRequest) {
    constructor(site: SiteChannel) : this(CjcxRequest { url, form, headers ->
        val reply = site.read(CasRequest(url, headers, form?.toList()))
        if (form != null && !reply.isSuccessful) throw RuntimeException("xscjcx.do HTTP ${reply.code}")
        reply.text
    })

    private val formHeaders = mapOf(
        "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
        CasRequest.AJAX_HEADER,
    )

    @Volatile private var lastSessionTime = 0L

    private suspend fun ensureSession() {
        val now = Clock.System.now().toEpochMilliseconds()
        if (now - lastSessionTime < SESSION_TTL_MS) return
        // 预热失败不代表成绩查不到，照常往下查，下次再预热
        try {
            request.request(JwxtEndpoint.SCORES_INDEX.url, form = null, headers = emptyMap())
            lastSessionTime = now
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountSwitchedException) {
            throw e
        } catch (e: Exception) {
            Log.w("CjcxApi", "session init: ${e.message}")
        }
    }

    internal fun invalidate() { lastSessionTime = 0L }

    /** 获取全部有效成绩（自动分页） */
    suspend fun getAllScores(): List<CjcxScore> = try {
        ensureSession()
        queryPages()
    } catch (failure: Exception) {
        invalidate()
        throw failure
    }

    private suspend fun queryPages(): List<CjcxScore> {
        val all = mutableListOf<CjcxScore>()
        var page = 1

        while (true) {
            val body = request.request(
                JwxtEndpoint.SCORES.url,
                form = mapOf(
                    "querySetting" to VALID_SCORE_QUERY,
                    "pageSize" to PAGE_SIZE.toString(),
                    "pageNumber" to page.toString(),
                ),
                headers = formHeaders,
            )
            val root = body.safeParseJsonObject()
            if (root.get("code")?.stringValue != "0") {
                throw RuntimeException("xscjcx.do 业务错误: ${root.get("code")}")
            }

            val xscjcx = root.requireObj("datas").requireObj("xscjcx")
            val totalSize = xscjcx.get("totalSize").intValue
            val rows = xscjcx.requireArr("rows")

            for (el in rows) {
                val o = el.jsonObject
                all.add(CjcxScore(
                    courseName = o.get("KCM").safeString(),
                    termCode = o.get("XNXQDM").safeString(),
                    zcj = o.get("ZCJ").safeDouble(),
                    xfjd = o.get("XFJD").safeDouble(),
                    xf = o.get("XF").safeDouble(),
                    djcjlxdm = o.get("DJCJLXDM").safeString(),
                    djcjmc = o.get("DJCJMC").safeStringOrNull()?.takeIf { it.isNotBlank() },
                    pscj = o.get("PSCJ").safeDouble(-999.0).takeIf { it > -100 },
                    pscjxs = o.get("PSCJXS").safeStringOrNull()?.takeIf { it.isNotBlank() && it != "0" },
                    qmcj = o.get("QMCJ").safeDouble(-999.0).takeIf { it > -100 },
                    qmcjxs = o.get("QMCJXS").safeStringOrNull()?.takeIf { it.isNotBlank() && it != "0" },
                    kch = o.get("KCH").safeString(),
                    jxbid = o.get("JXBID").safeString(),
                    passFlag = o.get("SFJG").safeString() == "1",
                    examProp = o.get("CXCKDM_DISPLAY").safeString(),
                    kclbdm = o.get("KCLBDM_DISPLAY").safeString(),
                ))
            }

            if (all.size >= totalSize || rows.size < PAGE_SIZE) break
            page++
            if (page > MAX_PAGES) break // 安全上限，防止服务端异常导致无限分页
        }

        Log.d(TAG, "获取 ${all.size} 门精确成绩")
        return all
    }
}
