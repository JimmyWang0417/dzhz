# 鸿蒙 HTTP 客户端 A/B

两条路径在同一台获准使用的鸿蒙设备、同一个临时测试应用中运行。记录设备型号、系统版本、ABI、SDK、构建类型和 Ktor 版本。临时应用仅访问隔离网络中的同一个合成测试主机及端口。每次采集启动一个空日志的夹具进程。

```sh
python3 server.py --bind TEST_LAN_IP --cert test-server.pem --key test-server-key.pem > server.jsonl
```

证书和私钥仅为合成测试材料。夹具固定 TLS 1.3、HTTP/1.1 并禁用会话票据。两臂指向同一测试 CA，保留主机名校验。NetworkKit 经 `caPath` 读取测试 CA，禁用缓存和代理，并请求 HTTP/1.1 二进制响应。Curl 经 `caInfo` 读取同一测试 CA。运行环境须直连夹具并清除 Curl 可继承的代理配置。服务端日志用来验证实际协议及请求头。项目默认系统 CA 路径的兼容性单独验证。

## 独立测试 HAP

从本目录运行以下命令。构建脚本创建新的临时工程，用本机已有的 CPF Kotlin/Native、ARM64 KLIB 缓存和 HarmonyOS API 26 SDK 串行构建，默认打印未签名 HAP 路径。阶段输出保留在临时工程的 `build.log`。使用 `--stage-only` 可仅生成工程，使用 `--native-only` 可止于 ARM64 Kotlin/Native 动态库。

```sh
python3 fixture/build.py --address TEST_LAN_IP --port 8443 --ca test-ca.pem
```

脚本仅接受 RFC1918 或回环 IPv4 字面量，构建时把同一 HTTPS origin 固定进 ArkTS 和 C++，并打包一张测试 CA 公钥证书。服务端证书的 IP SAN 须匹配该地址。临时应用使用独立包名 `org.dzhz.test.httpfixture`，只声明现有网络能力 `ohos.permission.INTERNET`。两臂禁用重定向，NetworkKit 的禁用选项需要 API 23 或更新版本。应用不读取启动参数中的地址、账户或证书。

在获准测量的设备上启动应用并点击「开始对照」。N-API 工作线程调用 `CurlBench.fetch`，把响应字节经 ArrayBuffer 交给采样器。两臂共用同一个 ArkTS 调度点和单调时钟，Curl 计时包含桥接往返，NetworkKit 计时包含请求对象创建至销毁。每次运行创建独立的私有目录，计时窗口外写 `samples.jsonl` 和 `samples.meta.json`，元数据标记采样是否完整。点击「停止」会等待当前请求完成。采样结束后可用页面上的两个导出按钮将文件保存到系统选择的位置。

两臂以并发 1 发出相同的 GET 请求，发送 `Accept: */*` 和 `Accept-Encoding: identity`。连接超时均配置为 10 秒。Curl 配置 10 秒请求超时，NetworkKit 配置 10 秒读取超时。共同采样器将端到端达到 10 秒的样本记为超时，等待当前调用结束以维持并发 1。记录全部尝试的耗时、失败类型、状态码、响应字节数和可取得的夹具标识。完整响应与固定字节序列的校验在计时之后进行。

## 样本与分析

四种负载为 `/bench/{fresh,reuse}/{4096,1048576}`。每格 20 个配对区组，固定种子平衡 AB/BA 顺序。每臂每组预热 10 次、计量 100 次，共 17,600 条样本。保留失败和预热样本，禁止补样。夹具记录请求头、响应长度、TLS 版本、密码套件、会话恢复与连接标识。fresh 要求每条计量请求使用新连接。reuse 要求每臂在区组内的最后一次预热成功，且可对齐的计量请求持续使用该连接。复用不匹配时仍报告默认行为及实测复用率。

```sh
python3 analyze.py --source device samples.jsonl server.jsonl
```

分析要求样本来源一致、完整且符合固定调度顺序，输出每臂成功请求的 p50 和 p95、计量错误率及失败类型。1 MiB 吞吐用成功交付的字节除以全部计量尝试的累计耗时。主要终点为 4 KiB 暖连接。连接条件一致、密码套件一致且无未匹配夹具记录时，计算区组 NetworkKit/Curl p95 比值的中位数，并用配对区组 bootstrap 计算 95% 置信区间。区间上界低于 0.90 且错误率未升高时，设备采集可标记为值得继续评估。模拟日志使用 `--source simulation`，输出仅用于验证流程。

离线检查可在本目录运行：

```sh
python3 smoke_in_memory.py
python3 -m unittest discover
node paired.test.mjs
```

Node 测试模拟 NetworkKit 和 Curl 回调，采样时间由测试时钟提供。`python3 smoke.py` 需要允许本地 TCP 的环境，只检查夹具连接行为。
