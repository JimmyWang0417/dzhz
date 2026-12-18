@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.game.net

import android.bluetooth.BluetoothManager
import android.content.Context
import com.xjtu.toolbox.platform.*
import java.util.UUID

internal class AndroidBleGatt(private val context: Context) : BleGatt {
    override fun permitted() = OnlinePermissions.hasAllBlePermissions(context)
    override fun enabled() = permitted() &&
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled == true

    override fun advertise(profile: BleProfile): BleListener? {
        if (!enabled()) return null
        val server = BleGattHostServer(context, profile)
        return try {
            server.start(UUID.fromString(profile.service.toString()))
            server
        } catch (_: Exception) {
            server.close()
            null
        }
    }

    override suspend fun connect(profile: BleProfile, timeoutMs: Long): BleLink? {
        if (!enabled()) return null
        return try {
            BleGattClientCentral(context, profile).connect(UUID.fromString(profile.service.toString()), timeoutMs)
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }
}
