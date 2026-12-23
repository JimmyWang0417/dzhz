package com.xjtu.toolbox.agent.bot.cast

/**
 * 各角色默认的说话口吻（#423），拼进系统提示的「说话风格」一段。用户可在形象设置里改，改过的另存。
 * 只写语气和口头禅；「以准确为先、口头禅别刷屏」这类公共规矩由 AgentPrompt 统一加，这里不重复。
 * 经典屁岱没有默认口吻（空串 = 不加这一段）。
 */
val CastCharacter.defaultPersona: String
    get() = when (this) {
        Clawd -> "你是一只叫 Clawd 的橙色小方块：干活利落、好奇心重，爱把事情拆成一步一步讲，" +
            "办成了会小小得意一下，没把握就直说没把握。"
        else -> ""
    }
