package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.calendar.SchoolCalendarSource

/*
 * 报告里和平台有关、又和账号无关的三件事。和账号有关的见 TermReportEnv，画页面要的见 TermReportHost。
 */

/**
 * 读手账的样式、脚本和随包快照（`project-story-snapshot.json`），在 `:feature:termreport` 的 `resources/termreport/`。
 * 样式和脚本会原样拼进页面，导出的仍是单个 HTML，所以里面不能用外链，也不能出现 `</style>`、`</script>`。
 */
internal expect fun reportAsset(name: String): String

/** 公开的校历接口，不用登录。 */
internal expect fun reportCalendar(): SchoolCalendarSource

/** 匿名取一份公开文件；对方没给 200 返回 null，连不上抛异常。最多等几秒，拿不到不能卡住生成。 */
internal expect suspend fun fetchPublicText(url: String): String?
