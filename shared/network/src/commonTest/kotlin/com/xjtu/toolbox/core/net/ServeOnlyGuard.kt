package com.xjtu.toolbox.core.net

import kotlin.test.assertFailsWith

/** [assertAllServeOnly] 的表：一行 = 接口名 + 一次调用。 */
internal class ServeOnlyTable {
    internal val rows = mutableListOf<Pair<String, suspend () -> Unit>>()

    fun row(name: String, call: suspend () -> Unit) {
        rows += name to call
    }
}

/**
 * campus-api 形态下的 `serveOnly` 守卫表：表里每一行都得抛 [UnsupportedOperationException]
 * （而不是返回一份假的空数据）。新增接口只要往表里加一行 `row(...)`。
 */
internal suspend fun assertAllServeOnly(build: ServeOnlyTable.() -> Unit) {
    val table = ServeOnlyTable().apply(build)
    check(table.rows.isNotEmpty()) { "守卫表不能是空的" }
    for ((name, call) in table.rows) {
        assertFailsWith<UnsupportedOperationException>("$name 在 campus-api 形态下应当抛 serveOnly") { call() }
    }
}
