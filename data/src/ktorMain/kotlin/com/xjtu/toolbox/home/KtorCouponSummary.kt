package com.xjtu.toolbox.home

/** 待领、待用都查过才有总数。只查到一类时保留上次的角标，完整的零则清空角标。 */
internal inline fun mobileCouponSummary(
    value: String,
    detail: String?,
    count: Int?,
    previousCount: () -> Int?,
): HomeStat = HomeStat(value, detail, count = count ?: previousCount())
