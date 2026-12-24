# iosApp

岱宗盒子的 iOS 壳（骨架阶段）。界面是 Compose Multiplatform，与安卓、桌面、网页共用同一套屏；本目录只有一层很薄的 SwiftUI 外壳。

## 现状

- **还不能登录学校账号**，只有演示账号：打开后点「进入演示账号」，不联网也能看。
- **已接入**：首页、课表（含考试）、成绩、考勤、全校课程、学业进度、校历、教材、思源学堂、校园卡、图书馆、校车、空闲教室、小贴士、账号管理、设置、我的。其余功能显示「iOS 暂不支持」。
- **没接**：通知、数据存档、更新、小岱、深链；二维码与条码生成、图片裁剪返回空；版本号是占位。

## 接真实数据

在手机上直连学校，不经过 `:server`。登录与取数用鸿蒙端抽出来的那套公共代码（Ktor），等它合进 `dev` 后，iOS 这边补三样：

- 网络引擎：Ktor 的 Darwin 引擎，`:shared:network` 里已经接好；
- 加密和安全存储：对应的 `actual`，密码存钥匙串；
- 登录页：放在 `IosGuest.kt`，各页在 `IosPages.kt` 里把数据源换成 `demo?.xxx ?: 真实数据源`，页面本身不用动。

## 跑起来

1. 准备：Mac、Xcode、JDK 21，`brew install xcodegen`。
2. 在本目录运行 `xcodegen` 生成 `iosApp.xcodeproj`（工程文件不入库），用 Xcode 打开并运行。预构建脚本会调用 `./gradlew :ios:embedAndSignAppleFrameworkForXcode`。

## 代码在哪

| 位置 | 内容 |
|---|---|
| `ios/src/iosMain/kotlin/com/xjtu/toolbox/ios/` | iOS 壳：入口 `MainViewController`、外壳 `ToolboxIosApp`、路由表 `IosPages`、演示账号入口 `IosGuest` |
| `shared/*/src/iosMain`、`feature/*/src/iosMain` | 共享层里平台相关的 iOS 实现（`expect` 的 `actual`），以 `.ios.kt` 结尾 |
| `iosApp/` | XcodeGen 配置 `project.yml`、SwiftUI 入口 `iOSApp.swift`、`Info.plist` |

## 开发提示

- Kotlin 代码用 Android Studio 或 IntelliJ IDEA 写；Xcode 只负责运行和调试 Swift 外壳。
- 在 Xcode 里给 Kotlin 代码下断点，需要装 Touchlab 的 [xcode-kotlin](https://github.com/touchlab/xcode-kotlin) 插件。
- iOS 代码在 Windows、Linux 上也能编到 klib（`./gradlew :ios:compileKotlinIosArm64`），能查出缺 `actual`、签名不对、iOS API 调错这类问题；链接、打包、运行必须在 Mac 上。
- 只做安卓的人可以在用户级 `~/.gradle/gradle.properties` 写 `toolbox.ios=false` 关掉 iOS 目标，CI 保持开启。
