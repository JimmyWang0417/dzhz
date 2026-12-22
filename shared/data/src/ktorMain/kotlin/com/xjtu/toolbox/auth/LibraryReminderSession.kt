package com.xjtu.toolbox.auth

import com.xjtu.toolbox.library.LibraryService
import com.xjtu.toolbox.library.MyBookingInfo

/** Keep a successful empty booking distinct from a skipped or interrupted silent session. */
internal suspend fun CampusSession.readReminderBooking(): Result<MyBookingInfo?> =
    LibraryService(exchange = ::libraryRequest).silentReader().fetchMyBooking()
