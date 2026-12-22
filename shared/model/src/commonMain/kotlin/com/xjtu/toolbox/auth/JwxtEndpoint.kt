package com.xjtu.toolbox.auth

object JwxtSite {
    const val ORIGIN = "https://jwxt.xjtu.edu.cn"
    const val BASE = "$ORIGIN/jwapp"
    const val HOME_PATH = "/jwapp/sys/homeapp/home/index.html"
    const val PLAN_APP = "xsfacx"
    const val CATALOG_APP = "qxfacx"
    const val REPORT_APP = "xywccx"
}

/** 教务请求和网关校验共用完整地址。只有帆软报表同时使用 GET、表单和动态查询参数。 */
enum class JwxtEndpoint(path: String, val post: Boolean = true) {
    CURRENT_USER("sys/homeapp/api/home/currentUser.do", false),
    CHANGE_ROLE("sys/homeapp/api/home/changeAppRole.do"),
    SET_APP_ROLE("sys/jwpubapp/pub/setJwCommonAppRole.do"),
    REPORT("sys/frReport2/show.do"),

    CURRENT_TERM("sys/wdkb/modules/jshkcb/dqxnxq.do"),
    TERM_START("sys/wdkb/modules/jshkcb/cxjcs.do"),
    COURSES("sys/wdkb/modules/xskcb/xskcb.do"),
    UNSCHEDULED("sys/wdkb/modules/xskcb/xswpkc.do"),
    CHANGES("sys/wdkb/modules/xskcb/xsdkkc.do"),
    EXAMS("sys/studentWdksapApp/modules/wdksap/wdksap.do"),
    SCORES_INDEX("sys/cjcx/*default/index.do", false),
    SCORES("sys/cjcx/modules/cjcx/xscjcx.do"),

    SCHOOL_INDEX("sys/kcbcx/*default/index.do", false),
    SCHOOL_TERM("sys/kcbcx/modules/bjkcb/dqxnxq.do"),
    SCHOOL_TERMS("sys/kcbcx/modules/bjkcb/xnxqcx.do"),
    SCHOOL_COURSES("sys/kcbcx/modules/qxkcb/qxfbkccx.do"),
    DEPARTMENTS("code/44e02e19-e31b-4916-91b2-0a04380cbd3a.do"),

    ROOM_CAMPUS_CODES("code/83a986fc-e677-400e-99a4-c7bb39c2ca35.do"),
    ROOM_BUILDING_CODES("code/551fbcc3-cf07-4566-af1e-fc7ce272ddc1.do"),
    ROOM_QUERY("sys/kxjas/modules/kxjscx/cxkxjs.do"),
    ROOM_INDEX("sys/kxjas/*default/index.do", false),

    PLAN_INDEX("sys/${JwxtSite.PLAN_APP}/*default/index.do", false),
    CATALOG_INDEX("sys/${JwxtSite.CATALOG_APP}/*default/index.do", false),
    REPORT_INDEX("sys/${JwxtSite.REPORT_APP}/*default/index.do", false),
    MY_PLAN("sys/${JwxtSite.PLAN_APP}/modules/pyfacxepg/grpyfacx.do"),
    CATALOG("sys/${JwxtSite.CATALOG_APP}/modules/pyfacxepg/qxpyfacxzl.do"),
    PLAN_GROUPS("sys/jwpubapp/modules/pyfa/kzcx.do"),
    PLAN_COURSES("sys/jwpubapp/modules/pyfa/kzkccx.do"),
    PLAN_DETAIL("sys/jwpubapp/modules/pyfa/qxpyfacx.do"),
    DEGREE_REPORT("sys/${JwxtSite.REPORT_APP}/api/grbg/queryXyzhbx.do"),
    RECALCULATE("sys/${JwxtSite.REPORT_APP}/modules/xywccx/bysc.do"),
    PROGRESS("sys/${JwxtSite.REPORT_APP}/modules/xywccx/byscjd.do");

    val url = "${JwxtSite.BASE}/$path"

    companion object {
        private val byUrl = entries.associateBy { it.url }

        fun resolve(url: String): JwxtEndpoint? =
            if (url.startsWith("${REPORT.url}?") && '#' !in url) REPORT else byUrl[url]
    }
}
