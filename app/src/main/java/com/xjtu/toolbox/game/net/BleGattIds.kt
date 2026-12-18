package com.xjtu.toolbox.game.net

import java.util.UUID

internal object BleGattIds {
    /** 标准 CCCD 描述符。 */
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** GATT 默认（未协商）MTU 是 23 字节，去掉 3 字节 ATT 头只剩 20 字节可用净荷。 */
    const val DEFAULT_ATT_MTU = 23

    /** 协商时申请的 MTU；大多数机型能给到这个数附近，拿不到就退回协商结果实际值。 */
    const val REQUESTED_MTU = 247
}
