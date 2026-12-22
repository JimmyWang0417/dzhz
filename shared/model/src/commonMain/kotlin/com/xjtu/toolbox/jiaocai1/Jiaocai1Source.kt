package com.xjtu.toolbox.jiaocai1

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 教材全文库的取数与页加载端口。 */
interface Jiaocai1Source : Jiaocai1PageBytes {
    /** 四级中图法分类树，返回顶层节点。 */
    suspend fun classifyTree(): List<Jiaocai1Category>

    /** 检索。 */
    suspend fun search(
        keyword: String,
        field: Jiaocai1SearchField,
        cls: String,
        page: Int,
    ): Jiaocai1SearchResult

    /** 用 [ssno] 换阅读句柄；打不开（没有开放全文 / 令牌过期）返回 null。 */
    suspend fun openBook(ssno: String): Jiaocai1BookHandle?

}

/** 页字节那一半（取图 + 磁盘缓存 + 预取窗口） */
interface Jiaocai1PageBytes {

    /** 取一页的原始字节（实现方包住磁盘缓存与并发闸门）。 */
    suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray?

    /** 取封面字节（书架与检索结果的小图）；[url] 为空或取不到返回 null。 */
    suspend fun coverBytes(url: String): ByteArray?

    /** 本地缓存的首页字节，无缓存返回 null，不联网。 */
    suspend fun cachedFirstPageBytes(ssno: String): ByteArray? = null

    /** 设置预取窗口：以 [center] 为中心 ±2 页，窗口外的预取任务取消。 */
    fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int)

    /** 把一本书的本地页缓存整本丢掉；只删能重新取回的派生数据。 */
    suspend fun evictBook(ssno: String)

    /**
     * 书架里确认「移出」时调：连同取不回来的本地原件一起删，再用 [deleteRow] 删书架行。
     * 原件没删掉返回 false，行也不删。
     */
    suspend fun removeBook(ssno: String, deleteRow: suspend () -> Unit): Boolean {
        evictBook(ssno)
        deleteRow()
        return true
    }

    /** 离开阅读器时收尾（取消预取作用域）。 */
    fun closePages()
}

/** 单页渲染或读取失败时沿用阅读器的空页重试，预取也不应打断整本书。翻页取消仍交给调用方。 */
suspend fun Jiaocai1PageBytes.pageBytesOrNull(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? =
    try {
        pageBytes(handle, page)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }
