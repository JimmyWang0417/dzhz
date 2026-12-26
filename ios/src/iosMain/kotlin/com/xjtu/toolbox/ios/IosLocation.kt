package com.xjtu.toolbox.ios

import kotlin.coroutines.resume
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.CoreLocation.CLAuthorizationStatus
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSError
import platform.Foundation.timeIntervalSinceNow
import platform.darwin.NSObject

/** 只在用户点了要定位的操作时取一次位置，用完就关，不持续定位。 */
internal object IosLocation {
    private const val TIMEOUT_MS = 20_000L

    /** 系统可能先给一份旧位置，超过这么久的不算。 */
    private const val MAX_AGE_SECONDS = 60.0

    /**
     * 当前位置（WGS84 纬度, 经度）。没给权限、定位关着、误差超过 [maxErrorMeters] 米都是 null。
     * 用户只给了「大致位置」时误差有几公里，也会落到 null。
     */
    suspend fun current(maxErrorMeters: Double = 100.0): Pair<Double, Double>? = withContext(Dispatchers.Main) {
        val request = LocationRequest()
        try {
            if (!request.authorize()) return@withContext null
            val found = withTimeoutOrNull(TIMEOUT_MS) { request.locate() } ?: return@withContext null
            if (found.horizontalAccuracy !in 0.0..maxErrorMeters) return@withContext null
            if (found.timestamp.timeIntervalSinceNow < -MAX_AGE_SECONDS) return@withContext null
            found.coordinate.useContents { latitude to longitude }
        } finally {
            request.close()
        }
    }
}

/** 一次定位。系统只弱引用回调对象，要由这里拿着。全程在主线程。 */
private class LocationRequest {
    private val manager = CLLocationManager()
    private val listener = LocationListener()

    init {
        manager.delegate = listener
        manager.desiredAccuracy = kCLLocationAccuracyBest
    }

    /** 没问过就弹系统权限框，等用户选完。 */
    suspend fun authorize(): Boolean {
        val status = manager.authorizationStatus
        if (status != kCLAuthorizationStatusNotDetermined) return status.allowed
        return suspendCancellableCoroutine { waiting ->
            listener.onAuthorization = { next ->
                // 刚挂上回调时系统会先报一次「还没问过」
                if (next != kCLAuthorizationStatusNotDetermined && waiting.isActive) waiting.resume(next.allowed)
            }
            manager.requestWhenInUseAuthorization()
        }
    }

    suspend fun locate(): CLLocation? = suspendCancellableCoroutine { waiting ->
        listener.onLocation = { if (waiting.isActive) waiting.resume(it) }
        manager.requestLocation()
    }

    fun close() {
        listener.onAuthorization = null
        listener.onLocation = null
        manager.stopUpdatingLocation()
        manager.delegate = null
    }

    private val CLAuthorizationStatus.allowed: Boolean
        get() = this == kCLAuthorizationStatusAuthorizedWhenInUse || this == kCLAuthorizationStatusAuthorizedAlways
}

private class LocationListener : NSObject(), CLLocationManagerDelegateProtocol {
    var onAuthorization: ((CLAuthorizationStatus) -> Unit)? = null
    var onLocation: ((CLLocation?) -> Unit)? = null

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
        onAuthorization?.invoke(manager.authorizationStatus)
    }

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        onLocation?.invoke(didUpdateLocations.lastOrNull() as? CLLocation)
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
        onLocation?.invoke(null)
    }
}
