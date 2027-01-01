// l10n-ignore-file (thin Android wrapper delegating to shared :feature:agent implementation)
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.profile.StudentInfoDoc

/** Android 侧薄封装：实现已下沉至 `:feature:agent` 的 [SharedStudentInfoAgentTools]。 */
internal class StudentInfoAgentTools(
    fetch: suspend () -> StudentInfoDoc?,
    confirm: suspend (fields: List<String>) -> Boolean,
) : AgentTools by SharedStudentInfoAgentTools(fetch, confirm) {
    companion object {
        const val TOOL = SharedStudentInfoAgentTools.TOOL
    }
}
