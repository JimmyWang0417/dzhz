package com.xjtu.toolbox.home

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 记录用户对各服务/快捷入口的点击习惯，用于：
 * - 决定哪些卡片显示 hint（top-N + 一些随机性，做"探索"）
 * - 决定快捷入口动态 top-4
 *
 * 继续使用原有 home_usage 存储和整数键。
 */
object ServiceUsageTracker {
    private const val PREFS = "home_usage"

    fun record(key: String) {
        val prefs = keyValueStore(PREFS)
        val cur = prefs.getInt(key, 0)
        prefs.putInt(key, cur + 1)
    }

    /** 获取每个 key 的使用次数 */
    fun counts(keys: List<String>, prefs: KeyValueStore = keyValueStore(PREFS)): Map<String, Int> {
        return keys.associateWith { prefs.getInt(it, 0) }
    }

    /** 取使用频率前 [n] 的 key，不足用 [fallback] 顺序补齐 */
    fun topKeys(
        keys: List<String>,
        n: Int,
        fallback: List<String>,
        prefs: KeyValueStore = keyValueStore(PREFS),
    ): List<String> {
        val cnt = counts(keys, prefs)
        val ranked = keys.sortedByDescending { cnt[it] ?: 0 }
        // 仅用过的 (count>0) 优先按频率，剩余从 fallback 按原顺序补齐
        val used = ranked.filter { (cnt[it] ?: 0) > 0 }
        val remaining = fallback.filter { it !in used }
        return (used + remaining).take(n)
    }
}
