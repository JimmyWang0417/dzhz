# 插件兼容性核对

依据[市场目录](https://github.com/xjtu-dzhz/dzhz-server/blob/HEAD/services/web/public/plugin-market.json) 2026-12-15 23:28:17 +08:00 快照。下表链接定位到对应发布标签。逐包核对了市场大小、SHA-256、原始清单的 ECDSA/SHA-256 签名和清单所列文件的长度与摘要。公钥来自包内，首次信任仍需用户判断。离线检查未加载插件代码。

## 鸿蒙接入范围

| 入口 | 已接入代码 | 待验证或受限 |
| --- | --- | --- |
| Plugins、PluginDetail | 复用原移动端列表、市场、详情和安装确认。市场与手选 ZIP 共用签名和文件校验。已确认的普通网页包保存在应用私有目录 | 在设备上检查选择器取消、覆盖升级、重启、卸载及签名验证 |
| PluginWeb | 打开前重新检查已安装包，沿用网页地址与 WebVPN 选择，浏览器主框架按声明的来源限制跳转 | 不接插件专属 CAS，相关包拒绝安装。WebVPN 只做地址转换，未实现与 Android 相同的会话预热和 Cookie 交接，网关可能要求重新认证 |
| Plugin、PluginTools | 两条均未实现，仅保留路由和限制提示 | 未加载 DEX、未运行市场代码、未开放工具调用或网页脚本注入 |

ZIP 只读取单磁盘 ZIP32 中未加密的存储和 Deflate 条目。读取使用 CPF 的系统 zlib。包内路径不会成为本机路径。写入新版本后再替换注册表，注册表写入失败保留旧版本。重启时只清理注册表未引用的版本包。已有注册表必须明确包含 `plugins` 数组。字段缺失、为 null 或类型错误时停止清理和安装，保留原包。设备断电、存储空间不足与真实系统回执仍待验证。

## 插件与通用平台接口

目标是让同一份插件业务代码调用共享接口，由宿主映射各端系统能力。现有 [Android PluginContext](../plugin/api/src/main/java/com/xjtu/toolbox/plugin/api/PluginApi.kt) 仍包含 Android Context。[PluginHostBindings.kt](../core/src/commonMain/kotlin/com/xjtu/toolbox/plugin/PluginHostBindings.kt) 保留通用宿主接口。当前没有具体代码插件注册或执行器，这些内部接口也未向网页或第三方插件开放。

| 能力 | 共享层负责 | 鸿蒙负责 | 目前边界 |
| --- | --- | --- | --- |
| 窗口圆角 | 共享 Compose 页面通过 LocalWindowCornerRadiusPx 读取当前窗口值 | [窗口桥](host/entry/src/main/ets/pages/WindowCorners.ets)读取屏幕圆角，无法获取时返回 0 | 随宿主编译的页面可复用，未开放网页原生桥 |
| 私有状态 | 按插件 ID 隔离键，限制读写大小 | 私有文件原子替换、读取、移除 | 调用方不能指定其他插件的文件路径。停用保留状态，卸载才清除 |
| 提醒与静默 | 按插件隔离提醒编号及静默请求，使用通用截止时间和标题、正文 | [系统提醒](host/entry/src/main/ets/pages/PluginNotice.ets)登记、回读、撤销及失败回退 | 应用内静默。未授权全局勿扰，也不能用系统提醒执行任意插件代码 |
| 生命周期 | 共享会话封装存储、提醒和静默操作；撤销后拒绝旧会话继续写入 | 通过通用宿主命令同步系统提醒与清理 | 只是可复用的宿主内部映射，不是第三方 SDK 或代码执行接口 |
| 普通网页 | 路由只保存插件 ID。打开时重新验证安装记录、来源和 WebVPN 选项，旧记录失效后不得重新入队 | ArkWeb 内容区呈现、页面生命周期 | 未开放独立 CAS、脚本注入或宿主登录票据。需要网关重新认证的网页可能无法完成登录 |
| 主题、版本、文件和通知 | 主应用已有可用接口 | 可复用已有系统绑定 | 尚无面向第三方 Kotlin 作者的通用调用约定 |
| 校园工具、资料与请求 | 需要按插件声明和授权核对数据范围、身份及会话隔离 | 不能将主应用完整会话交给插件 | 尚未接入。现有校方网页免密授权不扩展到插件 |

普通网页插件的安装、启停、升级和卸载继续使用原有包校验与安装记录。代码插件仅保留生命周期映射接口。验包通过不会启用任何 DEX 页面或工具。

宿主在启动和插件清单刷新时核对活动会话，清理中间测试版残留的专注静默和本宿主登记的旧提醒。系统查询失败时保留回执，下一次启动或刷新继续核对，即使插件清单已空。停用保留私有数据，主动卸载才删除。合成测试覆盖两个插件的存储与提醒隔离、旧回调失效、系统撤销失败后的清理，以及静默存储失败时继续尝试系统撤销。模拟器此前登记返回 1700002，仍需在允许代理提醒的系统上核实实际投递、回读和撤销。

## 构建与运行的分界

[模板的构建任务](https://github.com/xjtu-dzhz/dzhz-plugin-template/blob/v1.0.2/.github/workflows/build.yml) 调用 Android Gradle 的 assembleDebug，再用 package.py 把 plugin.apk、清单、签名和附加资源封入 ZIP。七个代码插件都依赖 Android 的 plugin-api 模块。其同步任务会在缺少源码时拉取宿主 API，多数指向 dev，番茄钟固定了提交。核对版本时要同时看实际生成的包。彭康的发布任务直接校验并发布已有 ZIP。教材助手和番茄钟的标签中有打包脚本，未见发布工作流。

七份 APK 均含 classes.dex，检查 ZIP 和内层 APK 的文件名未发现可替用的 HTML、JS 或 Wasm 入口。宿主的 PluginUi.kt 定义界面节点，PluginApi.kt 的 render() 由插件代码生成节点，PluginContext 还暴露 Android Context。仅复用节点渲染无法得到运行时的界面与点击行为。

| 插件与版本 | 核实的依赖 | 可行方向与限制 |
| --- | --- | --- |
| [网页插件 1.0.0](https://github.com/xjtu-dzhz/dzhz-plugin-web-template/tree/v1.0.0) | package.py 直接签名，起始地址为一网通办，限制来源并默认开启可选 WebVPN | 原包无需重编。已接安装与受限浏览器入口，校方网关登录仍待验证 |
| [插件模板 1.0.2](https://github.com/xjtu-dzhz/dzhz-plugin-template/tree/v1.0.2) | Kotlin 生成 UiNode，工具使用 JSON | 优先用模板验证共享节点、点击事件和宿主接口。保留 Android 旧接口，避免破坏已发布的包 |
| [彭康资料库 1.2.4](https://github.com/xjtu-dzhz/dzhz-plugin-pkxdt/tree/v1.2.4) | HttpURLConnection、MediaStore、Window 返回处理 | 作者可共用查询和界面源码，文件和返回委托宿主。若作者提供正式网页版，可按原 web 协议发布 |
| [计算器 0.2.0](https://github.com/xjtu-dzhz/dzhz-plugin-calculator/tree/v0.2.0) | EvalEx、big-math 和 BigDecimal | 作者需要跨平台计算后端及精度对照测试，或自行发布等价网页插件 |
| [校园网络遥控器 0.1.4](https://github.com/Hz6826/campusnet-remote-plugin/tree/v0.1.4) | 通过 Android Messenger 和 Binder 连接另一款应用 | 需要对应服务和双方认可的通信接口，仅移植客户端无效 |
| [小组约时间 1.4.0](https://github.com/guoqiang-sourse/dzhz-plugin-group-time/tree/v1.4.0) | 日期计算、AtomicFile、系统日历、剪贴板、在线 API 和 Android KeyStore | 可先抽取时间匹配。在线密钥和日历交互须分别评估，不能仅移植本地算法就算完成 |
| [教材助手 0.3.1](https://github.com/guoqiang-sourse/dzhz-plugin-textbook/tree/v0.3.1) | 签名清单有色板、笔宽和伴读声明。笔记页和工具依赖代码 | 可向上游提议单独声明批注能力。现有 DEX 包不自动启用，不提取 PDF 正文或交给模型 |
| [番茄钟 1.0.1](https://github.com/guoqiang-sourse/dzhz-plugin-pomodoro/tree/v1.0.1) | 宿主计时接口、AlarmManager、系统设置与本地存储 | 原包依赖 Android DEX，鸿蒙未内置计时页面或注册此插件。全局自动勿扰暂缓 |

## 方案取舍

1. 现有 web 协议能保留独立更新，维护成本最低。只运行作者明确发布的网页入口。web-ui 是向指定页面注入脚本，不能拿来承载普通插件页面。
2. 若上游愿意改模板，可把纯 Kotlin 节点、事件与业务放进 KMP 模块，Android 保留原 DEX 入口，鸿蒙在构建期编入审核过的模块。维护成本中等，插件代码升级需要重发 HAP。先用模板验证，再考虑业务插件。此方案尚未实施。
3. 若必须独立热更新，需由上游定义受限、可签名的声明式节点和动作，维护版本与权限边界。成本较高。[当前协议](../docs/plugins.md)明确拒绝 declarative，不能直接启用。新执行协议、脚本注入和工具执行均留待单独评审。

共享目录和包规则已通过八份真实清单的 JVM 离线解析。该结果不代表鸿蒙设备已验签或运行插件，五个插件路由仍需逐项验收。
