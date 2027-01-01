package com.xjtu.toolbox.core.net

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.curl.Curl

// The OHOS curl KLIB bundles OpenSSL. Use the device trust store, not the
// build machine's OpenSSL path. Fail closed if the trust store is absent.
actual fun toolboxEngine(): HttpClientEngine = Curl.create {
    sslVerify = true
    caInfo = "/system/etc/ssl/certs/cacert.pem"
}
