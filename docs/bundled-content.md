# 随包带的文本

大段文字和静态数据不写进 Kotlin，放成单独的文件，跟着安装包走。文件只有一份，在 `shared/model/src/commonMain/resources/content/`：

| 文件 | 内容 | 谁在用 |
|---|---|---|
| `campus-guide.md` | 校园指南，格式写在文件开头 | 小岱的 `search_campus_guide` |
| `library-plans.json` | 图书馆重绘平面图（由 `tools/gen-library-plan.py build` 生成，33 个区域） | `feature/library` 的 `PlanMap.kt` |
| `changelog.json` | 应用更新日志（78 个版本） | 安卓 `AppChangelog`、桌面 `BundledChangelog` 与发版脚本 |

改内容直接改文件：`campus-guide.md` 的格式由 `CampusGuideTest` 检查，`changelog.json` 的格式由 `ChangelogSourceTest` 与 `AppChangelogTest` 检查。

## 怎么读

`readBundledText("campus-guide.md")`，在 `:shared:model`，按 UTF-8 整份读出来。它是挂起函数，因为网页要现下载；取不到会抛异常。用到时再读，读完自己缓存解析结果，写法见 `CampusGuide.kt`。

界面里同步要用的数据，先在 `LaunchedEffect` 或 ViewModel 里读好再画，不要用 `runBlocking`。高频同步调用的码表（二维码、棋盘哈希）不适合放这里。

## 各端怎么带

| | 怎么进包 | 从哪读 |
|---|---|---|
| 安卓 | `commonMain/resources` 是 Java 资源，随 AAR 进 APK | 类路径 |
| 桌面、serve | 随 jar | 类路径 |
| 网页 | `web/build.gradle.kts` 的 `bundledContentResources` 拷到站点的 `content/` | `fetch`，相对页面地址 |
| iOS | `iosApp/project.yml` 把 `content` 整个目录带进 `.app` | `NSBundle.mainBundle` |
| 鸿蒙 | 不在本仓库：把 `content` 目录放进自己工程的资源（如 `rawfile`） | 自己写 `readBundledText` 的 `actual` |

不用 Compose 的 `composeResources`：它的 `Res` 类由 Gradle 插件生成，鸿蒙只拿源码去编，没有这一步；`:shared:model` 也不带 Compose 界面库。

学期手账的样式和脚本是另一份，在 `feature/termreport/src/commonMain/resources/termreport/`，用 `reportAsset(name)` 读（拼网页时同步要用）。安卓、桌面走类路径，iOS 由 `project.yml` 带进 `.app` 的 `termreport/`；鸿蒙要把这个目录也放进资源，并写 `reportAsset` 的 `actual`。

## 加一份新的

1. 文件放进 `content/`，文件名用小写英文和连字符。各端都是整个目录一起带，不用改构建脚本。
2. 会被人手改的，写一个测试查格式，写错时在 CI 上报出来，不要到用户手里才发现少了一段。
3. 文件名不要叫 `README.md`：CI 把它当文档，改了不跑测试、不出包。
