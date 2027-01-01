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
    private class Entry(val raw: String, val masked: String, val label: String)
    private val entries = mutableListOf<Entry>()

    /** 工具层在返回个人级明文前后各记一次，[label] 是栏目名。空值与替换前后相同的（无变化）不记；长度不设上限，长值也必须登记，否则存档里就是明文。 */
    fun record(raw: String, masked: String, label: String = "个人信息") {
        val r = raw.trim()
        if (r.isEmpty() || r == masked) return
        synchronizedBlock(lock) {
            entries.removeAll { it.raw == r }
            entries.add(Entry(r, masked, label))
            if (entries.size > MAX_PAIRS) entries.removeAt(0)
        }
    }

    /** 登记过的明文和它是哪一栏的。 */
    fun recorded(): Map<String, String> = synchronizedBlock(lock) { entries.associate { it.raw to it.label } }

    /** 把文本里出现过的个人级明文换成遮挡值；没有登记过就原样返回。长的先换——否则短值会把长值截断出残段（「西安」先换掉，「西安市雁塔区」就遮不干净了）。 */
    fun mask(text: String): String {
        if (text.isEmpty()) return text
        val known = synchronizedBlock(lock) { entries.toList() }
        var out = text
        for (entry in known.sortedByDescending { it.raw.length }) out = out.replace(entry.raw, entry.masked)
        return out
    }
}
