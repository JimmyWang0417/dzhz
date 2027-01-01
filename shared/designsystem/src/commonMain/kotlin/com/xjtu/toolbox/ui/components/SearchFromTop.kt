package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.dzhz.ui.lists.KeepTopOnInsert

/**
 * 边输入边出结果的列表从哪儿看起：搜索词 [query] 变了就从顶部开始；同一个词的结果 [results] 陆续到达时，
 * 停在顶部的留在顶部，滑动过的不动。不写这一句，列表会按 key 守住原来最靠上的一项，插在它前面的新结果就看不见。
 *
 * 搜索框不随列表滚动的才要写，写在列表前面，和新内容在同一次测量里生效。[results] 要能比较相等。
 */
@Composable
fun SearchFromTop(state: LazyListState, query: String, results: Any?) {
    OnQueryChange(query) { state.requestScrollToItem(0) }
    KeepTopOnInsert(state, results)
}

@Composable
fun SearchFromTop(state: LazyStaggeredGridState, query: String, results: Any?) {
    OnQueryChange(query) { state.requestScrollToItem(0) }
    KeepTopOnInsert(state, results)
}

/** 第一次组合不算变，返回这一页时恢复的位置不受影响。 */
@Composable
private fun OnQueryChange(query: String, toTop: () -> Unit) {
    val shown = remember { arrayOf(query) }
    if (query != shown[0]) {
        toTop()
        shown[0] = query
    }
}
