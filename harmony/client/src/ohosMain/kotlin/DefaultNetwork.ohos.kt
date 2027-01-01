package com.xjtu.toolbox.harmony

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.NetworkKit.NetConnection.NETCONN_MAX_CAP_SIZE
import platform.NetworkKit.NetConnection.NETCONN_NET_CAPABILITY_INTERNET
import platform.NetworkKit.NetConnection.NetConn_NetCapabilities
import platform.NetworkKit.NetConnection.NetConn_NetHandle
import platform.NetworkKit.NetConnection.OH_NetConn_GetDefaultNet
import platform.NetworkKit.NetConnection.OH_NetConn_GetNetCapabilities
import platform.NetworkKit.NetConnection.OH_NetConn_HasDefaultNet

/** Reads the default network's Internet capability. An unsuccessful query returns null. */
@OptIn(ExperimentalForeignApi::class)
internal fun defaultNetworkOnline(): Boolean? = memScoped {
    val hasDefault = alloc<IntVar>()
    if (OH_NetConn_HasDefaultNet(hasDefault.ptr) != 0) return@memScoped null
    if (hasDefault.value == 0) return@memScoped false

    val network = alloc<NetConn_NetHandle>()
    if (OH_NetConn_GetDefaultNet(network.ptr) != 0) return@memScoped null

    val capabilities = alloc<NetConn_NetCapabilities>()
    if (OH_NetConn_GetNetCapabilities(network.ptr, capabilities.ptr) != 0) return@memScoped null
    val count = capabilities.netCapsSize
    if (count !in 0..NETCONN_MAX_CAP_SIZE) return@memScoped null
    (0 until count).any { capabilities.netCaps[it] == NETCONN_NET_CAPABILITY_INTERNET }
}
