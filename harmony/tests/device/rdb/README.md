# 鸿蒙 RDB 事务回归

[合成用例](../../src/jvmTest/kotlin/RdbDeviceTraceTest.kt)让生产 RowDocuments 和 ReplayTaskStore 在临时 SQLite 库执行，记录 SQL、事务边界和逐列期望值。Fixture 使用同一连接，Legacy 在 WAL 模式下使用独立读连接。测试覆盖 8 类集合、回放任务、两份任务库、旧记录导入、回滚、删除后再插入和重新开库。没有读取应用目录或真实账号。

`stage.py` 生成单独的无权限测试应用，内含 [生产 RDB 接口](../../../client/src/nativeInterop/cinterop/replayRdb.def)及两组固定操作。第二组强制走旧版 store 级 begin，以验证没有事务绑定读取时的兼容逻辑。它不能证明 API 17 系统本身可用。SQL 记录由 JVM 合成数据产生，设备端不执行 Kotlin 业务代码。每次请使用全新安装，测试后卸载。

在已配置 SDK、OHPM 和 Hvigor 的仓库根目录执行以下命令。默认生成 ARM64 测试包。仅为专用模拟器生成探针时，可将其实际 ABI 作为 stage.py 的第二个参数。主应用发布目标不变。

```sh
./gradlew -p harmony/tests --offline --max-workers=1 jvmTest --tests '*RdbDeviceTraceTest*' --rerun-tasks
work=$(mktemp -d)
python3 harmony/tests/device/rdb/stage.py "$work/app"
cd "$work/app"
ohpm install --all
hvigorw --mode module -p product=default -p module=entry@default -p buildMode=debug assembleHap --no-daemon
```

在指定测试环境启动 org.dzhz.test.rdbprobe 的 EntryAbility。成功页面与日志均显示 `RDBPROBE PASS native=0 separateReader=0`。每组先回放 JSON，再用两个线程分别打开同一数据库，各累加 20 次，最终应为 40。失败码从 1 开始，对应 JSON 操作序号，操作总数加 1 表示并发检查失败。重开数据库覆盖连接关闭与重新读取，进程强杀、跨进程争用、磁盘耗尽和性能应另外验证。
