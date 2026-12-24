package com.xjtu.toolbox.card

import com.xjtu.toolbox.auth.SiteSession

class AppCampusCardSource(site: SiteSession, store: CampusCardStore? = null) :
    CampusCardSource by AppCampusCardSourceCore(CampusCardApi(site).core, store)
