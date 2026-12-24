package com.xjtu.toolbox.dzpz

import com.xjtu.toolbox.auth.SiteSession

/** Android 与桌面端接入共享电子成绩单工作流的入口。 */
class AppTranscriptSource(site: SiteSession, accountEpoch: Long? = null) :
    TranscriptSource by TranscriptApi(site, accountEpoch)
