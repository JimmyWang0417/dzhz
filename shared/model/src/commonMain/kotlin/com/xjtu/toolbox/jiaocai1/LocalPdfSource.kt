package com.xjtu.toolbox.jiaocai1

/**
 * 本地 PDF 的取数与页渲染端口（#548）。
 *
 * 与 [Jiaocai1Source] 共用同一套页图加载与阅读器管线：本地 PDF 使用 `local:<id>` 作为 `ssno`。
 */
interface LocalPdfBookStore : Jiaocai1PageBytes {
    suspend fun openBook(ssno: String): Jiaocai1BookHandle?
}

/** 没有账号时用到了要登录的那一半（检索、分类）。 */
class Jiaocai1SignedOutException : Exception("登录后才能检索教材"), com.xjtu.toolbox.error.UserFacingFailure

/**
 * 组合远程全文库与本地 PDF：以 `local:` 开头的书号走 [localPdf]，其余转发给 [delegate]。
 *
 * [delegate] 可为 null：离线打开本地书架中的 PDF 时不需要远程会话。
 */
class LocalPdfJiaocai1Source(
    private val delegate: Jiaocai1Source?,
    private val localPdf: LocalPdfBookStore,
) : Jiaocai1Source {

    override suspend fun classifyTree(): List<Jiaocai1Category> =
        (delegate ?: throw Jiaocai1SignedOutException()).classifyTree()

    override suspend fun search(
        keyword: String,
        field: Jiaocai1SearchField,
        cls: String,
        page: Int,
    ): Jiaocai1SearchResult = (delegate ?: throw Jiaocai1SignedOutException()).search(keyword, field, cls, page)

    override suspend fun openBook(ssno: String): Jiaocai1BookHandle? =
        if (isLocalPdfSsno(ssno)) localPdf.openBook(ssno) else delegate?.openBook(ssno)

    override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
        if (isLocalPdfSsno(handle.ssno)) localPdf.pageBytes(handle, page) else delegate?.pageBytes(handle, page)

    override suspend fun coverBytes(url: String): ByteArray? =
        delegate?.coverBytes(url)

    override suspend fun cachedFirstPageBytes(ssno: String): ByteArray? =
        if (isLocalPdfSsno(ssno)) localPdf.cachedFirstPageBytes(ssno) else delegate?.cachedFirstPageBytes(ssno)

    override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) {
        if (isLocalPdfSsno(handle.ssno)) localPdf.prefetchWindow(handle, center)
        else delegate?.prefetchWindow(handle, center)
    }

    override suspend fun evictBook(ssno: String) {
        if (isLocalPdfSsno(ssno)) localPdf.evictBook(ssno) else delegate?.evictBook(ssno)
    }

    override suspend fun removeBook(ssno: String, deleteRow: suspend () -> Unit): Boolean =
        if (isLocalPdfSsno(ssno)) localPdf.removeBook(ssno, deleteRow) else delegate?.removeBook(ssno, deleteRow) ?: false

    override fun closePages() {
        localPdf.closePages()
        delegate?.closePages()
    }
}
