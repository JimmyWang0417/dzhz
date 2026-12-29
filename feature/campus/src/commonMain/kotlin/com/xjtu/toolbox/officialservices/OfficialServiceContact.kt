package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.util.toDialableTel
import com.xjtu.toolbox.util.withXianAreaCode

private val LANDLINE = Regex("""(?:(?:电话|联系电话|咨询电话|办公电话)[：:][ 　]*)?((?:029|\(029\)|（029）)[ 　]*-?[ 　]*)?([2-9][0-9]{3})[- 　]?([0-9]{4})""") // l10n-ignore
private val SEPARATOR = Regex("""[,，、/;；|或\r\n]+""") // l10n-ignore

// 离线缓存和预填拨号共用整串校验。区号和号码内的分隔符不交给通用取号器猜测。
internal fun String.directoryLandlines(): List<String>? {
    if (length !in 1..128) return null
    return split(SEPARATOR).map { part ->
        val match = LANDLINE.matchEntire(part.trim()) ?: return null
        "029" + match.groupValues[2] + match.groupValues[3]
    }
}

internal fun String.displayDirectoryContact(): String {
    if (directoryLandlines() == null) return withXianAreaCode()
    return LANDLINE.replace(this) { match ->
        if (match.groups[1] != null) match.value
        else match.value.replaceFirst(match.groupValues[2], "029-" + match.groupValues[2])
    }
}

/**
 * 取联系串里的第一个可拨号码。
 *
 * 校方的联系串两种写法都有：「138 1234 5678」（空格是号码内分组）和
 * 「13812345678 13912345678」（空格分隔两个完整号码）。不能一律按空格切，也不能一律
 * 抹掉——这里先按「/、,；或」分号段，再判断空格隔开的是不是多个完整号码（每段 ≥7 位数字）。
 * 不是就当号码内分组，整段交给 [toDialableTel] 规整（它会补 029、处理 +86）。
 */
internal fun firstDialableTel(contact: String): String? {
    contact.directoryLandlines()?.firstOrNull()?.let { return it }
    for (chunk in contact.split(Regex("""[,，、/;；|]|或"""))) { // l10n-ignore
        val groups = chunk.trim().split(Regex("""[\s\u3000]+""")).filter { it.isNotBlank() }
        val multipleNumbers = groups.size > 1 && groups.all { g -> g.count(Char::isDigit) >= 7 }
        for (candidate in if (multipleNumbers) groups else listOf(chunk)) {
            val dialable = candidate.toDialableTel()
            if (dialable.isNotBlank()) return dialable
        }
    }
    return null
}
