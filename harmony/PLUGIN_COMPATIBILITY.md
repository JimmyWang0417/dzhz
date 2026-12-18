# 插件兼容性核对

依据[市场目录](https://github.com/xjtu-dzhz/dzhz-server/blob/HEAD/services/web/public/plugin-market.json) 2026-12-15 23:28:17 +08:00 快照。下表链接定位到对应发布标签。逐包核对了市场大小、SHA-256、原始清单的 ECDSA/SHA-256 签名和清单所列文件的长度与摘要。公钥来自包内，首次信任仍需用户判断。离线检查未加载插件代码。

## 鸿蒙接入范围

| 入口 | 已接入代码 | 待验证或受限 |
| --- | --- | --- |
| Plugins、PluginDetail | 复用原移动端列表、市场、详情和安装确认。市场与手选 ZIP 共用签名和文件校验。已确认的普通网页包保存在应用私有目录 | 在设备上检查选择器取消、覆盖升级、重启、卸载及签名验证 |
| PluginWeb | 打开前重新检查已安装包，沿用网页地址与 WebVPN 选择，浏览器主框架按声明的来源限制跳转 | 不接插件专属 CAS，相关包拒绝安装。WebVPN 只做地址转换，未实现与 Android 相同的会话预热和 Cookie 交接，网关可能要求重新认证 |
| Plugin、PluginTools | 标明 Android DEX 的平台限制 | 未加载 DEX、未运行市场代码、未开放工具调用或网页脚本注入 |

ZIP 只读取单磁盘 ZIP32 中未加密的存储和 Deflate 条目。读取使用 CPF 的系统 zlib。包内路径不会成为本机路径。写入新版本后再替换注册表，注册表写入失败保留旧版本。重启时只清理注册表未引用的版本包。已有注册表必须明确包含 `plugins` 数组。字段缺失、为 null 或类型错误时停止清理和安装，保留原包。设备断电、存储空间不足与真实系统回执仍待验证。

## 构建与运行的分界

[模板的构建任务](https://github.com/xjtu-dzhz/dzhz-plugin-template/blob/v1.0.2/.github/workflows/build.yml) 调用 Android Gradle 的 assembleDebug，再用 package.py 把 plugin.apk、清单、签名和附加资源封入 ZIP。七个代码插件都依赖 Android 的 plugin-api 模块。其同步任务会在缺少源码时拉取宿主 API，多数指向 dev，番茄钟固定了提交。核对版本时要同时看实际生成的包。彭康的发布任务直接校验并发布已有 ZIP。教材助手和番茄钟的标签中有打包脚本，未见发布工作流。

七份 APK 均含 classes.dex，检查 ZIP 和内层 APK 的文件名未发现可替用的 HTML、JS 或 Wasm 入口。宿主的 PluginUi.kt 定义界面节点，PluginApi.kt 的 render() 由插件代码生成节点，PluginContext 还暴露 Android Context。仅复用节点渲染无法得到运行时的界面与点击行为。

| 插件与版本 | 核实的依赖 | 可行方向与限制 |
| --- | --- | --- |
| [网页插件 1.0.0](https://github.com/xjtu-dzhz/dzhz-plugin-web-template/tree/v1.0.0) | package.py 直接签名，起始地址为一网通办，限制来源并默认开启可选 WebVPN | 原包无需重编。由共享浏览器处理来源范围、主题和 VPN，仍需接通安装与启动 |
| [插件模板 1.0.2](https://github.com/xjtu-dzhz/dzhz-plugin-template/tree/v1.0.2) | Kotlin 生成 UiNode，工具使用 JSON | 优先用模板验证共享节点、点击事件和宿主接口。保留 Android 旧接口，避免破坏已发布的包 |
| [彭康资料库 1.2.4](https://github.com/xjtu-dzhz/dzhz-plugin-pkxdt/tree/v1.2.4) | HttpURLConnection、MediaStore、Window 返回处理 | 作者可共用查询和界面源码，文件和返回委托宿主。若作者提供正式网页版，可按原 web 协议发布 |
| [计算器 0.2.0](https://github.com/xjtu-dzhz/dzhz-plugin-calculator/tree/v0.2.0) | EvalEx、big-math 和 BigDecimal | 作者需要跨平台计算后端及精度对照测试，或自行发布等价网页插件 |
| [校园网络遥控器 0.1.4](https://github.com/Hz6826/campusnet-remote-plugin/tree/v0.1.4) | 通过 Android Messenger 和 Binder 连接另一款应用 | 需要对应服务和双方认可的通信接口，仅移植客户端无效 |
| [小组约时间 1.4.0](https://github.com/guoqiang-sourse/dzhz-plugin-group-time/tree/v1.4.0) | 日期计算、AtomicFile、系统日历、剪贴板、在线 API 和 Android KeyStore | 可先抽取时间匹配。在线密钥和日历交互须分别评估，不能仅移植本地算法就算完成 |
| [教材助手 0.3.1](https://github.com/guoqiang-sourse/dzhz-plugin-textbook/tree/v0.3.1) | 签名清单有色板、笔宽和伴读声明。笔记页和工具依赖代码 | 可向上游提议单独声明批注能力。现有 DEX 包不自动启用，不提取 PDF 正文或交给模型 |
| [番茄钟 1.0.1](https://github.com/guoqiang-sourse/dzhz-plugin-pomodoro/tree/v1.0.1) | 宿主计时接口、AlarmManager、系统设置与本地存储 | 可共享计时状态与页面，提醒交宿主。自动勿扰继续暂缓 |

## 方案取舍

1. 现有 web 协议能保留独立更新，维护成本最低。只运行作者明确发布的网页入口。web-ui 是向指定页面注入脚本，不能拿来承载普通插件页面。
2. 若上游愿意改模板，可把纯 Kotlin 节点、事件与业务放进 KMP 模块，Android 保留原 DEX 入口，鸿蒙在构建期编入审核过的模块。维护成本中等，插件代码升级需要重发 HAP。先用模板验证，再考虑业务插件。此方案尚未实施。
3. 若必须独立热更新，需由上游定义受限、可签名的声明式节点和动作，维护版本与权限边界。成本较高。[当前协议](../docs/plugins.md)明确拒绝 declarative，不能直接启用。新执行协议、脚本注入和工具执行均留待单独评审。

共享目录和包规则已通过八份真实清单的 JVM 离线解析。该结果不代表鸿蒙设备已验签或运行插件，五个插件路由仍需逐项验收。
