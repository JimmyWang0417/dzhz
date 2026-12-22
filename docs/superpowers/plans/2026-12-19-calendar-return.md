# 系统日历手动处理和返回核对

按已确认的 H16c 手动方案，在现有自建日程同步预览中提供系统日历入口。由用户在系统日历里操作。拒绝后台删除、自动重建、自动覆盖和按空结果清理映射。

1. 在 SystemCalendarSync.kt 定义可选的打开能力和只读结果判定。用 SystemCalendarSyncTest.kt 验证原日历、原事件、时间、缺失、重复和更改。
2. 在 ScheduleCalendarSync.kt 复用已有预览、账号和学期校验。只对将来的单次已同步日程显示入口，确认前再次检查。保持 Android 原有同步路径。
3. 通过 PhoneCalendar.kt 与 Index.ets 打开固定系统日历主页，不交接事件字段。等待实际离开和重新进入前台，先清空取消和重置消息。用 bridge.test.mjs 检查快速返回、启动失败、取消、销毁及重置。
4. 串行运行 harmony/tools/test.sh、Android Kotlin 编译和 harmony/tools/package.sh arm64-v8a。分开记录模拟器专项、集成编译和待验设备操作。
