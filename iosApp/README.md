# iosApp

岱宗盒子的 iOS 端。界面是 Compose Multiplatform，与安卓、桌面、网页共用同一套屏；本目录是一层很薄的 SwiftUI 外壳，加上主屏小组件。

## 现状

已完成 CI 模拟器单测（`:ios:iosSimulatorArm64Test`）以及 iPhone / iPad 模拟器冷启动与演示账号冒烟验证；**真实 iPhone / iPad 侧载安装与真实校园账号联调仍待更多真机反馈**（跟踪见 Issue #1193）。

- **安装与分发**：优先推荐通过 **LiveContainer** 安装 `dzhz-ios-no-widget.ipa`（绕开免费账号 3 应用 / 10 App ID 限制），也支持 SideStore 直装或个人 Apple Developer 账号签名 / TestFlight；完整步骤与苹果开发者账号申请引导见 [`docs/ios.md`](../docs/ios.md)。
- **已写**：手机直连学校登录（短信验证、多账号、重开保持登录、校外走 WebVPN）；课表、成绩、学业进度、全校课程、考勤、评教、成绩单、体测、校历；校园卡、付款码、加餐券、图书馆、场馆、空闲教室、校车、黄页、教师主页、通知、收纳、活动报名；思源学堂、教材、学辅、下载、视频；内置浏览器、官方服务、WebVPN 转换；社区、反馈、匹配、小游戏、蓝牙联机、扫一扫；小岱；学期手账与年度手账；提醒、后台检查、系统日历、小组件；存档、WebDAV 同步。
- **没有**：插件（iOS 不允许加载安卓代码）、应用内更新、上课自动勿扰、研究生评教、校园体育的课程与阳光跑、学籍信息、校园链接；「我的」只有基本的几行，等公共版。
- 主界面用公共手机外壳，见 [`docs/mobile-shell.md`](../docs/mobile-shell.md)。
- 演示账号不联网，用来看界面。

## 首次试用

1. 从最新 `iOS Build` 构建产物（或 Release）获取 `dzhz-ios-no-widget.ipa`，按 [`docs/ios.md`](../docs/ios.md) 通过 LiveContainer 或 SideStore 安装；若使用 Mac + Xcode 或付费开发者账号，可安装带小组件的 `dzhz-ios.ipa`。
2. 登录学校账号。失败时停在原处，不会自动再试；点几次就发几次，别连着点。
3. 看课表，再彻底退出重开，确认还在登录状态。
4. 依次打开成绩、校园卡、图书馆、思源学堂、官方服务。
5. 退出登录、切换账号，确认看不到上一个账号的内容。

## 跑起来

1. 准备：Mac、Xcode、JDK 21，`brew install xcodegen`。
2. 在本目录运行 `xcodegen` 生成 `iosApp.xcodeproj`（工程文件不入库），用 Xcode 打开并运行。预构建脚本会调用 `./gradlew :ios:embedAndSignAppleFrameworkForXcode`。

## 代码在哪

| 位置 | 内容 |
|---|---|
| `ios/src/iosMain/kotlin/com/xjtu/toolbox/ios/` | iOS 壳：入口 `MainViewController`、最外层 `IosRoot`、接公共外壳的 `IosMainShell` 与 `IosShell`、路由表 `IosPages`、登录页 `IosGuest` |
| `shared/data/src/iosMain/…/campus/` | 学校数据源的公开入口。取数本身在 `ktorMain`，是内部实现，`:ios` 从这里拿 |
| `shared/*/src/iosMain`、`feature/*/src/iosMain` | 共享层里平台相关的 iOS 实现（`expect` 的 `actual`），以 `.ios.kt` 结尾 |
| `iosApp/` | XcodeGen 配置 `project.yml`、SwiftUI 入口 `iOSApp.swift`、`Info.plist` |
| `iosApp/Widget/` | 主屏与锁屏小组件（SwiftUI）。数据由 `IosWidgets.kt` 写进 App Group，字段名两边要一起改 |

## 开发提示

- 密码和令牌只进钥匙串（`secureKeyValueStore`）。当前环境没有钥匙串时只在内存里存，退出应用要重新登录。
- 明文 HTTP 的站点在 `Info.plist` 里逐个放行，不要全局关掉。
- `:data` 没有 iOS 目标，用得上又不碰 Java 的文件由 `ios/build.gradle.kts` 的 `portableData` 直接编进来；改这些文件时别引入 Java 接口。
- Kotlin 代码用 Android Studio 或 IntelliJ IDEA 写；Xcode 只负责运行和调试 Swift 外壳。
- 在 Xcode 里给 Kotlin 代码下断点，需要装 Touchlab 的 [xcode-kotlin](https://github.com/touchlab/xcode-kotlin) 插件。
- iOS 代码在 Windows、Linux 上也能编到 klib（`./gradlew :ios:compileKotlinIosArm64`），能查出缺 `actual`、签名不对、iOS API 调错这类问题；链接、打包、运行必须在 Mac 上。
- 只做安卓的人可以在用户级 `~/.gradle/gradle.properties` 写 `toolbox.ios=false` 关掉 iOS 目标，CI 保持开启。
