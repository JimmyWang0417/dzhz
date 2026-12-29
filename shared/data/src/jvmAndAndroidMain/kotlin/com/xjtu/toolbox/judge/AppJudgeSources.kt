package com.xjtu.toolbox.judge

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 两个站都在用户进入本页时按需登录（允许弹短信验证），gmis 到一键评教时才登。 */
class GraduateJudgeSource(private val sessions: SessionManager) : JudgeSource<GraduateQuestionnaire> {
    private val mutex = Mutex()
    private var api: GraduateJudgeApi? = null
    private var degreeCourses: Set<String> = emptySet()

    private suspend fun api(): GraduateJudgeApi = mutex.withLock {
        api ?: GraduateJudgeApi(
            gste = sessions.ensureSite("gste", userInitiated = true),
            gmisProvider = { sessions.ensureSite("gmis", userInitiated = true) },
        ).also { api = it }
    }

    override val confirmText get() = SharedDataStrings.current.judgeNoAllExcellentConfirm
    override suspend fun load() = api().getQuestionnaires().let { all ->
        all.filter { it.assessment == "allow" } to all.filter { it.finished }
    }
    override fun card(q: GraduateQuestionnaire) = JudgeCard(
        key = q.key,
        course = q.kcmc,
        teacher = q.jsxm + if (q.skls_duty.isNotBlank()) "（${q.skls_duty}）" else "",
        tag = q.termname,
    )
    // 学位课 / 选修课整张成绩页取一次，所有问卷共用
    override suspend fun prepare() { degreeCourses = api().getDegreeCourseNames() }
    override suspend fun judge(q: GraduateQuestionnaire) = api().autoJudge(q, degreeCourses)
}
