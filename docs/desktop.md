# 桌面端打包

Linux、Windows 与 macOS 共用同一个 `:desktop` 模块（Compose Desktop + jpackage）。jpackage 不能交叉构建，安装包只能在目标系统上打。

| 形态 | 任务 | 打包机 |
|---|---|---|
| Windows 安装程序 `.exe` | `:desktop:packageInstaller` | Windows（Inno Setup ≥ 6.3、.NET SDK） |
| Linux `.deb` | `:desktop:packageReleaseDeb` | Linux |
| app-image（免安装目录） | `:desktop:createReleaseDistributable` / `:desktop:packageReleaseAppImage` | 当前系统 |
| `tar.gz` | `:desktop:packageTarGz`（打包 release app-image） | Linux |
| macOS `.dmg`（arm64） | `:desktop:packageReleaseDmg` | macOS（Apple Silicon） |

jpackage 产物在 `desktop/build/compose/binaries/main-release/`（`.dmg` 在 `dmg/`），Windows 安装程序在 `desktop/build/installer/`。

## 配置要点

- 应用名：Windows 为「岱宗盒子」，Linux 与 macOS 为 `xjtu-dzhz`（deb 包名、`/opt/xjtu-dzhz`、启动器、`xjtu-dzhz.app`）；发布资产统一用 `xjtu-dzhz-<版本>` 前缀。数据目录是 `~/.local/share/xjtu-dzhz`（凭据、设置、serve 令牌与证书），缓存在 `~/.cache/xjtu-dzhz`（或 `$XDG_CACHE_HOME/xjtu-dzhz`）；macOS 按系统规范放在 `~/Library/Application Support/com.xjtu.toolbox` 与 `~/Library/Caches/com.xjtu.toolbox`（目录名即 bundle id）。位置由 `JvmAppDirs` 统一给出，发版后不可更改。
- 体积优化（release 打包管线）：启用 ProGuard 7.10.0（公共规则在 `gradle/proguard-common.pro`，桌面专有规则在 `desktop/proguard-rules.pro`），做无重命名死代码裁剪并借 `AttributeShrinker` 剥离 `LocalVariableTable` / `SourceDebugExtension`（存活类与成员保持原名，`optimize=false`）；后处理移除 JNA 非本机平台的 native 分发库并把 JAR 改为 `ZipEntry.STORED`（避免内层 deflate 阻断外层压缩）；`jlink` 使用 `--compress=1`（常量字符串共享）；Linux `.deb` 用 `dpkg-deb -Zxz -z6` 重压，macOS `.dmg` 用 `hdiutil convert -format ULMO` 重压，Windows 安装包复用 `engine.iss` 的 `lzma2/max` 固实压缩。
- `desktopPackageVersion` 必须与 `:app` 的 `versionName` 逐字相同，且只能是 `x.y.z`（`DesktopPackageVersionJvmTest` 校验）。
- 图标在 `desktop/icons/`（`linux.png`、`windows.ico`、`macos.icns`），由应用图标导出；`windows.ico` 必须含 256×256 一张；`macos.icns` 由 `gen-macos-icon.py` 从 web 端 512px 图标生成（macOS 圆角方块加透明边距）。

## 通过系统代理访问校园网

桌面端和 serve 默认直连 `xjtu.edu.cn` 及其子域名、体测和场馆预订地址 `202.117.17.144`、考勤地址 `202.117.22.36`。其他请求沿用原有代理策略。若你依赖系统代理进入校园网，升级后可能被识别为校外，或无法登录、加载教务数据。

要让校园请求也沿用原有代理规则，先**完全退出**已运行的应用（包括托盘实例），再从终端启动。以安装在「应用程序」中的 macOS 版为例：

```sh
JAVA_TOOL_OPTIONS="-Dxjtu.toolbox.proxyCampus=true" /Applications/xjtu-dzhz.app/Contents/MacOS/xjtu-dzhz
```

Linux 的 deb 版将上面的启动路径换成 `/opt/xjtu-dzhz/bin/xjtu-dzhz`。Windows 默认安装位置可将以下内容保存为批处理文件（.cmd）后运行：

```bat
setlocal
set "JAVA_TOOL_OPTIONS=-Dxjtu.toolbox.proxyCampus=true"
"%LOCALAPPDATA%\Programs\DaizongBox\岱宗盒子.exe"
endlocal
```

