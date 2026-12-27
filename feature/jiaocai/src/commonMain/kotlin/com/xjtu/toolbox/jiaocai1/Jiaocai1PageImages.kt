package com.xjtu.toolbox.jiaocai1

import androidx.compose.ui.graphics.ImageBitmap
import io.github.dzhz.ui.platform.BitmapLruCache
import io.github.dzhz.ui.platform.decodeImageForWidth

/** 解码档位：屏上看的那一档 / 放大后更清楚的那一档。 */
enum class Jiaocai1DecodeTier { SCREEN, DETAIL }

/**
 * 教材页面的解码后位图缓存。字节由 [source] 取，解码在后台线程按目标宽度降采样（[decodeImageForWidth]），
 * 翻页、放大切高清档时主线程不做解码；缓存只在主线程读写（见 [BitmapLruCache]）。
 */
class Jiaocai1PageImages(private val source: Jiaocai1Source) {

    private val images = BitmapLruCache()

    /** 取不到封面的 URL：记住它们，别每帧重试。 */
    private val coverMisses = mutableSetOf<String>()

    /** 取一页并解成可画的位图；失败返回 null。 */
    suspend fun load(
        handle: Jiaocai1BookHandle,
        page: Jiaocai1Page,
        targetWidthPx: Int,
        tier: Jiaocai1DecodeTier = Jiaocai1DecodeTier.SCREEN,
    ): ImageBitmap? {
        val memKey = "${handle.ssno}/${page.fileName}@$targetWidthPx/$tier"
        images[memKey]?.let { return it }
        val bytes = source.pageBytesOrNull(handle, page) ?: return null
        return decodeInto(memKey, bytes, targetWidthPx, tier)
    }

    /** 取封面并解成可画的位图；[url] 为空、取不到、或不是图片都返回 null。 */
    suspend fun loadCover(url: String, targetWidthPx: Int): ImageBitmap? {
        if (url.isBlank()) return null
        val memKey = "cover:$url@$targetWidthPx"
        images[memKey]?.let { return it }
        if (url in coverMisses) return null
        val bytes = source.coverBytes(url)
        if (bytes == null) {
            coverMisses.add(url)
            return null
        }
        return decodeInto(memKey, bytes, targetWidthPx, Jiaocai1DecodeTier.SCREEN)
    }

    /** 没有封面地址时退而取本地缓存的首页；没缓存返回 null。 */
    suspend fun loadFirstPage(ssno: String, targetWidthPx: Int): ImageBitmap? {
        val memKey = "first:$ssno@$targetWidthPx"
        images[memKey]?.let { return it }
        val bytes = source.cachedFirstPageBytes(ssno) ?: return null
        return decodeInto(memKey, bytes, targetWidthPx, Jiaocai1DecodeTier.SCREEN)
    }

    /** 预取窗口转发（屏滚动时调；见 [Jiaocai1Source.prefetchWindow]）。 */
    fun setPrefetchWindow(handle: Jiaocai1BookHandle, center: Int) = source.prefetchWindow(handle, center)

    private suspend fun decodeInto(
        memKey: String,
        raw: ByteArray,
        targetWidthPx: Int,
        tier: Jiaocai1DecodeTier,
    ): ImageBitmap? {
        val want = when (tier) {
            Jiaocai1DecodeTier.SCREEN -> targetWidthPx
            Jiaocai1DecodeTier.DETAIL -> (targetWidthPx * 2).coerceAtLeast(targetWidthPx)
        }
        val decoded = decodeImageForWidth(raw, want, halveSample = tier == Jiaocai1DecodeTier.DETAIL) ?: return null
        images[memKey] = decoded
        return decoded
    }

    /** 清空内存缓存（移出书架、令牌过期重新打开书时调）。 */
    fun clear() {
        images.clear()
        coverMisses.clear()
    }
}
