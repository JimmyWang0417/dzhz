package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.platform.readRawFileText

/** 从鸿蒙 HAP 的 `rawfile/termreport/` 读手账样式和脚本。 */
internal actual fun reportAsset(name: String): String =
    readRawFileText("termreport", name)
