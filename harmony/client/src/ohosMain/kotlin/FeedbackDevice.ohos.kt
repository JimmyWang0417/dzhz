@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.feedback.FeedbackDeviceInfo
import kotlinx.cinterop.toKString
import platform.BasicServicesKit.DeviceInfo.OH_GetOSFullName
import platform.BasicServicesKit.DeviceInfo.OH_GetProductModel

internal fun readFeedbackDevice() = FeedbackDeviceInfo(
    model = OH_GetProductModel()?.toKString().orEmpty(),
    system = OH_GetOSFullName()?.toKString().orEmpty(),
)
