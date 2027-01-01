package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.serialization.json.JsonObject

/** 屁岱记住的用户偏好。 */
class AgentMemory(
    /** 当前账号命名空间的偏好存储，**每次调用重新解析**（切账号即切文件）。 */
    private val storeOf: () -> KeyValueStore = { keyValueStore(STORE + AccountContext.safeSuffix()) },
    /** 不分账号的旧版存储，只用于一次性迁移。 */
    private val legacyStoreOf: (() -> KeyValueStore)? = { keyValueStore(STORE) },
) {

    /** 按账号分开存，和屁岱的配置、会话一致：偏好会写进系统提示，发给该账号配置的服务商。 */
    private fun prefs(): KeyValueStore {
        val p = storeOf()
        if (AccountContext.activeAccountId != null && legacyStoreOf != null) {
            val legacy = legacyStoreOf()
            val legacyKeys = order(legacy)
            if (legacyKeys.isNotEmpty()) {
                if (order(p).isEmpty()) {
                    legacyKeys.forEach { k -> legacy.getString(k)?.let { p.putString(k, it) } }
                    p.putString(KEY_ORDER, legacyKeys.joinToString(SEP))
                }
                legacyKeys.forEach { legacy.remove(it) }
                legacy.remove(KEY_ORDER)
            }
        }
        return p
    }

    private fun order(store: KeyValueStore): List<String> =
        store.getString(KEY_ORDER).orEmpty().split(SEP).filter { it.isNotBlank() }

    /** 返回 (key, value) 列表，最近写入的在后。 */
    fun all(): List<Pair<String, String>> {
        val p = prefs()
        return order(p).mapNotNull { k -> p.getString(k)?.let { k to it } }
    }

    /** 进系统提示和清单的那些。校区和称呼归设置管，以前记下的不再读，不然会盖过设置。 */
    fun used(): List<Pair<String, String>> = all().filterNot { (k, _) -> inSettings(k) }

    fun remember(key: String, value: String): String {
        val k = oneLine(key).take(40)
        if (inSettings(k)) return elsewhere(k)
        val v = oneLine(value).take(120)
        if (k.isEmpty() || v.isEmpty()) return "键和内容都不能为空。"
        if (k.startsWith(RESERVED_PREFIX)) return "键名不能以「$RESERVED_PREFIX」开头。"
        val p = prefs()
        // 重写同一个键时把它挪到队尾，让"最近提过的"最后被淘汰。
        val next = (order(p) - k) + k
        val trimmed = if (next.size > MAX_ITEMS) next.takeLast(MAX_ITEMS) else next
        val dropped = next - trimmed.toSet()
        p.putString(k, v)
        dropped.forEach { p.remove(it) }
        p.putString(KEY_ORDER, trimmed.joinToString(SEP))
        return if (dropped.isEmpty()) {
            "记住了：$k = $v"
        } else {
            "记住了：$k = $v（偏好上限 $MAX_ITEMS 条，已挤掉最旧的「${dropped.joinToString("、")}」）"
        }
    }

    private fun elsewhere(key: String) = "「$key」不记在这里，在应用设置「通用」里改；有 app_setting 工具时直接用它改。"

    fun forget(key: String): String {
        val k = oneLine(key)
        if (k.startsWith(RESERVED_PREFIX)) return "没有记过「$k」。"
        val p = prefs()
        if (p.getString(k) == null) return "没有记过「$k」。"
        p.remove(k)
        p.putString(KEY_ORDER, (order(p) - k).joinToString(SEP))
        return "忘掉了「$k」。"
    }

    fun clear() {
        prefs().clear()
    }

    /**
     * `preference` 工具的入口（各端共用）：action=list 列出；不给 value 删除；否则写入。
     * 模型改偏好时常换个说法（「喜欢的食堂」改「食堂」），所以写入前把旧键（old_key 或与 key 互相包含的那条）
     * 一并收掉，避免改不动、反而多出一条；每次都回带当前清单，让模型在本轮对话里就看得到改后的样子。
     */
    fun handleTool(args: JsonObject): String {
        val key = args.argStr("key").orEmpty().trim()
        val value = args.argStr("value").orEmpty()
        val reply = when {
            args.argStr("action")?.trim() == "list" -> return listText()
            key.isEmpty() -> return ToolReply.missing("key")
            value.isBlank() -> forget(resolve(key) ?: key)
            // 不归这里记的先挡掉，不能顺手收掉「校区班车偏好」这类名字沾边的
            inSettings(key) -> elsewhere(key)
            else -> {
                val k = key.take(40)
                val replaced = replacedBy(key, args.argStr("old_key"))
                replaced.forEach { forget(it) }
                val written = remember(k, value)
                if (replaced.isEmpty()) written else "$written（替换了「${replaced.joinToString("、")}」）"
            }
        }
        return "$reply\n${listText()}"
    }

    /** 一次改动：给模型看的结果、是记下了还是只删了，和恢复原样的办法（什么都没改时是 null）。 */
    class Change(val reply: String, val remembered: Boolean, val undo: (() -> Unit)?)

    /** [handleTool] 加上撤销。撤销只还原这次动过的那几条，写回当时那个账号，之后又改过的不动。 */
    fun change(args: JsonObject): Change {
        val store = prefs()
        val before = saved(store)
        val reply = handleTool(args)
        val after = saved(store)
        if (before.toMap() == after.toMap()) return Change(reply, false, null)
        return Change(reply, remembered = (after - before.toSet()).isNotEmpty()) { revert(store, before, after) }
    }

    private fun saved(store: KeyValueStore): List<Pair<String, String>> =
        order(store).mapNotNull { k -> store.getString(k)?.let { k to it } }

    private fun revert(store: KeyValueStore, before: List<Pair<String, String>>, after: List<Pair<String, String>>) {
        val now = saved(store).toMap().toMutableMap()
        val old = before.toMap()
        val new = after.toMap()
        for (key in old.keys + new.keys) {
            if (old[key] == new[key] || now[key] != new[key]) continue
            val value = old[key]
            if (value == null) {
                now.remove(key)
                store.remove(key)
            } else {
                now[key] = value
                store.putString(key, value)
            }
        }
        val order = old.keys.filter { it in now } + now.keys.filter { it !in old }
        store.putString(KEY_ORDER, order.joinToString(SEP))
    }

    /** [key] 归设置管，写进来会被挡下。 */
    fun refuses(key: String): Boolean = inSettings(key)

    /** 写 [key] 时会一并收掉哪几条旧的。 */
    fun replacedBy(key: String, oldKey: String?): List<String> {
        val k = key.trim().take(40)
        return listOfNotNull(oldKey?.let(::resolve), resolve(k)).distinct() - k
    }

    private fun listText(): String {
        val items = used()
        return if (items.isEmpty()) "当前没有记住的偏好。"
        else "当前偏好：" + items.joinToString("；") { (k, v) -> "$k = $v" }
    }

    /** 找已存的同一条：先精确匹配，否则取唯一一条与之互相包含的键（两字以上才算）。 */
    private fun resolve(key: String): String? {
        val k = key.trim()
        if (k.isEmpty()) return null
        val keys = all().map { it.first }
        if (k in keys) return k
        if (k.length < 2) return null
        return keys.filter { it.length >= 2 && (it in k || k in it) }.singleOrNull()
    }

    /** 拼进系统提示的那一段。没有偏好时返回空串，不留空标题。 */
    fun promptBlock(): String {
        val items = used()
        if (items.isEmpty()) return ""
        return buildString {
            append("\n# 用户让你记住的\n")
            // 老数据里可能有换行：逐条压成一行，值里写不出新的标题段
            items.forEach { (k, v) -> append("- ${oneLine(k)}：${oneLine(v)}\n") }
            append("和上面的用户画像冲突时以这里为准。\n")
        }.trimEnd()
    }

    companion object {
        /** 存储名，不能改。 */
        const val STORE = "agent_memory"
        const val MAX_ITEMS = 20

        /** 内部用的键都以它开头（键序表），用户的偏好键不许以它开头，免得写坏键序。 */
        private const val RESERVED_PREFIX = "__"
        private const val KEY_ORDER = RESERVED_PREFIX + "order"

        private val CAMPUS_KEY = Regex("(我|用户)?的?(所在|常用|主要|现在|目前|常去|常在|常驻|上课|居住)?的?校区")
        private val NAME_KEY = Regex("(对?我|用户)?的?(怎么|如何)?称呼(我|用户|方式)?")

        /** 归设置管的那两项，只认几种直接的写法：「校区班车偏好」照常记。 */
        private fun inSettings(key: String): Boolean = CAMPUS_KEY.matches(key.trim()) || NAME_KEY.matches(key.trim())

        /** 偏好进系统提示：换行、制表、控制字符（含键序分隔符）一律压成空格，一条只占一行。 */
        internal fun oneLine(text: String): String =
            text.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }
                .joinToString("").replace(Regex(" {2,}"), " ").trim()

        /** 键序的分隔符 `\u0001`，不能改（老数据在用）。 */
        private const val SEP = "\u0001"
    }
}
