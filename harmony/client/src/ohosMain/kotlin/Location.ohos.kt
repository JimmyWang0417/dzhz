package com.xjtu.toolbox.harmony

import kotlinx.coroutines.CancellationException

/** WGS84. The shared caller supplies the maximum tolerable horizontal error. */
internal suspend fun foregroundFix(maxErrorMeters: Int): Pair<Double, Double>? {
    if (maxErrorMeters <= 0) return null
    val result = try {
        Host.call("foregroundFix", maxErrorMeters.toString())
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        return null
    }
    val parts = result.split(',')
    if (parts.size != 2) return null
    val latitude = parts[0].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
    val longitude = parts[1].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
    return latitude to longitude
}
