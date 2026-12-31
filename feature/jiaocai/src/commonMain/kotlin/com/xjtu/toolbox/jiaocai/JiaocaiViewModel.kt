package com.xjtu.toolbox.jiaocai

import androidx.compose.runtime.getValue
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.l10n.UiText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
/**
 * 教材中心的浏览态。
 *
 * 关键词和结果放 ViewModel：离开再回来（例如去读全文）不会把搜索结果冲掉。
 */
class JiaocaiViewModel : ViewModel() {

    private var source: JiaocaiSource? = null
    private var searchJob: Job? = null

    var keyword by mutableStateOf("")
    var books by mutableStateOf<List<JiaocaiBook>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var errorText by mutableStateOf<UiText?>(null)
        private set
    val error: String? get() = errorText?.resolve()
    var hasSearched by mutableStateOf(false)
        private set

    /** 原地重新登录教材站点，登上了返回 true；由页面填。 */
    var relogin: suspend () -> Boolean = { false }

    /** 当前展开的详情，null 表示停在列表 */
    var selected by mutableStateOf<JiaocaiBook?>(null)

    fun bind(source: JiaocaiSource) {
        this.source = source
    }
    fun search() {
        val src = source ?: return
        // 重登要等一会儿，期间还能接着输入：这一轮查什么先定下来
        val keyword = keyword
        if (keyword.isBlank()) return
        // 只认最近一次搜索：旧请求晚回来不能盖掉新结果
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            loading = true
            errorText = null
            try {
                books = retryAfterRelogin(relogin) { src.search(keyword) }
                hasSearched = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorText = textbookError(e) { JiaocaiStrings.of(it).actionSearch }
            } finally {
                if (isActive) loading = false   // 被新搜索顶掉时别清新搜索的加载态
            }
        }
    }

    fun searchWith(word: String) {
        keyword = word
        search()
    }
}
