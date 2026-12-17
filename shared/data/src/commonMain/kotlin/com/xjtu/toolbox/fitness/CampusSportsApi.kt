package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.SiteSession

class CampusSportsApi internal constructor(transport: CampusSportsTransport) : CampusSportsSource by CampusSportsService(transport) {
    constructor(site: SiteSession) : this(CampusSportsHttp(site))
}
