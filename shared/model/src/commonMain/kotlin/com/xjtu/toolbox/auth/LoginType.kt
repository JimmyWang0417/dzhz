package com.xjtu.toolbox.auth

/**
 * 业务登录类型。两端通过 [siteKey] 映射到会话和使用记录的站点键。
 */
enum class LoginType(
    val label: String,
    val description: String,
    val followsNetworkByDefault: Boolean = false,
) {
    JWXT("教务系统", "日程/考试"),
    JWAPP("移动教务", "成绩查询"),
    YWTB("一网通办", "个人信息/学期"),
    LIBRARY("图书馆", "座位预约", followsNetworkByDefault = true),
    CAMPUS_CARD("校园卡", "余额/账单查询"),
    DZPZ("电子打印证", "成绩单下载"),
    VENUE("体育场馆", "运动场地预订"),
    LMS("思源学堂", "课程 · 作业 · 回放"),
    JIAOCAI("教材中心", "教材查询", followsNetworkByDefault = true),
    COUPON("加餐券", "电子券 · 余额与有效期"),
    FITNESS("校园体育", "体育课程、乐跑查询、体测预约与成绩"),
    ATTENDANCE("考勤", "考勤查询", followsNetworkByDefault = true),
    ICLASSFACE("快速考勤流水", "今日签到/刷卡记录快速查询", followsNetworkByDefault = true),
    QMS("学生评教", "课程评教"),
    SS("智慧社区", "活动报名与签到"),
}

fun LoginType.siteKey(): String = when (this) {
    LoginType.JWXT -> "jwxt"
    LoginType.JWAPP -> "jwapp"
    LoginType.YWTB -> "ywtb"
    LoginType.LIBRARY -> "library"
    LoginType.CAMPUS_CARD -> "campus_card"
    LoginType.DZPZ -> "dzpz"
    LoginType.VENUE -> "venue"
    LoginType.LMS -> "lms"
    LoginType.JIAOCAI -> "jiaocai"
    LoginType.COUPON -> "coupon"
    LoginType.FITNESS -> "fitness"
    LoginType.ATTENDANCE -> "new_attendance"
    LoginType.ICLASSFACE -> "iclassface"
    LoginType.QMS -> "qms"
    LoginType.SS -> "ss"
}

/** 首页提前刷新和站点免探活使用同一窗口，年龄按单调时钟计算。 */
fun isRecentSiteValidation(ageMs: Long): Boolean = ageMs in 0 until 5 * 60_000L
