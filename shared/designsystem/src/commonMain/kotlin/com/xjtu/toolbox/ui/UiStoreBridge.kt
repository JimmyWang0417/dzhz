package com.xjtu.toolbox.ui

import com.xjtu.toolbox.platform.keyValueStore
import io.github.dzhz.ui.platform.UiStore

/** 组件库自己记的开关（触感、隐藏数字）存进盒子的偏好文件，文件名和键沿用老的。各端启动时、画第一屏之前调一次。 */
fun connectUiStore() {
    UiStore.open = { name ->
        val store = keyValueStore(name)
        object : UiStore {
            override fun getBoolean(key: String, default: Boolean) = store.getBoolean(key, default)
            override fun putBoolean(key: String, value: Boolean) = store.putBoolean(key, value)
        }
    }
}
