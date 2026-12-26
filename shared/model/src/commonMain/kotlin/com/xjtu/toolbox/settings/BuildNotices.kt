package com.xjtu.toolbox.settings

/** 只提醒用户当前安装包的来源和风险，不代表已验证签名或代码。 */
class BuildNotices(prNumber: Int? = null, isDevApp: Boolean = false) {
    val eula: String? = when {
        prNumber != null -> "PR #$prNumber 测试包（非正式版）\n" +
            "此包使用公开的测试签名，代码尚未合并，可能未经审核。使用时可能丢失数据，请勿转发此包。" +
            "请从官网 dzhz.top 下载正式版。"
        isDevApp -> "你正在使用开发版，运行可能不稳定。"
        else -> null
    }

    val login: String? = prNumber?.let { "这是 PR #$it 测试包，请仅在信任该 PR 作者时登录。" }
}
