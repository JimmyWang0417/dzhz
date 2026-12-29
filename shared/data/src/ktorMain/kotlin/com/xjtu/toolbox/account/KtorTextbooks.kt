// l10n-ignore-file
package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.TextbookRequest
import com.xjtu.toolbox.jiaocai.JiaocaiApiCore
import com.xjtu.toolbox.jiaocai.JiaocaiBook
import com.xjtu.toolbox.jiaocai.JiaocaiSource
import com.xjtu.toolbox.jiaocai1.Jiaocai1ApiCore
import com.xjtu.toolbox.jiaocai1.Jiaocai1BookHandle
import com.xjtu.toolbox.jiaocai1.Jiaocai1Page
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageLoaderCore
import com.xjtu.toolbox.jiaocai1.Jiaocai1SearchField
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.jiaocai1.TextbookImage
import com.xjtu.toolbox.jiaocai1.TextbookImages
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException

/** 基于当前 [CampusSession] 构建教材中心数据源。 */
internal fun CampusSession.textbooks(decode: (ByteArray) -> String): JiaocaiSource {
    val api = JiaocaiApiCore(textbookReader(decode))
    return object : JiaocaiSource {
        override suspend fun search(keyword: String) = api.search(keyword)
        override suspend fun fetchSsno(book: JiaocaiBook) = api.fetchSsno(book)
    }
}

/** 基于当前 [CampusSession] 构建教材全文库数据源与分页加载器。 */
internal fun CampusSession.textbookLibrary(
    disk: Jiaocai1PageDisk,
    unwrapVpn: (String) -> String?,
    isCurrent: () -> Boolean,
    decode: (ByteArray) -> String,
): Jiaocai1Source {
    // 同一账号会话下复用进行中的开书请求，避免重复握手。
    val api = Jiaocai1ApiCore(
        textbookReader(decode),
        legacyReaderBase = Jiaocai1ApiCore.LEGACY_BASE,
        session = this,
    )
    val images = TextbookImages { url, headers, cover -> fetchTextbookImage(url, headers, cover, unwrapVpn) }
    val pages = Jiaocai1PageLoaderCore(images, disk, unwrapVpn)
    return object : Jiaocai1Source {
        override suspend fun classifyTree() = api.classifyTree()
        override suspend fun search(keyword: String, field: Jiaocai1SearchField, cls: String, page: Int) =
            api.search(keyword, field, cls, page)
        override suspend fun openBook(ssno: String) = api.openBook(ssno)
        override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page) =
            inTextbookSession { pages.pageBytes(handle, page) }
        override suspend fun coverBytes(url: String) = pages.coverBytes(url)
        override suspend fun cachedFirstPageBytes(ssno: String) =
            inTextbookSession { pages.cachedFirstPageBytes(ssno) }
        override suspend fun evictBook(ssno: String) =
            inTextbookSession { pages.evictBook(ssno) }
        override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {
            if (isCurrent()) pages.prefetchWindow(handle, center)
        }
        override fun closePages() = pages.closePages()
    }
}

private suspend fun CampusSession.fetchTextbookImage(
    url: String,
    headers: Map<String, String>,
    cover: Boolean,
    unwrapVpn: (String) -> String?,
): TextbookImage {
    val logical = Url(unwrapVpn(url) ?: url)
    require(logical.host.equals(Jiaocai1ApiCore.HOST, ignoreCase = true))
    val target = if (logical.protocol == URLProtocol.HTTP && logical.port == 80) {
        URLBuilder(logical).apply {
            protocol = URLProtocol.HTTPS
            port = 443
        }.buildString()
    } else logical.toString()
    val response = inTextbookSession {
        textbookRequest(CasRequest(target, headers), followRedirects = !cover, sameOriginOnly = true)
    }
    return TextbookImage(response.code, response.requestUrl.toString(), response.content, response.headers[HttpHeaders.Location])
}

private fun CampusSession.textbookReader(decode: (ByteArray) -> String) =
    TextbookRequest { url, headers, form ->
        inTextbookSession {
            val response = textbookRequest(CasRequest(url, headers, form))
            if (response.code !in 200..299) throw CampusHttpError(response.code)
            decode(response.content)
        }
    }

private suspend fun <T> CampusSession.inTextbookSession(call: suspend () -> T): T =
    try {
        inSession { call() }
    } catch (switched: AccountSwitchedException) {
        throw CancellationException("账号已切换", switched)
    }

/** 基于 [KtorAccounts] 与会话代次构建教材中心数据源。 */
internal fun KtorAccounts.textbooks(epoch: Long, decode: (ByteArray) -> String): JiaocaiSource {
    val api = JiaocaiApiCore(textbookReader(epoch, decode))
    return object : JiaocaiSource {
        override suspend fun search(keyword: String) = api.search(keyword)
        override suspend fun fetchSsno(book: JiaocaiBook) = api.fetchSsno(book)
    }
}

/** 基于 [KtorAccounts] 与会话代次构建教材全文库数据源与分页加载器。 */
internal fun KtorAccounts.textbookLibrary(
    epoch: Long,
    accountId: String,
    disk: Jiaocai1PageDisk,
    unwrapVpn: (String) -> String?,
    decode: (ByteArray) -> String,
): Jiaocai1Source {
    // 同一账号会话代次下复用进行中的开书请求，避免重复握手。
    val api = Jiaocai1ApiCore(
        textbookReader(epoch, decode),
        legacyReaderBase = Jiaocai1ApiCore.LEGACY_BASE,
        session = this to epoch,
    )
    val images = TextbookImages { url, headers, cover ->
        withTextbookAccount(epoch) { owner ->
            owner.fetchTextbookImage(url, headers, cover, unwrapVpn)
        }
    }
    val pages = Jiaocai1PageLoaderCore(images, disk, unwrapVpn)
    return object : Jiaocai1Source {
        override suspend fun classifyTree() = api.classifyTree()
        override suspend fun search(keyword: String, field: Jiaocai1SearchField, cls: String, page: Int) =
            api.search(keyword, field, cls, page)
        override suspend fun openBook(ssno: String) = api.openBook(ssno)
        override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page) =
            withTextbookAccount(epoch) { pages.pageBytes(handle, page) }
        override suspend fun coverBytes(url: String) = pages.coverBytes(url)
        override suspend fun cachedFirstPageBytes(ssno: String) =
            withTextbookAccount(epoch) { pages.cachedFirstPageBytes(ssno) }
        override suspend fun evictBook(ssno: String) =
            withTextbookAccount(epoch) { pages.evictBook(ssno) }
        override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {
            if (ownsSession(epoch, accountId)) pages.prefetchWindow(handle, center)
        }
        override fun closePages() = pages.closePages()
    }
}

private fun KtorAccounts.textbookReader(epoch: Long, decode: (ByteArray) -> String) =
    TextbookRequest { url, headers, form ->
        withTextbookAccount(epoch) { owner ->
            val response = owner.textbookRequest(CasRequest(url, headers, form))
            if (response.code !in 200..299) throw CampusHttpError(response.code)
            decode(response.content)
        }
    }

private suspend fun <T> KtorAccounts.withTextbookAccount(epoch: Long, call: suspend (CampusSession) -> T): T =
    try {
        withAccount(epoch) { owner -> owner.inSession { call(owner) } }
    } catch (switched: AccountSwitchedException) {
        throw CancellationException("账号已切换", switched)
    }
