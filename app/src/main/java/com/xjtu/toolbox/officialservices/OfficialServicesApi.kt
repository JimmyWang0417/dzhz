package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.YwtbToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * 官方服务的一项服务。[url] 为空的是「专区」，点开看 [children]。
 * 地址原样保留：打开时由内置浏览器带着统一认证的 TGC 进去（登录态有效时免密），登录与回调全由网页自己完成。
 */
data class OfficialService(
    val id: String,
    val name: String,
    val url: String,
    val icon: String? = null,
    val department: String = "",
    val description: String = "",
    val contact: String = "",
    val clicks: Int = 0,
    /** 学校标成只能校内访问（`needLocalNetWork`）：校外要经 WebVPN 打开。 */
    val campusOnly: Boolean = false,
    val children: List<OfficialService> = emptyList(),
) {
    val isZone: Boolean get() = children.isNotEmpty()

    /** 内置浏览器打不开时的原因（点开前先在详情里给用户看）；能打开为 null。见 [officialOpenIssue]。 */
    val openIssue: String? get() = if (isZone) null else officialOpenIssue(url)

    /** 搜索框按这几段匹配（拼音、首字母都能搜），见 [com.xjtu.toolbox.util.searchRanked]。 */
    val searchFields: List<String> get() = listOf(name, department)
}

data class OfficialCategory(val name: String, val services: List<OfficialService>)

internal fun officialOpenIssue(
    url: String,
    cleartextAllowed: (host: String) -> Boolean = ::platformCleartextAllowed,
): String? = officialServiceOpenIssue(url, cleartextAllowed, ::parseAndroidOfficialServiceUrl)

internal fun parseAndroidOfficialServiceUrl(url: String): OfficialServiceUrl? =
    url.toHttpUrlOrNull()?.let { OfficialServiceUrl(it.scheme, it.host, it.encodedPath, it::queryParameter) }

internal fun platformCleartextAllowed(host: String): Boolean =
    android.security.NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(host)

/** APK 目录请求适配器：沿用站点会话的认证、重放与账号代数校验。 */
class OfficialServicesApi(private val site: SiteSession) {
    suspend fun fetchRaw(accountEpoch: Long): String {
        val subject = site.localToken["id_token"]?.let(YwtbToken::subject)
        val request = Request.Builder()
            .url(OfficialServicesQuery.URL)
            .apply { OfficialServicesQuery.headers(subject).forEach { (name, value) -> header(name, value) } }
            .post(OfficialServicesQuery.BODY.toRequestBody(OfficialServicesQuery.CONTENT_TYPE.toMediaType()))
            .build()
        val response = site.executeWithReAuth(request, accountEpoch = accountEpoch)
        return withContext(Dispatchers.IO) {
            response.use {
                val body = it.body?.string().orEmpty()
                if (!it.isSuccessful) throw IOException(AppStrings.current.officialLoadFailedHttp(it.code))
                body
            }
        }
    }

    companion object {
        const val CACHE_KEY = OfficialServicesQuery.CACHE_KEY

        fun parse(raw: String): List<OfficialCategory> = OfficialServicesQuery.parse(raw).map { group ->
            OfficialCategory(group.name, group.services.map { it.toLegacyService() })
        }

        private fun OfficialServiceEntry.toLegacyService(): OfficialService = OfficialService(
            id, name, url, icon, department, description, contact, clicks, campusOnly,
            children.map { it.toLegacyService() },
        )
    }
}
