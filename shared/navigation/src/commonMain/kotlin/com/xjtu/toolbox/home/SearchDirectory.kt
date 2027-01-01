package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.searchRanked

/**
 * 一个功能自己的目录：给首页搜索的词，返回几条结果。由功能实现、外壳注册，首页不知道各处怎么查。
 * 只查手上已有的，不发请求；没有就返回空。
 */
interface SearchDirectory {
    /** 结果是哪个功能的，决定图标和配色。 */
    val owner: AppRoute
    val title: String

    /** [subject] 已经去掉「在哪」「电话」这类问法，见 [SearchWords.subjectOf]。 */
    suspend fun find(subject: String): List<DirectoryHit>
}

/**
 * 点了打开 [route]，没有的打开 [link]（`tel:` 是拨号）。
 * [lastResort] 是本机没有目录、要点进去才查得到的，别的都没找到时才出。
 */
class DirectoryHit(val title: String, val note: String, val route: AppRoute? = null, val link: String? = null, val lastResort: Boolean = false)

/** 按名字找；整句里带着名字的也算，取最长的。 */
fun <T> Iterable<T>.searchNamed(subject: String, names: (T) -> List<String>): List<T> = searchRanked(subject, names).ifEmpty {
    mapNotNull { item -> names(item).filter { it.length >= 3 && subject.contains(it, ignoreCase = true) }.maxOfOrNull { it.length }?.let { item to it } }
        .sortedByDescending { it.second }.map { it.first }
}
