package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.webvpn.WebVpnUtil
import okhttp3.Request
import java.io.File
import kotlinx.io.files.Path

class Jiaocai1PageLoader(
    site: SiteSession,
    cacheRoot: File,
) : Jiaocai1PageBytes by Jiaocai1PageLoaderCore(
    images = TextbookImages { url, headers, cover ->
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
        }.build()
        site.executeWithReAuth(request, followRedirects = !cover).use { response ->
            TextbookImage(response.code, response.request.url.toString(),
                if (response.isSuccessful) response.body.bytes() else null, response.header("Location"))
        }
    },
    disk = Jiaocai1PageDisk({ Path(cacheRoot.path, "jiaocai1") }) { File(it.toString()).lastModified() },
    unwrapVpn = WebVpnUtil::getOriginalUrl,
)

internal fun resolveCoverRedirect(base: String, location: String): String? =
    resolveTextbookCoverRedirect(base, location, WebVpnUtil::getOriginalUrl)
