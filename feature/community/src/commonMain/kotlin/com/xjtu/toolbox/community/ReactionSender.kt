package com.xjtu.toolbox.community

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 点回应：先改界面再发请求，连点时界面跟着每一下变。
 *
 * 同一个表情同时只有一个请求在路上：加和撤一起发会乱序到达，界面和 GitHub 就对不上了。
 * 等它回来，如果又点过，按最后那一下再发一次。
 */
internal class ReactionSender(
    private val scope: CoroutineScope,
    private val send: suspend (id: String, content: String, add: Boolean) -> Result<Unit>,
) {
    /** 还在路上的（对象 id 与表情），值是最后一次点击要的结果。 */
    private val wanted = mutableMapOf<Pair<String, String>, Boolean>()
    /** 自己最后一次改成的样子；界面上的和它不同，说明期间刷新过。 */
    private val written = mutableMapOf<Pair<String, String>, GithubReaction?>()

    /**
     * @param read 界面上现在的回应，对象已经不在时给 null
     * @param write 换成新的回应
     */
    fun toggle(
        id: String,
        content: String,
        read: () -> List<GithubReaction>?,
        write: (List<GithubReaction>) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        val shown = read() ?: return
        val before = shown.mine(content)
        val key = id to content
        val sending = key in wanted
        wanted[key] = !before
        val changed = shown.toggled(content)
        written[key] = changed.of(content)
        write(changed)
        if (sending) return
        scope.launch {
            var saved = before
            var next = !before
            var error: Throwable?
            while (true) {
                error = send(id, content, next).exceptionOrNull()
                if (error == null) saved = next
                // 没成功也可能是 GitHub 记下了、只是回应没收到：期间点过撤回就照样发出去
                val now = wanted.getValue(key)
                if (now == next) break
                next = now
            }
            val last = wanted.remove(key)
            val mark = written.remove(key)
            // 只把这一个表情对齐到服务端的样子，别的内容不动。没成功而期间刷新过，刷新到的就是服务端的样子，不再改
            read()?.takeIf { it.mine(content) != saved && (error == null || it.of(content) == mark) }?.let { write(it.toggled(content)) }
            // 又点回了原样，没成功也不用说
            if (error != null && last != saved) onFailure(error)
        }
    }
}

private fun List<GithubReaction>.of(content: String) = firstOrNull { it.content == content }