`-D` 是 JVM 参数，直接追加到程序名后面不会生效。上述设置只用于这次启动，完全退出后从图标正常打开即可恢复默认直连。需要经常使用时可把对应命令保存为启动脚本，避免全局设置影响其他 Java 程序。这个开关只保留原有代理策略，代理地址和分流规则仍需自行配置。

## Windows 安装程序

源码在 `desktop/installer/`：`engine.iss` 是 Inno Setup 静默引擎（复制、快捷方式、注册表、卸载），`ui/` 是 WPF 界面（.NET Framework 4.8，系统自带）。`packageInstaller` 把引擎嵌进界面，得到单个 exe；同一份界面不带引擎再编一次，就是装进目录里的 `uninstall.exe`。

- 按用户安装，默认在 `%LOCALAPPDATA%\Programs\DaizongBox`，不需要管理员权限。
- 旧版 MSI 按 `upgradeUuid` 找到并静默卸载；用户数据不在安装目录里，不受影响。
- 快捷方式带 AppUserModelID `XJTU.DaizongBox`，系统通知靠它显示名字和图标；`xjtu://` 协议注册到启动器。
- 升级、卸载前先关掉应用：已装版本认 `--quit` 时先发它（应用走自己的退出路径），5 秒不退再关窗口；还不退就结束进程（见下面的「单实例与命令行」）。
- 开机自启写在 `HKCU\...\Run` 的 `DaizongBox`，命令带 `--background`。
- 参数：`/S` 无界面安装或卸载，`/D=目录`（路径有空格时整个参数加引号）指定位置，`/update` 直接开装并在完成后重新打开，`--theme=light|dark` 固定深浅色。
- `smoke-test.ps1` 静默装卸一遍并核对结果，CI 每次出包都跑。

## macOS 安装包

- `bundleID` 为 `com.xjtu.toolbox`（与 Android 的 applicationId 同口径），发版后不可更改：`xjtu://` 协议的登记、系统通知的归属、`~/Library` 下的数据与缓存目录名都挂在它上面（`JvmAppDirs.MAC_BUNDLE_ID`，有测试核对两边一致）。
- 文件名与包名是 ASCII 的 `xjtu-dzhz`；菜单栏里的名字（`dockName`）与访达里的显示名（`CFBundleDisplayName`）是「岱宗盒子」。
- `xjtu://` 协议写在 `Info.plist` 的 `CFBundleURLTypes`（由 `infoPlist.extraKeysRawXml` 给出）。
- 只出 arm64：jpackage 不能交叉构建，CI 用 Apple Silicon 的 `macos-latest`。
- **没有签名与公证**：签名与公证需要 Apple Developer 账号，暂不做，`macOS { }` 块里留了位置（`signing { }` / `notarization { }`）。未签名、未公证的包会被 Gatekeeper 拦：从浏览器下载的 `.dmg` 里拖出的应用首次打开要在访达里**右键 → 打开**（新版系统在「系统设置 → 隐私与安全性」里点「仍要打开」）；提示「已损坏」时可执行 `xattr -dr com.apple.quarantine /Applications/xjtu-dzhz.app`。

## CI

`.github/workflows/desktop-linux.yml`、`desktop-windows.yml` 与 `desktop-macos.yml`：PR 改到打包配置、图标或版本目录时出包验证；正式版发布时由 `build.yml` 以 `workflow_call` 调用，把安装包补进同一个 Release。Windows 那条还会跑 `:shared:data` 的平台测试，真 DPAPI 用例只在那里执行；macOS 那条同样跑平台测试（`XJTU_KEYCHAIN_LIVE=1`，真钥匙串用例只在那里执行）并在 macOS 上再跑一遍 `:desktop:test`（桌面代码改动也会触发它），并把 `.dmg` 挂载后核对 bundle id、协议、版本、图标与架构，再起一次启动器（`--quit`）确认内嵌运行时能跑。

## 凭据存储

`JvmCredentialStore` 在 Windows 上套 DPAPI（当前用户作用域，经 JNA 调用），落盘为 `xjtu-sealed:1:<保护器>:<base64>` 信封；拷到别的机器或用户都解不开。熵值 `xjtu-toolbox/credentials/v1` 发版后不可更改。

Linux 用 AES-256-GCM，主密钥存进 Secret Service（libsecret；属性 `application=xjtu-dzhz`、`purpose=credentials-v1`），信封 id `secret-service`，三者发版后都不可更改。主密钥一个进程只取一次：

