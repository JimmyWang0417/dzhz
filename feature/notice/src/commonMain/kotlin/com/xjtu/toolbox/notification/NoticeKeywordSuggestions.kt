// l10n-ignore-file — Chinese campus notice keyword dictionary & boilerplate patterns
package com.xjtu.toolbox.notification

private val boilerplate = Regex("关于|开展|举办|组织|做好|进一步|有关|相关|工作安排|的通知|的公告|的公示")
private val hanRun = Regex("[㐀-䶿一-鿿]+")
private val campusWords = listOf(
    "政治工作", "辅导员", "研究生", "本科生", "教师", "育人", "专题培训", "能力提升", "党支部", "团支部",
    "学生干部", "志愿服务", "学术讲座", "创新创业", "学科竞赛", "奖学金", "助学金", "评奖评优",
    "毕业设计", "招生", "就业", "招聘", "实习", "推免", "选课", "考试", "体测", "实验室", "图书馆",
    "校园卡", "校历", "体育比赛", "学术会议", "教学改革", "学位论文", "专业分流", "转专业", "交换生",
)

private fun titleSegments(title: String): List<String> =
    hanRun.findAll(title.replace(boilerplate, " ")).map { it.value }.filter { it.length >= 2 }.toList()

private fun fragments(segments: List<String>): Set<String> = buildSet {
    for (segment in segments) {
        for (size in 2..4) {
            for (start in 0..segment.length - size) add(segment.substring(start, start + size))
        }
    }
}

/** 候选只取原题里的字串。频次按不同标题计，同一标题重复出现也只算一次。 */
internal fun suggestNoticeKeywords(title: String, cachedTitles: List<String>): List<String> {
    var remaining = titleSegments(title)
    val selected = mutableListOf<String>()
    fun pick(word: String) {
        if (selected.size >= 12 || remaining.none { word in it }) return
        selected += word
        remaining = remaining.flatMap { it.split(word) }.filter { it.length >= 2 }
    }

    campusWords.sortedByDescending { it.length }.forEach(::pick)

    val possible = fragments(remaining)
    if (possible.isNotEmpty() && selected.size < 12) {
        val frequency = mutableMapOf<String, Int>()
        val current = title.trim()
        cachedTitles.asSequence().map(String::trim).filter { it != current }.distinct().forEach { cached ->
            for (word in fragments(titleSegments(cached))) {
                if (word in possible) frequency[word] = (frequency[word] ?: 0) + 1
            }
        }
        frequency.keys.sortedWith(compareByDescending<String> { frequency.getValue(it) }
            .thenByDescending { it.length }.thenBy { title.indexOf(it) }.thenBy { it })
            .forEach(::pick)
    }
    if (selected.isEmpty()) remaining.filter { it.length <= 8 }.distinct().take(12).forEach(selected::add)
    return selected.sortedBy { title.indexOf(it) }
}
