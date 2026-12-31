package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.AuthTrace
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite

/** 学业进度在后台静默登录，不弹验证码；失败写进诊断日志。 */
fun AppDegreeSource(
    sessionManager: SessionManager,
    currentCourses: suspend () -> List<DegreeCurrentCourse> = { emptyList() },
) = AppDegreeSource(
    openJwxt = { sessionManager.ensureSite(LoginType.JWXT, silent = true) },
    openJwapp = { sessionManager.ensureSite(LoginType.JWAPP, silent = true) },
    trace = { message, failure ->
        if (failure == null) AuthTrace.write("INFO", "[degree] $message") else AuthTrace.error("[degree] $message", failure)
    },
    currentCourses = currentCourses,
)
