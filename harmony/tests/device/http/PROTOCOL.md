# 鸿蒙 HTTP 客户端 A/B

在同一台获准使用的鸿蒙设备上运行同一个临时测试应用的两条路径。记录设备型号、系统版本、ABI、SDK、构建类型和 Ktor 版本。只访问隔离网络中的同一个测试主机及端口。服务端可以从同一目录运行：

```sh
python3 server.py --bind TEST_LAN_IP --cert test-server.pem --key test-server-key.pem > server.jsonl
```

证书和私钥仅为合成测试材料。服务端固定 TLS 1.3、HTTP/1.1 并禁用会话票据。客户端用同一测试 CA 做应用级验证并保持主机名校验，禁止安装系统证书或关闭校验。Ktor 在临时应用中将现有 Curl 的 caInfo 指向测试 CA。NetworkKit 用 caPath 指向同一 CA、usingProtocol 指定 HTTP1_1、usingCache 和 usingProxy 设为 false、expectDataType 设为 ARRAY_BUFFER。确认 Curl 直连及 HTTP/1.1 均由服务端记录验证。另需对项目默认系统 CA 路径做独立兼容性验证。

用相同 GET 请求头、Accept-Encoding: identity、同一超时和并发 1。每次使用单调时钟测从客户端发起到完整响应体可读。区组外初始化 Ktor 客户端，在区组内复用。NetworkKit 为每次请求创建 HttpRequest，完成后 destroy，把任务创建与清理成本计入该路径。两边验证返回码和相同响应字节。若集成方案涉及 Kotlin/ArkTS 桥接，另测共同 Kotlin 调用点覆盖整个桥接往返，独立报告。

组合为 /bench/{fresh,reuse}/{4096,1048576}。两路径执行同样的 20 个配对区组，每臂每区组预热 10 次、计量 100 次，固定随机种子并平衡 AB/BA 顺序。记录每次耗时、失败类型、HTTP 状态、响应字节及 X-Bench-Connection 和 X-Bench-Request。用服务端 JSONL 对齐 TLS 版本、密码套件、会话恢复和连接 ID。fresh 必须每请求新连接，reuse 要求每臂区组内计量请求持续采用预热建立的连接。若复用不匹配，单列默认行为及复用率，不把数据并作同复用条件结果。记录失败和重试，不偷偷补样或只展示成功请求。

预定主要终点为 4 KiB 暖连接的端到端 p95。报告每格两边的 p50、p95、错误率，另列 1 MiB 吞吐。按配对区组对两边 p95 比值做 bootstrap 95% 置信区间，避免把同一连接上的每条请求视为独立。建议以区间上界低于 0.90 且未观察到错误率恶化作为继续评估迁移的门槛。其余组合视为补充证据。

`python3 smoke_in_memory.py` 验证响应字节、HTTP 头及请求序号，无需 socket。`python3 smoke.py` 在允许本地 TCP 的环境验证连接行为，只检查夹具且不输出性能指标。
