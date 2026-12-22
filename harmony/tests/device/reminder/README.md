# 自建待办提醒探针

在空白 API 26 模拟器里使用独立测试工程 `org.dzhz.test.localnoticeprobe`。只声明 `ohos.permission.PUBLISH_AGENT_REMINDER`。将本目录的 Index.ets 与当前 [PluginNotice.ets](../../../host/entry/src/main/ets/pages/PluginNotice.ets) 一同放入工程的 entry/src/main/ets/pages。不要替换正式应用的入口。测试会读取并撤销本测试包的通知。

安装并启动一次，允许该测试包发送通知。提取这次启动从 `NOTICEPROBE enabled=true` 到 `NOTICEPROBE finished` 的日志。最后清空测试包并卸载。两个合成身份复用通知编号，分别验证即时投递、重复同步、用户划掉通知后不重发、切换时清理与编号重用。这里直接调用宿主，不经过真实账号系统。

仅在直接登记返回 1700002 的环境运行 `python3 check_quota.py 本次日志`。检查器兼容首次探针未返回 limited 的回执。最新应用在收到系统拒绝时的提示和前台补发由 JVM 及 Node 用例另验。若系统允许登记，此脚本不适用，应另外验证定时投递、重启、锁屏及撤销。