| 情况 | 盘上没有密文 | 盘上已有密文 |
|---|---|---|
| 没装 libsecret、没有 D-Bus 会话、没有提供者 | 明文 + `0600` | 读不出、拒绝写入 |
| 钥匙环锁着、取消解锁、超时（20 秒） | 明文 + `0600`，下次启动再转 | 读不出、拒绝写入；解锁后重启即恢复 |
| 确认密钥不存在 | 新建 | 新建；旧密文解不开，要重新登录 |

拒绝写入期间仍可退出登录、清空。

macOS 同样用 AES-256-GCM，主密钥存进登录钥匙串（通用密码条目：服务名 `xjtu-dzhz`、账户名 `credentials-v1`），信封 id `keychain`，三者发版后都不可更改。经系统自带的 `/usr/bin/security` 命令行读写，而不是 JNA 调 Security.framework：条目的访问控制把创建者记为受信任，用命令行创建时受信任的是稳定的 `security`，未签名的应用升级后不会反复弹「是否允许访问」；命令的退出码与输出是纯文本，可以在没有 Mac 的机器上用假运行器测；每次调用有 20 秒超时。代价是同一用户的其他进程也能读到这个条目而不弹窗，建条目的瞬间主密钥还会出现在命令行参数里，所以这一层防的是「磁盘文件被拷走」。情况分档与 Linux 相同，只有 `security` 退出码 44（条目不存在）才允许新建；没有 `security` 命令按「没有服务」处理；锁着、拒绝授权、超时都按暂时不可用。新建不带 `-U`，已有条目时报重复而不覆盖。

其余平台没有原生保护，用 `0600` 文件。

- 解不开时抛 `SecretProtectionException`，不把信封原文当密码，也不当作「从未保存」。
- 保护失败时直接写失败，盘上绝不出现明文。
- 旧的明文文件仍可读回。
- 受保护的是账号密码与会话（cookie、站点快照、GitHub 登录态、serve 令牌、小岱密钥）；课表缓存、设置、下载队列是明文。会话解不开按未登录处理，不抛。

## 更新

`DesktopUpdate` 从 GitHub 发布列表里找带本平台安装包的最新正式版。装好的 Windows 版下载到缓存目录，按发布页给的 SHA-256 校验后以 `/update` 拉起安装程序；没有校验值、免安装版、Linux（`.deb`）和 macOS（`.dmg`，未签名）打开发布页，不自动安装。

## 提醒

提醒的判定在共享层（`:data` 的 `ReminderChecks`），与 Android 的 Worker 是同一份规则；桌面只提供「什么时候跑」与「怎么发出去」：

- 排程：进程内计时器（`DesktopReminderService`，4 小时一轮，成绩 6 小时，自建待办 1 分钟），只由持有数据根写锁的实例跑；没登录、没开开关的轮次直接跳过。**应用关掉就没有提醒**，这一点在设置页里写明。
- 送达：Windows Toast（JNA 直调 WinRT，点一下按 `xjtu://` 激活应用）→ Linux D-Bus 通知 / `notify-send` → macOS `osascript` 的 `display notification`（送得到，但由「脚本编辑器」发出，图标是它的，点了不会回到本应用；标题与正文经 `argv` 传入，不拼进脚本。用户关掉脚本编辑器的通知时系统照收不显示，退出码看不出区别，所以设置页在 macOS 上写明要允许它）→ AWT 托盘气泡（兜底，点了没有回调）。前三档不可用时自动落到下一档。
- 设置：「通知与提醒」组与手机同一份存储（`reminder_watch` / `notice_watch`），默认值也一样；图书馆签到/返座仍只在手机上。

## 单实例与命令行

同一个数据根只允许一个写者（`InstanceLock`）。第二个进程（点通知、安装器 `--quit`、`xjtu://` 协议拉起）不碰存储，把命令写进数据根的 `commands/` 目录，由写者实例每 300 毫秒取走执行，看到文件消失才算送达：

- `--quit`：请正在运行的应用退出（安装器用它替代直接结束进程）。没有实例在跑时该进程自己退出。
- `--background`：开机自启用，窗口最小化启动；同时带深链时照常显示。
- `xjtu://…`：深链，按 `XjtuDeepLink` 白名单解析后跳到对应页面；没有实例在跑时按普通启动处理，登录后再跳。
- macOS 上协议链接不走命令行参数：LaunchServices 对同一个 `.app` 只起一个实例，链接以 Apple Event 送进已在运行的进程（没在运行就先启动，事件排队到启动后），由 `Desktop.setOpenURIHandler`（`DesktopOpenUri`）接收，走同一套白名单解析。`open -n` 多开出的只读实例会把链接转给写者。

