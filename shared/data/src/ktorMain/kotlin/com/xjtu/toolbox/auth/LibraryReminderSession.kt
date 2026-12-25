package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.MyBookingInfo

/** 区分“成功但无预约”与“静默会话被跳过或中断”。 */
internal suspend fun CampusSession.readReminderBooking(): Result<MyBookingInfo?> =
    LibraryService(exchange = ::libraryRequest).silentReader().fetchMyBooking()
