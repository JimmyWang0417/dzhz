package com.xjtu.toolbox.calendar

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.platform.keyValueStore
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.takeFrom

/** 教务处发布的整学年校历原图。 */
data class SchoolCalendarImage(val year: String?, val url: String) {
    val label: String get() = if (year != null) NetworkStrings.current.calendarYearLabel(year) else NetworkStrings.current.calendarDefaultLabel
    val fileName: String
        get() = NetworkStrings.current.calendarFileName(year ?: NetworkStrings.current.calendarUnknownYear, url.substringBefore('?').substringAfterLast('.').lowercase())
    val mimeType: String get() = if (url.substringBefore('?').endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"
}

/**
 * 教务处「校历」页上各学年的原图。解析规则参照 XJTUToolBox 的 jwxt/calendar.py：
 * 每张校历是 `<a href="原图"><img …></a>`，按学年倒序排列；页面里混着 http 的旧链接，统一升到 https。
 */
object SchoolCalendarImages {
    const val PAGE_URL = "https://dean.xjtu.edu.cn/xxfw/xl.htm"
    private const val LIST_KEY = "image_list"
    private val IMAGE_PATH = Regex("""\.(?:jpe?g|png)$""", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("""(\d{4})-(\d{4})""")

    private fun store() = keyValueStore("school_calendar_image")

    /** 空响应保留上次的列表。 */
    fun rememberImages(images: List<SchoolCalendarImage>) {
        if (images.isNotEmpty()) store().putString(LIST_KEY, images.joinToString("\n") { "${it.year.orEmpty()}\t${it.url}" })
    }

    fun cachedImages(): List<SchoolCalendarImage> =
        store().getString(LIST_KEY).orEmpty().lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 2) return@mapNotNull null
            val url = imageUrl(parts[1]) ?: return@mapNotNull null
            SchoolCalendarImage(parts[0].takeIf(YEAR::matches), url)
        }.toList()

    /** 只取包含缩略图的锚点，按教务处页面的顺序去重。 */
    fun parse(html: String): List<SchoolCalendarImage> {
        val seen = HashSet<String>()
        val images = HtmlDom.parseDocument(html).elements().mapNotNull { anchor ->
            if (anchor.tag != "a" || anchor.selectFirst("img") == null) return@mapNotNull null
            val href = anchor.attr("href")
            // 取不了的原图也占一位，不然后面没标学年的会跟着错一年
            val url = imageUrl(href) ?: href.takeIf { IMAGE_PATH.containsMatchIn(it.substringBefore('#').substringBefore('?')) }?.let { "" }
                ?: return@mapNotNull null
            if (!seen.add(url.ifEmpty { href.trim().substringBefore('#') })) return@mapNotNull null
            val name = url.ifEmpty { href }.substringBefore('?').substringAfterLast('/')
            val year = YEAR.find(anchor.attr("title")) ?: YEAR.find(name)
            SchoolCalendarImage(year?.value, url)
        }.toList()
        return inferYears(images).filter { it.url.isNotEmpty() }
    }

    fun imageUrl(value: String): String? {
        val raw = value.trim()
        if (raw.isEmpty() || raw.any { it == '\\' || it.isISOControl() }) return null
        val url = runCatching { URLBuilder(PAGE_URL).takeFrom(raw).build() }.getOrNull() ?: return null
        if (!url.isCalendarOrigin() || !IMAGE_PATH.containsMatchIn(url.encodedPath)) return null
        return URLBuilder().takeFrom(url).apply {
            protocol = URLProtocol.HTTPS
            port = 443
            host = host.lowercase()
            fragment = ""
            // 网站群有时按 /xxfw 的上一级写相对地址，多出来的 `..` 要消掉
            val segments = ArrayDeque<String>()
            for (part in encodedPath.split('/').drop(1)) when (part) {
                "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeLast() else Unit
                else -> segments.addLast(part)
            }
            encodedPath = segments.joinToString("/", prefix = "/")
        }.buildString()
    }

    private fun Url.isCalendarOrigin(): Boolean =
        host.lowercase().let { it == "xjtu.edu.cn" || it.endsWith(".xjtu.edu.cn") } && user == null && password == null &&
            (protocol == URLProtocol.HTTP && port == 80 || protocol == URLProtocol.HTTPS && port == 443)

    /** 预览图的采样倍数：原图约 4600×2000，全尺寸解码要 30 多 MB。保存用的仍是原图。 */
    fun previewSample(longestSide: Int): Int {
        var sample = 1
        while (longestSide / (sample * 2) >= 2400) sample *= 2
        return sample
    }

    /** 页面按学年倒序，以最近的已知学年补齐相邻的未标注图片。 */
    fun inferYears(images: List<SchoolCalendarImage>): List<SchoolCalendarImage> {
        fun shift(year: String, delta: Int): String {
            val (a, b) = year.split("-").map { it.toInt() + delta }
            return "$a-$b"
        }
        val years = images.map { it.year }.toMutableList()
        var expected: String? = null
        for (i in years.indices) {
            if (years[i] == null) years[i] = expected
            expected = years[i]?.let { shift(it, -1) }
        }
        val firstKnown = years.indexOfFirst { it != null }
        if (firstKnown > 0) {
            for (i in firstKnown - 1 downTo 0) years[i] = shift(years[i + 1]!!, 1)
        }
        return images.mapIndexed { i, image -> image.copy(year = years[i]) }
    }
}
