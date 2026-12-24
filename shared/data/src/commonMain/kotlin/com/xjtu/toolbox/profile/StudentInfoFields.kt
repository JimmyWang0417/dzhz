package com.xjtu.toolbox.profile

import com.xjtu.toolbox.ss.SsProfileApi

fun studentInfoDoc(loaded: Map<SsProfileApi.Part, List<List<SsProfileApi.Field>>>): StudentInfoDoc? {
    val parts = SsProfileApi.Part.entries.mapNotNull { part ->
        val restricted = part != SsProfileApi.Part.BASE
        val rows = loaded[part].orEmpty().map { row ->
            row.map { StudentInfoField(it.caption, it.code, it.value, if (restricted) StudentFieldLevel.SENSITIVE else StudentInfoPrivacy.levelOf(it.caption)) }
        }
        rows.takeIf { it.isNotEmpty() }?.let { StudentInfoPart(part.title, it, restricted) }
    }
    return parts.takeIf { it.isNotEmpty() }?.let(::StudentInfoDoc)
}
