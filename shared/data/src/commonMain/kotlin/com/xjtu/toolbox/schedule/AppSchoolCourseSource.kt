package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.SiteSession

/** 通过 APK 与桌面使用的教务会话连接全校课表。 */
class AppSchoolCourseSource(api: SchoolCourseApi) : SchoolCourseSource by AppSchoolCourseSourceCore(api.core) {
    constructor(site: SiteSession) : this(SchoolCourseApi(site))
}
