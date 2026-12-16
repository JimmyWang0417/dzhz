package com.xjtu.toolbox.util

import io.github.xjtudzhz.pinyin.PinyinSearch

/**
 * 搜索框的过滤加排序：[fields] 里任一段被 [query] 搜到就留下（原文、全拼、首字母都算），
 * 按「原文包含 < 全拼 < 首字母」排，同一档保持原顺序。
 *
 * [fields] 只放名称、标题、电话这类短字段；正文、描述用 `contains`（长文里拼音前缀几乎处处命中）。
 * 查询为空白时返回空列表：空查询该显示什么（全部、分类、最近）由调用方决定。
 */
fun <T> Iterable<T>.searchRanked(query: String, fields: (T) -> List<String>): List<T> =
    mapNotNull { item -> PinyinSearch.bestMatch(fields(item), query)?.let { kind -> item to kind } }
        .sortedBy { (_, kind) -> kind }
        .map { (item, _) -> item }
