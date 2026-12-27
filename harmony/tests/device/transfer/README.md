# H12b 后台传输隔离验证

空白 API 26 模拟器，独立 ArkTS 应用。将 [Index.ets](Index.ets) 和生产 [BackgroundTransfer.ets](../../../host/entry/src/main/ets/pages/BackgroundTransfer.ets) 原样放入 pages，入口加载 pages/Index。只声明 ohos.permission.KEEP_BACKGROUND_RUNNING 和入口 Ability 的 dataTransfer 后台模式。无需网络和账号。

1. 点 Notifications 允许通知，点 Start probe。两个任务每 1.1 秒各模拟增加 1024 字节，分别在第 15、30 次上报后退出。
2. 约 4 秒时执行 `hdc shell power-shell suspend`，用 `hdc shell hidumper -s 3301 -a '-a'` 核对 INACTIVE，约 21 秒后执行 `hdc shell power-shell wakeup`。查看 `hdc shell hilog -x -T TransferProbe`。
3. 再次点 Start probe，切到桌面，展开通知栏核对进度和退出清理。

2026-12-21 两轮系统任务均从 0 变为 1，第 15 次仍为 1，最终为 0。第一轮熄屏期间第 5、10、15、20 次均有采样。第二轮通知栏显示 11264 字节 24%、21504 字节 46%，首项退出后显示 19456 字节 63%、28672 字节 93%，结束后为空。应用 getActiveNotifications 返回 0，不能用该计数判断系统进度是否可见。

未覆盖真实 Ktor 传输、深度休眠、切网、换签或进程终止后续传。

## API 24 系统托管通知

判断后台任务是否成立时，分别核对任务归属和应用能否更新通知。同一个通知 ID 必须只对应当前 Ability 的一个活动 dataTransfer 任务。系统返回 LIVE_VIEW 槽位，但内容类型与应用可更新的系统实况窗不一致时，若应用通知列表中不存在同 ID 项且任务归属检查通过，就只保留任务，由系统管理通知。应用不写进度、不创建替代通知。发现同 ID 通知、归属不明或任务类型不符时仍释放本次任务。

API 24 x86_64 模拟器上，普通登记和显式请求实况窗都返回槽位 4、内容类型 8，SDK 的系统实况窗枚举值为 5。不要把这些数值写成平台通用常量。连续三次查询均能匹配系统任务，应用通知列表无同 ID 项。使用去掉 API 26.0.1 专用进度调用的隔离包复测，快速重开计数为 0 → 1 → 1 → 0。电源服务确认 SLEEP，熄屏期间第 5、10、15、20 次采样均有一个任务，结束后归零。本轮为合成计数，未验证文件下载和系统通知外观。

## API 26 登记与撤销回归

2026-12-21 更新系统撤销监听与任务 ID 恢复后，重新将正式 BackgroundTransfer.ets 与本目录 Index.ets 组装为无网络权限的独立包。模拟器验证如下。

- 熄屏约 21 秒，电源服务报告 SLEEP。第 15、20 次采样各有一个系统任务，最后清理后归零。
- 重新开始并切至桌面，开始前为 0，第 1、5、10、15、20、25、30 次均为 1，结束后为 0。前台复核结束状态一致。测试包已卸载。
- 任务 ID 缺失、提前收到系统撤销和枚举失败仅用 Node 模拟。未在设备制造这些系统错误，也没有使用真实下载链接或校园凭据。
- 点击 Restart probe，结束第一轮后不等待清理完成就启动第二轮。模拟器上 initial、first、second、final 的系统任务数依次为 0、1、1、0。旧任务的取消回调晚于新任务登记这一时序仅在 Node 回归中注入，未声称模拟器复现了该时序。
