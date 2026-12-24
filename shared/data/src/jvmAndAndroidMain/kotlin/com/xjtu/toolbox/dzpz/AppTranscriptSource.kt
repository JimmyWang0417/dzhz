package com.xjtu.toolbox.dzpz

import com.xjtu.toolbox.auth.SiteSession

/** Android and desktop entry to the shared electronic transcript workflow. */
class AppTranscriptSource(site: SiteSession, accountEpoch: Long? = null) :
    TranscriptSource by TranscriptApi(site, accountEpoch)
