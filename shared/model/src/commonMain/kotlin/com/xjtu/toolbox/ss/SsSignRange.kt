package com.xjtu.toolbox.ss

/** 需定位签到的活动：人离签到点多远、算不算在场。坐标都是 (纬度, 经度)。 */
object SsSignRange {
    /**
     * 人在不在签到范围内。签到点的坐标系没实测（国内地图多用 GCJ-02，手机定位是 WGS-84，两者差几百米），
     * 手机坐标按两套各算一次，任一落在范围内就算在场：只在边界上宽一点，不会把真不在场的人放进来。
     */
    fun withinSignRange(here: Pair<Double, Double>, spot: Pair<Double, Double>, radiusMeters: Int): Boolean =
        signDistanceMeters(here, spot) <= radiusMeters

    /** 离签到点多远（两套坐标系取近的那个，见 [withinSignRange]）。 */
    fun signDistanceMeters(here: Pair<Double, Double>, spot: Pair<Double, Double>): Double =
        minOf(distanceMeters(here, spot), distanceMeters(wgsToGcj(here), spot))

    /** 两点球面距离（米，haversine）。 */
    fun distanceMeters(a: Pair<Double, Double>, b: Pair<Double, Double>): Double {
        fun rad(d: Double) = d * kotlin.math.PI / 180
        val dLat = rad(b.first - a.first)
        val dLng = rad(b.second - a.second)
        val h = kotlin.math.sin(dLat / 2).let { it * it } +
            kotlin.math.cos(rad(a.first)) * kotlin.math.cos(rad(b.first)) * kotlin.math.sin(dLng / 2).let { it * it }
        return 2 * 6_371_000.0 * kotlin.math.asin(kotlin.math.sqrt(h))
    }

    /** WGS-84 → GCJ-02（国测局公开的偏移算法，国内范围内适用）。 */
    internal fun wgsToGcj(p: Pair<Double, Double>): Pair<Double, Double> {
        val (lat, lng) = p
        val a = 6378245.0
        val ee = 0.00669342162296594323
        val x = lng - 105.0
        val y = lat - 35.0
        var dLat = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * kotlin.math.sqrt(kotlin.math.abs(x))
        dLat += (20.0 * kotlin.math.sin(6.0 * x * kotlin.math.PI) + 20.0 * kotlin.math.sin(2.0 * x * kotlin.math.PI)) * 2.0 / 3.0
        dLat += (20.0 * kotlin.math.sin(y * kotlin.math.PI) + 40.0 * kotlin.math.sin(y / 3.0 * kotlin.math.PI)) * 2.0 / 3.0
        dLat += (160.0 * kotlin.math.sin(y / 12.0 * kotlin.math.PI) + 320 * kotlin.math.sin(y * kotlin.math.PI / 30.0)) * 2.0 / 3.0
        var dLng = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * kotlin.math.sqrt(kotlin.math.abs(x))
        dLng += (20.0 * kotlin.math.sin(6.0 * x * kotlin.math.PI) + 20.0 * kotlin.math.sin(2.0 * x * kotlin.math.PI)) * 2.0 / 3.0
        dLng += (20.0 * kotlin.math.sin(x * kotlin.math.PI) + 40.0 * kotlin.math.sin(x / 3.0 * kotlin.math.PI)) * 2.0 / 3.0
        dLng += (150.0 * kotlin.math.sin(x / 12.0 * kotlin.math.PI) + 300.0 * kotlin.math.sin(x / 30.0 * kotlin.math.PI)) * 2.0 / 3.0
        val radLat = lat / 180.0 * kotlin.math.PI
        val magic = 1 - ee * kotlin.math.sin(radLat) * kotlin.math.sin(radLat)
        val sqrtMagic = kotlin.math.sqrt(magic)
        dLat = dLat * 180.0 / ((a * (1 - ee)) / (magic * sqrtMagic) * kotlin.math.PI)
        dLng = dLng * 180.0 / (a / sqrtMagic * kotlin.math.cos(radLat) * kotlin.math.PI)
        return (lat + dLat) to (lng + dLng)
    }
}
