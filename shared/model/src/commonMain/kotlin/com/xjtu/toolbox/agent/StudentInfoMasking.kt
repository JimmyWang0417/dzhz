package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.synchronizedBlock

/**
 * 个人级字段值的遮挡登记（#721）。小岱工具每次返回手机号、宿舍这类个人级明文时，
 * 工具层把「明文 → 遮挡」这对记录进来；会话写盘（[AgentSessionPersistence] 的调用方）
 * 先过 [mask]，存档里就只剩遮挡后的样子。
 *
 * 只在内存里，明文本身从不落盘；上限 256 对，登记满了丢弃最早的。
 * 工具执行和会话写盘不在同一个线程上，读写都加锁。
 */
object StudentInfoMasking {

    private const val MAX_PAIRS = 256
    private val lock = Any()
    private val pairs = mutableListOf<Pair<String, String>>()

    /** 工具层在返回个人级明文前后各记一次：record(raw, masked)。空值与替换前后相同的（无变化）不记；长度不设上限，长值也必须登记，否则存档里就是明文。 */
    fun record(raw: String, masked: String) {
        val r = raw.trim()
        if (r.isEmpty() || r == masked) return
        synchronizedBlock(lock) {
            pairs.removeAll { it.first == r }
            pairs.add(r to masked)
            if (pairs.size > MAX_PAIRS) pairs.removeAt(0)
        }
    }

    /** 把文本里出现过的个人级明文换成遮挡值；没有登记过就原样返回。长的先换——否则短值会把长值截断出残段（「西安」先换掉，「西安市雁塔区」就遮不干净了）。 */
    fun mask(text: String): String {
        if (text.isEmpty()) return text
        val known = synchronizedBlock(lock) { pairs.toList() }
        var out = text
        for ((raw, masked) in known.sortedByDescending { it.first.length }) out = out.replace(raw, masked)
        return out
    }
}
