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

internal fun KtorAccounts.textbooks(epoch: Long, decode: (ByteArray) -> String): JiaocaiSource {
    val api = JiaocaiApiCore(textbookReader(epoch, decode))
    return object : JiaocaiSource {
        override suspend fun search(keyword: String) = api.search(keyword)
        override suspend fun fetchSsno(book: JiaocaiBook) = api.fetchSsno(book)
    }
}

internal fun KtorAccounts.textbookLibrary(
    epoch: Long,
    accountId: String,
    disk: Jiaocai1PageDisk,
    unwrapVpn: (String) -> String?,
    decode: (ByteArray) -> String,
): Jiaocai1Source {
    // All library surfaces share the same in-flight book open for this account generation.
    val api = Jiaocai1ApiCore(textbookReader(epoch, decode),
        legacyReaderBase = Jiaocai1ApiCore.LEGACY_BASE, session = this to epoch)
    val images = TextbookImages { url, headers, cover ->
        val logical = Url(unwrapVpn(url) ?: url)
        require(logical.host.equals(Jiaocai1ApiCore.HOST, ignoreCase = true))
        val target = if (logical.protocol == URLProtocol.HTTP && logical.port == 80) {
            URLBuilder(logical).apply { protocol = URLProtocol.HTTPS; port = 443 }.buildString()
        } else logical.toString()
        val response = withTextbookAccount(epoch) { owner ->
            owner.textbookRequest(CasRequest(target, headers), followRedirects = !cover, sameOriginOnly = true)
        }
        TextbookImage(response.code, response.requestUrl.toString(), response.content, response.headers[HttpHeaders.Location])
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
