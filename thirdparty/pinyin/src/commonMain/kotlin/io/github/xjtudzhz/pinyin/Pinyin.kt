package io.github.xjtudzhz.pinyin

/**
 * 汉字的无调拼音读音（ü 记作 v）。只收基本区 U+4E00–U+9FFF；多音字给全部读音，不做语境判断。
 *
 * 数据来自 [PinyinTable]（生成文件），第一次用时解开一次。
 */
public object Pinyin {

    private val syllables: List<String> by lazy { PinyinTable.SYLLABLES.split(' ') }

    /** 第 i 个字的读音在 [PinyinTable.READINGS] 里从哪开始；末尾多一项是总长。 */
    private val offsets: IntArray by lazy {
        val counts = PinyinTable.COUNTS
        IntArray(counts.length + 1).also { o ->
            for (i in counts.indices) o[i + 1] = o[i] + (counts[i] - '0')
        }
    }

    private val readings: String by lazy { PinyinTable.READINGS }

    /** 这个字有没有收录读音。 */
    public fun isHan(c: Char): Boolean = c.code in PinyinTable.FIRST..PinyinTable.LAST && count(c) > 0

    /** [c] 的全部读音（如 `行` → hang、heng、xing…）；不是收录的汉字时为空。 */
    public fun readingsOf(c: Char): List<String> = syllableIds(c).map { syllables[it] }

    /** 读音的音节序号，供匹配器用（同一音节只算一次拼写变体）。 */
    internal fun syllableIds(c: Char): IntArray {
        val i = c.code - PinyinTable.FIRST
        if (i < 0 || c.code > PinyinTable.LAST) return EMPTY
        val from = offsets[i]
        val to = offsets[i + 1]
        return IntArray(to - from) { readings[from + it].code - PinyinTable.BASE }
    }

    /** 匹配器按词表顺序试读音，命中就停，避免为每个候选字分配数组。 */
    internal inline fun anyReading(c: Char, accept: (Int) -> Boolean): Boolean {
        val i = c.code - PinyinTable.FIRST
        if (i < 0 || c.code > PinyinTable.LAST) return false
        val start = offsets[i]
        val end = offsets[i + 1]
        val table = readings
        for (j in start until end) if (accept(table[j].code - PinyinTable.BASE)) return true
        return false
    }

    internal fun syllable(id: Int): String = syllables[id]

    internal val syllableCount: Int get() = syllables.size

    private fun count(c: Char): Int = PinyinTable.COUNTS[c.code - PinyinTable.FIRST] - '0'

    private val EMPTY = IntArray(0)
}
