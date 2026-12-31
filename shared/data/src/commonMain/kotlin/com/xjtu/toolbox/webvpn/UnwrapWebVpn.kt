package com.xjtu.toolbox.webvpn

import com.xjtu.toolbox.auth.webVpnAesCfb128

private val codec = CampusWebVpnCodec(::webVpnAesCfb128)

/** 网关地址还原成学校原来的地址；不是网关地址时为 null。 */
internal fun unwrapWebVpn(url: String): String? = codec.fromVpnUrl(url)
