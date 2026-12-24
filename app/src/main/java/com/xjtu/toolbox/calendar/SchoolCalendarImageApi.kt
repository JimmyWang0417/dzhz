package com.xjtu.toolbox.calendar

import com.xjtu.toolbox.util.toHex
import android.content.Context
import com.xjtu.toolbox.notification.XjtuSiteFetcher
import java.io.File
import java.security.MessageDigest

/**
 * 教务处「校历」页（dean.xjtu.edu.cn/xxfw/xl.htm）上各学年的校历原图。
 *
 * 结构化的学期、假期数据仍来自 workflow 接口（[SchoolCalendarApi]）；这里补的是教务处
 * 正式发布的那张整学年校历图，方便对照、放大、存到手机。页面解析在公共层 [SchoolCalendarImages]，
 * 这里只管过人机验证取页面、把原图存在本机。
 */
class SchoolCalendarImageApi(context: Context) {
    private val cacheDir = File(context.applicationContext.cacheDir, "school_calendar").apply { mkdirs() }

    /** 上次拿到的图片列表（#948）：进页面先按它出卡片，不等教务处页面。 */
    fun cachedImages(): List<SchoolCalendarImage> = SchoolCalendarImages.cachedImages()

    /** 联网取一遍并存下，新学年在前。 */
    fun refreshImages(): List<SchoolCalendarImage> =
        SchoolCalendarImages.parse(XjtuSiteFetcher.document(SchoolCalendarImages.PAGE_URL).outerHtml())
            .also(SchoolCalendarImages::rememberImages)

    /** 这张图已经在本机：读它不用联网，界面可以直接显示、不播加载动画。 */
    fun isCached(image: SchoolCalendarImage): Boolean = File(cacheDir, sha256(image.url)).let { it.isFile && it.length() > 0 }

    /** 原图字节。同一地址的图片缓存在 cacheDir，教务处换图会换文件名，不用担心过期。 */
    fun getImageBytes(image: SchoolCalendarImage): ByteArray {
        val file = File(cacheDir, sha256(image.url))
        if (file.isFile && file.length() > 0) return file.readBytes()
        val bytes = XjtuSiteFetcher.bytes(image.url, referer = SchoolCalendarImages.PAGE_URL)
        runCatching {
            val tmp = File(cacheDir, "${file.name}.tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(file)
        }
        return bytes
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).toHex()
}
