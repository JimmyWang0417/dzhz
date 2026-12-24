package com.xjtu.toolbox.hello


/** 安卓档案刷新与旧读取入口。共享层维护按账号的专业变化记录。 */
object MajorHistory {
    fun read(account: String?): List<MajorRecord> = MajorHistoryStore.read(account)

    @Synchronized
    fun observe(account: String?, previous: HelloProfile?, current: HelloProfile) =
        MajorHistoryStore.observe(account, previous, current)
}
