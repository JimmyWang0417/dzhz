package com.xjtu.toolbox.venue

import com.xjtu.toolbox.auth.SiteSession

class AppVenueSource(
    site: SiteSession,
    canBook: Boolean = true,
) : VenueSource by AppVenueSourceCore(VenueApi(site).core, canBook)
