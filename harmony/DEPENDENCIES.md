# HarmonyOS 原生依赖

下文的历史制品摘要核验于 2026-12-26。鸿蒙使用独立的 [Gradle 工程](settings.gradle.kts)。ArkTS Stage 宿主通过 N-API 载入 Kotlin/Native 的 `libkn.so`，Compose 渲染共享界面。手机构建目标仅为 `ohosArm64` / `arm64-v8a`。宿主声明的最低兼容版本是 HarmonyOS 5.0.5（API 17）。

[主项目版本表](../gradle/libs.versions.toml)保留 Kotlin 2.4.20、Compose 1.13.0、Ktor 3.6.0。鸿蒙用下列配套工具链重新编译共享源码，不会给其他目标引入鸿蒙 SDK。测试工程使用主项目版本表和 JVM 平台实现。

## CPF 配套版本

所用 [CPF 2.4.21 / CMP 1.12.0 发布线](https://gitcode.com/CPF-KMP-CMP/docs/blob/main-2.4/zh-cn/release-notes/KMP-v2.4.21-0.1.0%26CMP-v1.12.0-0.1.0.md) 属于 Canary。下表的提交来自 CPF 仓库对应的 `v<版本>` 标签。构建从 [CPF Maven 仓库](https://maven.eazytec-cloud.com/nexus/repository/maven-public/)解析已发布的插件和 KLIB，源码标签用于追溯。各行项目均使用 Apache-2.0，内置原生库另见后文。

| 项目 | 版本 | 对应 Git 提交 |
| --- | --- | --- |
| [Kotlin 与 Kotlin/Native](https://gitcode.com/CPF-KMP-CMP/kotlin/tree/v2.4.21-0.1.0) | 2.4.21-0.1.0 | `2300d06933b3d77624c2eb547b1c2da87d8c3eb8` |
| [Compose Multiplatform](https://gitcode.com/CPF-KMP-CMP/compose-multiplatform/tree/v1.12.0-0.1.0) | 1.12.0-0.1.0 | `4cfeeb7e95b044b73cea9e655dccb5d4399db42d` |
| [Compose 核心与 ArkUI 适配](https://gitcode.com/CPF-KMP-CMP/compose-multiplatform-core/tree/v1.12.0-0.1.0) | 1.12.0-0.1.0 | `526969eae3e4ce670d53dc467f9ef9e81d639749` |
| [Skiko](https://gitcode.com/CPF-KMP-CMP/skiko/tree/v0.150.1-0.1.0) | 0.150.1-0.1.0 | `d0fb8794b6a16c567003b7de42fd04207b16fc6b` |
| [Ktor](https://gitcode.com/CPF-KMP-CMP/ktor/tree/v3.5.1-0.1.0) | 3.5.1-0.1.0 | `e3a1bd792b572da1dcc09293d43275146a1e1a3f` |
| [kotlinx.coroutines](https://gitcode.com/CPF-KMP-CMP/kotlinx-coroutines/tree/v1.11.0-0.1.0) | 1.11.0-0.1.0 | `cdd9dbf11bef8fb2a1e57b9f6b8b169eb1629097` |
| [kotlinx.serialization](https://gitcode.com/CPF-KMP-CMP/kotlinx-serialization/tree/v1.11.0-0.1.0) | 1.11.0-0.1.0 | `c03f702c5531cf46d76e3b2f48aca98d18b24d12` |
| [kotlinx-datetime](https://gitcode.com/CPF-KMP-CMP/kotlinx-datetime/tree/v0.8.0-0.1.0) | 0.8.0-0.1.0 | `216d6a7c50a67245d5b36fbef5974a267522ec8b` |

[客户端](client/build.gradle.kts)还使用同版 Compose Foundation、Material 3、资源、返回事件及导出库。共享加载动画使用与 Compose 配套的 `org.jetbrains.androidx.graphics:graphics-shapes:1.1.0-0.1.0` 原生 KLIB，避免重复编译同名源码导致链接失败。Lifecycle Runtime Compose 和 ViewModel Compose 为 `2.11.0-0.1.0`，NavigationEvent Compose 为 `1.12.0-0.1.0`。[OHPM 锁文件](host/entry/oh-package-lock.json5)记录 `@cpf-kmp-cmp/compose@1.12.0-0.1.0` 的 SHA-512。升级时要同步检查 OHPM、Compose 导出头文件、Skiko 和ARM64 的 `libskikobridge.so`。当前 [渲染配置](gradle.properties)为 Skia。

## 界面源码与构建时改动

[依赖准备脚本](tools/ui-deps.sh)以主仓提交记录的 [compose-dzhz-ui 子模块](../thirdparty/compose-dzhz-ui)版本为准。已初始化的子模块需与该版本一致，未初始化时使用同版本的 `harmony/.deps/dzhz-ui` 检出。[客户端](client/build.gradle.kts)直接编译组件库的 `ui`、`markdown` 和 `rive` 共享源码及对应的 Skiko、鸿蒙实现。

打包依赖的本地 Maven 仓库位于 `harmony/.deps/team-maven`。缺少构建所需的制品时，脚本按固定提交准备两项依赖。

- [miuix-ohos](https://github.com/xjtu-dzhz/miuix-ohos/tree/92c24e224920736d0bb9805f5eb9396f57c92dc0)（Apache-2.0）构建 `miuix-core`、`miuix-material`、`miuix-squircle` 和 `miuix-nav`，客户端依赖 `io.github.jimmywang0417:miuix-nav:0.9.5-ohos.1-SNAPSHOT`。窗口圆角由[宿主](client/src/ohosMain/kotlin/Host.kt)通过 `LocalWindowCornerRadiusPx` 提供。
- [material-color-utilities-ohos](https://github.com/xjtu-dzhz/material-color-utilities-ohos/tree/3a8f0a7fe34d6e9ad4ec01e2b5ec63d7f3eadb6d) 提供 `io.github.xjtu-dzhz:material-color-utilities:6.1.0-ohos.1`。上游 MaterialKolor 使用 MIT，内含的 Material Color Utilities 使用 Apache-2.0。

- [图标提取脚本](tools/icons.py)从 JetBrains 发布的 AndroidX Material Icons Core 和 Extended 1.7.3（Apache-2.0）提取引用到的 Kotlin 源码。它匹配静态导入和 `Icons.*` 引用。新增别名或动态选择图标时检查生成结果。宿主[启动图标与头像](README.md#图标与授权)按独立的素材授权选择，与这两套图标分开管理。
- [Kyant Shapes 1.2.1](https://github.com/Kyant0/Shapes) 使用 [sources.sh](tools/sources.sh) 校验的 Maven 源码包中的 `commonMain`。Backdrop 2.0.1 的适配源码已随组件库的 `ui` 模块编译，相关授权见组件库的 `THIRD_PARTY_NOTICES.md`。

- [kmp-pinyin](../thirdparty/pinyin/README.md) 使用上游仓库已纳入的 commonMain 源码。手机端和 JVM 测试通过共享模型的 searchRanked 调用。HAP 内同时包含其 MIT 许可和拼音数据声明。

手机两端共用 [LiquidBackground.kt](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/heroart/LiquidBackground.kt) 的可见性与动画控制，以及 [MobileLiquidBackground.kt](../shared/designsystem/src/commonMain/kotlin/com/xjtu/toolbox/ui/heroart/MobileLiquidBackground.kt) 的着色器逻辑。

## 骨骼动画运行时（@ohos/rive）

- **依赖与摘要**：[OHPM 锁文件](host/entry/oh-package-lock.json5)固定 `@ohos/rive@1.0.4`（`https://ohpm.openharmony.cn/ohpm/@ohos/rive/-/rive-1.0.4.har`，SHA-512 `sha512-vFX7Yq13wZokXoIdar6jb8ZKIduvd5XmRzFULu4QvhoF5x72HDlrVFUYp7MOu4Gxlpnzp07HKLity9ZTn7E/rw==`）。
- **上游来源与许可**：[openharmony-tpc/openharmony_tpc_samples (`ohos_rive`)](https://gitcode.com/openharmony-tpc/openharmony_tpc_samples/tree/master/ohos_rive)，基于 `rive-android` 10.5.0 移植，MIT；许可声明统一由 [组件库](../thirdparty/compose-dzhz-ui)的 `THIRD_PARTY_NOTICES.md` 维护，打包时随 `NOTICE/` 一并收入。
- **接入方式与资源裁剪**：复用 `thirdparty/compose-dzhz-ui/rive` 内置的 `OhosRiveHost`（[RiveSurface.ohos.kt](client/src/ohosMain/kotlin/RiveSurface.ohos.kt)）与 `RiveSurface.ets`（[package.sh](tools/package.sh) 打包暂存时复制到 `entry/src/main/ets/pages/`），仅调用 `'@ohos/rive'` 顶层公开 API，经纯纹理 `XComponentType.TEXTURE` 槽位挂载，由四端共用的 [RivePidaiRigRenderer.kt](../feature/agent-rive/src/commonMain/kotlin/com/xjtu/toolbox/agent/rive/RivePidaiRigRenderer.kt) 驱动。`@ohos/rive@1.0.4` HAR 内含 93 个未用上游示例/测试 `rawfile`（约 19.43 MB）；[package.sh](tools/package.sh) 仅在临时构建目录剔除该目录，不修改仓库或上游 HAR，并由 [verify.py](tools/verify.py) 拦截任何泄漏至 `resources/rawfile/rive/` 外的 `.riv` 文件。

## HTTP 与原生库

共享网络层的 [toolboxEngine](client/src/ohosMain/kotlin/Engine.kt) 使用 `ktor-client-curl`，配合 `ktor-client-content-negotiation` 和 `ktor-serialization-kotlinx-json`。三者均为 `3.5.1-0.1.0`。引擎启用 TLS 验证，指定系统证书文件 `/system/etc/ssl/certs/cacert.pem`。设备没有可用的证书文件时应报告连接失败。升级或更换系统镜像后需重新验证证书链。

[ArkTS 宿主](host/entry/src/main/ets/pages/Index.ets)还使用 ArkWeb 和 RemoteCommunicationKit。登录会话请求和公开请求分开处理，携带校园 Cookie 的请求禁止自动跟随重定向。只测试 Ktor 无法覆盖这条路径。需要在设备上分别验证登录、取消、过期、换号、重定向、压缩响应与会话清理。

本次解包ARM64 的 `cinterop-libcurl.klib`，在 `default/targets/*/included/` 核对静态库及版本字符串。其中包含 [libcurl 8.20.0](https://github.com/curl/curl/blob/curl-8_20_0/COPYING)（curl 许可）、[nghttp2 1.69.0](https://github.com/nghttp2/nghttp2/blob/v1.69.0/COPYING)（MIT）、[OpenSSL 3.6.3](https://github.com/openssl/openssl/blob/openssl-3.6.3/LICENSE.txt) 的 libssl 和 libcrypto（Apache-2.0）。KLIB 的鸿蒙链接选项使用系统 `-lz`。这些版本随 Ktor 适配包更新，不能通过更新主机的 curl 改变设备上的实现。

Skiko 的[构建配置](https://gitcode.com/CPF-KMP-CMP/skiko/blob/v0.150.1-0.1.0/gradle.properties)指定 Skia `m150-1f14f1166a`。其[依赖清单](https://github.com/JetBrains/skia/blob/m150-1f14f1166a/DEPS)提供文字、图形和图像库的源码定位。对照 Skiko KLIB 的静态库清单，相关许可收录于 [NOTICE](NOTICE/README.txt)。Skia 使用 BSD-3-Clause，LLVM libc++ 使用 Apache-2.0 及 LLVM 例外。

## 制品与源码校验

图标与 Shapes 源码优先取自 Maven Central。遇到限流或文件校验失败时，依次尝试 Google 托管的 Maven Central 镜像、华为云和阿里云。下载与缓存命中均使用同一份 SHA-256 校验。

下列均为 SHA-256。前一组由脚本或 Gradle 生成任务校验。使用外部已安装的 SDK 或 `CPF_KOTLIN_NATIVE_HOME` 时，构建会跳过对应安装包的下载。工具链要求 Linux x86_64、JDK 21 和仓库的 Gradle 9.6.1 Wrapper。[SDK 脚本](tools/sdk.sh)同时记录官方 ZIP、备选镜像分片和解包目录的校验值。命令行工具按其原始发行条款使用，不随 HAP 分发。

```text
1567a545e421a84aac32104d4c4933f38583f1626350f7b0008ae133451bd716  kotlin-native-prebuilt-2.4.21-0.1.0-linux-x86_64.tar.gz
a884ba67162d1678a352fbe4eddb233042953429b5bd93802232e0feeb2022c3  commandline-tools-linux-x64-26.0.1.450.zip
b3f1be7fda4d13a6d938bb918275ddc143e9d6a2007727f284778480526f5f16  material-icons-core-1.7.3-sources.jar
4e23237644f7da35c391cc4c0263b95248605f499ab46f6d2c92d4fe48793d5a  material-icons-extended-1.7.3-sources.jar
014405aac8faf374a9ee2fcd27aec7540a15562de3a1cc90c7835b6cca728738  shapes-1.2.1-sources.jar
```

下列为本次获取制品时核对的摘要，便于升级对比。它们不构成 Gradle 全量传递依赖锁。Backdrop 的历史摘要对应 Maven 上游原版，当前构建使用组件库中的适配源码。OHPM 的 HAR 还与锁文件中的 SHA-512 进行了比对。

```text
3fd904c483724267b60d0c27d762b2ec6c2848a36527dc8922939191650465f0  compose-1.12.0-0.1.0.har
c3f7a4bd6ae27e9d9c46ccd6e66439815603af92460b61c8362c93e57973d715  kotlin-stdlib-2.4.21-0.1.0-sources.jar
edfc5839fd34d90c6cb39a0c3ab483f523fe72b6519ade491e2e91429c4ae9a4  ui-1.12.0-0.1.0-sources.jar
d90cc989451e2ae3c5103cfb99692fc5cb50915db34c6ae8ef2a0245f8513937  export-1.12.0-0.1.0-sources.jar
26983849580f5916f1abca21f17b7108c1266e1dc59d6ebf18f72373fda2c0b2  skiko-0.150.1-0.1.0-sources.jar
8277e21a2dc270931a3dfb175805dac5303f541e20e01bf05d1a714e8f6c032a  backdrop-2.0.1-sources.jar
4fa9589f743b24da811a2e6a5b28d63b2f96acfa3fd5a8d56f5375272fd5eb9f  ktor-client-curl-3.5.1-0.1.0-sources.jar
c2ea273181ffffe8159a2de62efe52fbdac302b5bbdbc02e17e4ebbb78070673  ktor-client-curl-ohosarm64-3.5.1-0.1.0.klib
3cfc661f5ab2d07e9135273cb901069c7ddacf354ff57d90d05409042f7425d3  ktor-client-curl-ohosarm64-3.5.1-0.1.0-cinterop-libcurl.klib
```

## 升级与发行检查

1. 对照 [CPF 配套表](https://gitcode.com/CPF-KMP-CMP/docs/blob/main-2.4/en/in-depth-development/third-party-libraries.md)，确认 Maven 上发布 ARM64 的 KLIB。升级组件库或 MIUIX 时，核对主仓记录的子模块版本、`ui-deps.sh` 中的固定提交及客户端依赖坐标。
2. 在仓库根目录运行 `harmony/tools/build.sh test`，检查 JVM、日历和宿主桥接回归。此命令不编译 ARM64 原生库。
3. 完整编译及打包使用 `harmony/tools/build.sh arm64-v8a`。分别检查生成的 HAP 内的动态库、资源和声明，使用签名的安装包做设备测试。保留[项目许可证](../LICENSE)、[共享代码与素材声明](../THIRD_PARTY_NOTICES.md)和本目录的 [NOTICE](NOTICE/README.txt)。升级静态链接的组件时同步复核其原生依赖和授权文本。

### Markdown 与语法高亮（H10a）

使用应用版本目录中的 JetBrains Markdown 0.7.9 与 SnipMe Highlights 1.1.0。两者缺少对应的鸿蒙 ARM64 产物。按 [Maven Central 源码锁](markdown-sources.lock) 校验原始归档，完整编译 commonMain 和 nativeMain 的 Kotlin 文件。版本不一致时构建失败。上游提供匹配的鸿蒙产物后改回直接依赖。

CPF Kotlin 2.4.21-0.1.0 编译这版 Markdown 的三个生成词法器时，旧调用 `tagName.toLowerCase()` 均触发 `DEPRECATION_ERROR`。以下各包的 CaseCompatibility.kt 只将无参调用转交给标准库 `lowercase()`，不修改归档。升级后逐包移除别名，确认对应词法器可独立编译后删除。

| 源码包 | 出错位置 |
| --- | --- |
| org.intellij.markdown.lexer | _MarkdownLexer.kt 第 132 行 |
| org.intellij.markdown.flavours.gfm.lexer | _GFMLexer.kt 第 139 行 |
| org.intellij.markdown.flavours.space.lexer | _SFMLexer.kt 第 142 行 |

### 正文渲染（H10a、H11a、H08c）

两端编译同一份 GithubMarkdown.kt、MarkdownText.kt、CodeHighlight.kt 和 LiquidBackground.kt。鸿蒙不再提供纯文本替代组件。图片请求仍使用社区的匿名来源，正文按窗口宽度解码，全屏原图不进预览缓存。Coil 可供 CPF 使用并通过匿名图片边界测试后可移除字节加载绑定。

- 原版 multiplatform-markdown-renderer 0.45.0 需要 kotlinx-collections-immutable 0.5.1，否则 ImmutableMap 和 toPersistentMap 无法解析。原集合源码使用 IgnorableReturnValue，按编译器提示启用返回值检查。匹配的鸿蒙二进制可用后移除源码导入与此选项。
- huarangmeng/latex 1.6.3 完整使用 base、parser、renderer 的公共源码。桌面字形缓存使用 JVM 的 Synchronized 和有序映射构造器，Native 编译失败。改用该版本已有的 Native Skia 实现（appleMain），字体缓存仅在一处调用 NSLock 的 lock、unlock。NativeLock.ohos.kt 对应到 CPF 已提供的 atomicfu 锁，不访问 Apple 框架。库提供通用 Native 源集后移除映射。
- 该版资源收集器取自同版 JVM 源码包。库的 PlatformType 枚举尚无鸿蒙值，未被渲染流程调用的平台查询函数也取自该包，其返回值 JVM 不能用于平台判断。若上游开始依赖此函数，必须先取得正确的鸿蒙实现。只从字体归档取出 20 份原始 TTF，验包复核文件路径与逐份摘要，不打入 JVM 字节码。

### 玻璃导航和并发适配

玻璃导航使用 [compose-dzhz-ui](../thirdparty/compose-dzhz-ui) 的 `ui/glass/live` 组件。鸿蒙通过组件库的 `skikoMain` 实现接入 Skia，边缘高光、融合及阴影仍需设备对照。

H08c 的同步接口要求按传入对象的身份加锁。原鸿蒙实现让无关对象共用同一把锁。现在仅在登记和释放锁时访问公共表，临界区使用各自的可重入锁。文件事务继续使用跨进程文件锁。若 CPF 提供等价的对象监视器，可在并发、嵌套和异常释放用例通过后移除本地实现。
