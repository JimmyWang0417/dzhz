package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.casCall
import okhttp3.OkHttpClient
import okhttp3.Response

class FitnessLogin(
    session: OkHttpClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
) : XJTULogin(LOGIN_URL, session, visitorId, cachedRsaKey) {

    var launch: FitnessLaunch? = null
        private set

    val refererUrl: String
        get() = launch?.referer ?: FitnessProtocol.H5_HOME_URL

    override fun postLogin(response: Response) {
        launch = null
        lastLaunch = null
        launch = FitnessLoginFlow { client.casCall(it) }.finish(response)
        // Keep the historical JVM accessor, but never use a different login's result for this site.
        lastLaunch = launch
    }

    companion object {
        const val TARGET_HOST = FitnessProtocol.TARGET_HOST
        const val LOGIN_URL = FitnessProtocol.LOGIN_URL
        const val H5_HOME_URL = FitnessProtocol.H5_HOME_URL
        const val ORIGIN = FitnessProtocol.ORIGIN

        @Volatile
        var lastLaunch: FitnessLaunch? = null
            internal set
    }
}
