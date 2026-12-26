package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.iosAccountSuffix
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 某个账号自己的一份普通存储：`<名字><账号后缀>.json`。
 * 只放缓存和偏好；密码、令牌一律用 `secureKeyValueStore`（钥匙串）。
 */
internal fun iosAccountStore(name: String, accountId: String?): KeyValueStore =
    keyValueStore(name + iosAccountSuffix(accountId))
