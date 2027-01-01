package com.xjtu.toolbox.util

/**
 * 全 App 的 PendingIntent 请求码，号码只从这里取。
 *
 * 小组件和通知的 PendingIntent 几乎都指向 MainActivity、只差 extras，而系统按「请求码 + Intent（不含 extras）」
 * 认定是不是同一个：撞号时 FLAG_UPDATE_CURRENT 会把对方的 extras 换掉，点课表小组件却打开了某条通知。
 * 所以不能拿小组件 id、哈希这类不定的数去加，按行编号的段留足行数。
 */
object RequestCodes {
    // 1xxx 小组件打开 App
    /** 课表小组件所有打开 App 的入口（整卡和课程列表），extras 一样，共用一个。 */
    const val SCHEDULE_WIDGET = 1000
    const val CAMPUS_CARD_WIDGET = 1100
    const val NOTICE_WIDGET = 1200
    /** + 行号（< WidgetScale.MAX_ROWS = 10）。 */
    const val NOTICE_WIDGET_ROW = 1210
    const val TODO_WIDGET = 1300
    /** + 行号（< WidgetScale.MAX_ROWS = 10）。 */
    const val TODO_WIDGET_ROW = 1310
    const val STACK_WIDGET_OPEN = 1400
    const val STACK_WIDGET_CONFIG = 1401
    /**
     * 智能卡片按「实例号 × 10 + 位置」编号，实例号不定，所以独占一百万以上：
     * 放在 1400 时实例号 60～71 就会撞上 2xxx 的通知（点通知打开了卡片的页面，或反过来）。
     */
    const val SMART_WIDGET = 1_000_000

    // 2xxx 系统通知
    const val NOTICE_PUSH = 2000
    /** 通知栏新通知上的「问小岱」按钮。 */
    const val NOTICE_ASK_PIDAI = 2001
    const val REMINDER_LIBRARY = 2101
    const val REMINDER_SCHEDULE = 2102
    /** 所有考试提醒都进日程页，共用一个。 */
    const val REMINDER_EXAM = 2103
    const val REMINDER_LMS = 2104
    /** 所有自建待办的提醒都进收纳页，共用一个。 */
    const val REMINDER_TODO = 2105
    const val REMINDER_EXAM_CHANGE = 2106
    /** 屁岱简报与定时任务，都进收纳页。 */
    const val REMINDER_PIDAI = 2107
    /** 图书馆提醒上的「签到」按钮，发给 LibraryActionReceiver 的广播。 */
    const val REMINDER_LIBRARY_ACTION = 2108
    const val DYNAMIC_SCHEDULE = 2109
    /** 小岱生成中的前台通知，点开回小岱。 */
    const val AGENT_GENERATION = 2110
    /** 新成绩提醒，点开去成绩页。 */
    const val REMINDER_GRADE = 2111
    /** 校园卡低余额提醒，点开去校园卡页。 */
    const val REMINDER_CAMPUS_CARD = 2112
    /** 演示通知剧本的签到按钮：与真实签到按钮分开，PendingIntent 不比较 extras，共用会互相改写。 */
    const val REMINDER_LIBRARY_DEMO_ACTION = 2113
    /** 学期总结提醒（学期结束 / 成绩出齐），点开去学期总结。 */
    const val REMINDER_TERM_REPORT = 2115
    const val REMINDER_YEAR_REPORT = 2116
    /** 图书馆座位倒计时静默通知，点开去图书馆页。 */
    const val LIBRARY_COUNTDOWN = 2117
    /** 「我坐这儿」到点提醒，点开去空闲教室页。 */
    const val REMINDER_STUDY_SEAT = 2118
    /** 下课前没刷上卡提醒，点开去考勤页。 */
    const val REMINDER_SWIPE = 2119
    /** 场馆快开始、校车快发车，点开去各自的页面。 */
    const val REMINDER_VENUE = 2134
    const val REMINDER_BUS = 2135
    /** 学堂消息按组加下标，预留 2120–2129。PendingIntent 不比较 extras，复用会覆盖别组的跳转。 */
    const val REMINDER_LMS_MESSAGE = 2120
    /** 更新包下载的通知：点开回应用、取消、继续、安装。 */
    const val UPDATE_DOWNLOAD = 2130
    const val UPDATE_DOWNLOAD_CANCEL = 2131
    const val UPDATE_DOWNLOAD_RESUME = 2132
    const val UPDATE_INSTALL = 2133
    /** 点常驻通知停止小岱督学。 */
    const val STUDY_STOP = 2140

    // 5xxx 发给小组件自己的广播
    /** + WidgetSize.ordinal。沿用旧值：AlarmManager 里排着的闹钟要靠同一个码才取消得掉。 */
    const val SCHEDULE_REFRESH_ALARM = 5000
    const val SCHEDULE_DAY_PREV = 5010
    const val SCHEDULE_DAY_NEXT = 5011
    const val DYNAMIC_SCHEDULE_ALARM = 5020
    const val PLUGIN_TIMER_ALARM = 5021
    const val STUDY_SEAT_ALARM = 5022
    const val SWIPE_REMINDER_ALARM = 5023
    const val TIMED_REMINDER_ALARM = 5024
    const val SMART_WIDGET_REFRESH = 5040
    /** 待办、通知小组件跨天 / 到期重画（见 WidgetRollover）。 */
    const val TODO_WIDGET_ROLLOVER = 5050
    const val NOTICE_WIDGET_ROLLOVER = 5051
    const val STACK_WIDGET_ROLLOVER = 5052

    /** 卡片上那颗「刷新」：用户主动要立刻查一次，与定时自查分开一个码。 */
    const val SMART_WIDGET_REFRESH_NOW = 5041
}
