# iOS / iPadOS 安装、构建与分发

岱宗盒子 iOS 端最低要求 **iOS / iPadOS 16.0**（arm64）。由于本项目目前没有付费 Apple Developer Program 账号，尚未上架 App Store 或开启官方 TestFlight；现阶段由 [iOS Build CI](../.github/workflows/ios.yml) 产出未绑定商业证书的 `.ipa`，在个人设备上重签安装使用。

## 安装包说明

每次 `iOS Build` 构建会产出三份产物：

| 产物 | 内容与适用场景 |
| --- | --- |
| `dzhz-ios-no-widget.ipa` | 去掉主屏小组件扩展与 App Group 权限的精简真机包；**推荐用于 LiveContainer 与免费 Apple Account 经 SideStore 侧载**，也适用于 iDroid |
| `dzhz-ios.ipa` | 含主屏/锁屏小组件（`DaizongBoxWidgets.appex`）与 App Group（`group.com.xjtu.toolbox`）；适合自有 Mac + Xcode 签名或付费 Apple Developer 账号重签 |
| `dzhz-ios-simulator.zip` | Apple Silicon Mac 用的 iOS 模拟器调试包，解压出 `DaizongBox.app` 拖入 Simulator 即可运行 |

## 安装方式对比

| 方式 | 费用 | 续签周期 | 3 应用 / 10 App ID 限制 | 小组件与完整后台刷新 | 适合人群 |
| --- | --- | --- | --- | --- | --- |
| **LiveContainer（推荐）** | 免费 | 7 天刷新宿主 | **绕过**（仅宿主占 1 个名额） | 不支持 | 免费 Apple Account 日常长期使用 |
| SideStore 直装 | 免费 | 7 天刷新各应用 | 受限（含 SideStore 最多 3 个活跃应用） | 精简包无小组件；完整包受重签工具与 App Group 限制 | 希望作为独立桌面 App 且名额充裕 |
| Mac + Xcode 个人免费签名 | 免费 | 7 天重编/续签 | 受限 | 支持（需用自己的 Team 调整 App Group） | 已有 Mac 的开发者调试 |
| 付费 Apple Developer（自签 / TestFlight） | $99 / 年 | 1 年（TestFlight 单构建 90 天） | 无 | 完整支持 | 长期免周刷、多人 Ad-Hoc 或社区 TestFlight 公测 |

---

## 方式一（推荐）：通过 LiveContainer 安装

使用免费 Apple Account 直接侧载时，苹果限制每台设备同时最多激活 **3 个侧载应用**、每周最多注册 **10 个 App ID**。借助开源的 [LiveContainer](https://github.com/LiveContainer/LiveContainer)（配合内置 SideStore 的官方方案），只需给宿主占 1 个侧载名额，就能在容器内运行无限个未签名 `.ipa`，在 **JIT-Less 模式**下由 LiveContainer 直接用本机配对证书完成签名，日常体验最省心。

### 准备材料

- 运行 iOS / iPadOS 16.0 及以上且已设置锁屏密码的 iPhone / iPad
- 一台电脑（macOS / Windows / Linux）与 USB 数据线（仅首次配对安装 SideStore / LiveContainer 需要）
- 个人免费 Apple Account（仅用于苹果侧载签名，与学校 NetID 无关）
- App Store 安装的 [LocalDevVPN](https://apps.apple.com/us/app/localdevvpn/id6755208044)
- 本项目的 **`dzhz-ios-no-widget.ipa`**（保存到设备「文件」App，确保已下载到本地）

### 安装与运行步骤

1. **配置 LiveContainer + SideStore**：按 [LiveContainer 官方仓库](https://github.com/LiveContainer/LiveContainer) 与 [SideStore 官方安装文档](https://docs.sidestore.io/docs/installation/install) 使用电脑完成设备配对并安装官方 `LiveContainer + SideStore`（或先装 SideStore 再通过 SideStore 安装 LiveContainer）。
2. **信任开发者并开启开发者模式**：
   - 前往 **设置 → 通用 → VPN 与设备管理**，信任你的 Apple Account 对应的开发者证书。
   - 前往 **设置 → 隐私与安全性 → 开发者模式**，开启并按提示重启设备。
3. **初始化本机刷新与 JIT-Less 签名**：连接 Wi-Fi，打开 **LocalDevVPN**，启动 LiveContainer 内置的 SideStore 完成首次登录与自身刷新；在 LiveContainer 设置中导入该签名证书以启用 **JIT-Less 模式**（无需电脑开启 JIT）。
4. **导入岱宗盒子**：打开 LiveContainer，点右上角 **+** 选择 `dzhz-ios-no-widget.ipa` 导入，完成后点击即可启动。若希望从桌面直接打开，可在 LiveContainer 中长按应用选择创建主屏幕快捷方式。
5. **日常续签**：免费签名 **7 天到期**。到期前连接 Wi-Fi 与 LocalDevVPN，在内置 SideStore 刷新 LiveContainer 宿主本身即可，不需要重新导入岱宗盒子。

### 注意事项与安全边界

- **只从官方开源仓库获取 LiveContainer**：切勿使用第三方修改或闭源打包版，宿主容器对内部客体应用数据拥有较高访问权限。
- **Keychain 隔离边界**：LiveContainer 会在容器内为客体应用模拟独立的 Keychain 隔离，但并非 iOS 系统级独立 App 沙盒；不同侧载安装方式或容器异常时偶有跨容器 Keychain 串写或凭据重置风险。多账号切换或更新后请确认登录状态。
- **功能边界**：在 LiveContainer 中运行不支持 iOS 主屏/锁屏小组件与系统级后台 App 刷新；若需要小组件请改用 Xcode 或付费开发者账号安装 `dzhz-ios.ipa`。
- **LocalDevVPN 与学校 WebVPN 相互独立**：前者仅用于 SideStore / LiveContainer 的本机签名刷新，后者是岱宗盒子在校外访问校园服务的连接模式。

---

## 方式二：使用 SideStore 直接安装（备选）

如果不需要多应用容器、且免费账号的 3 个活跃应用名额充足，可以直接用 SideStore 安装：

1. 按 [SideStore 官方教程](https://docs.sidestore.io/docs/installation/install) 完成安装、LocalDevVPN 配置并**先刷新一次 SideStore 自身**。
2. 保持 Wi-Fi 与 LocalDevVPN 连接，打开 SideStore → **My Apps → +**，优先选择 **`dzhz-ios-no-widget.ipa`** 导入（不含扩展与 App Group，只占 1 个 App ID，兼容性最好）。
3. 首次打开若提示未受信任开发者，前往 **设置 → 通用 → VPN 与设备管理** 信任证书。
4. 每 7 天到期前连接 LocalDevVPN，在 SideStore 中执行 **Refresh All**（SideStore 自身与岱宗盒子均需刷新）。
5. 覆盖更新时直接导入新版 IPA，保持同一 Apple Account 与 Bundle ID，避免先卸载导致本地数据与 Keychain 丢失。

---

## 方式三：申请 Apple Developer Program 与正式分发引导

如果你希望摆脱 7 天续签、在真机启用小组件与完整后台刷新，或打算为社区维护 **TestFlight** 公测渠道，需要注册付费个人 **Apple Developer Program**。

### 免费 Apple Account 与个人付费开发者账号对比

| 项目 | 免费 Apple Account | 个人付费 Apple Developer Program |
| --- | --- | --- |
| 年费 | 免费 | **$99 / 年**（中国大陆区约人民币 688 元 / 年） |
| 签名有效期 | 7 天 | 1 年（TestFlight 单个构建 90 天） |
| 设备侧载名额 | 最多 3 个活跃应用 / 每周 10 个 App ID | 无 3 应用限制；Ad-Hoc 每年最多登记 **100 台**设备 |
| App Group / 小组件 / 后台刷新 | 受限 | 完整支持 |
| TestFlight 公测 | 不支持 | 内部 100 人 + 外部最多 **10,000 人**（支持公开邀请链接） |

### 中国大陆个人账号申请步骤

1. **检查前置条件**：
   - 个人 Apple Account 已开启 **双重认证（Two-Factor Authentication）**。
   - 已达到所在地区的法定成年年龄（中国大陆为年满 **18 周岁**）。
   - 账号中的姓名必须与本人有效身份证件上的**法定姓名一致**（不要使用网名、英文别名或组织名，否则会触发人工审核延迟或拒审）。
2. **通过 Apple Developer App 提交注册**：
   - 在 iPhone / iPad 的 App Store 安装官方 **Apple Developer** 应用。
   - 登录 Apple Account，进入底部 **账户（Account）→ 立即注册（Enroll Now）**。
   - 实体类型选择 **个人 / 独资企业（Individual / Sole Proprietor）**，按提示填写身份信息并完成证件扫描与人脸实名核验。
3. **支付年费并等待开通**：
   - 核验通过后按引导通过 Apple 支持的本地支付方式订阅年费（App 内默认为按年自动续订，不需要续费时可在系统「设置 → Apple 账户 → 订阅」中关闭自动续期）。
   - 开通通常需要数小时至 2 个工作日；成功后即可登录 [Apple Developer 账户后台](https://developer.apple.com/account) 与 [App Store Connect](https://appstoreconnect.apple.com)。

### 拿到个人开发者账号后的分发路径

1. **自有设备长期自用（Xcode 本地签名）**：
   - 在 Mac 上执行 `cd iosApp && xcodegen`，用 Xcode 打开生成的 `iosApp.xcodeproj`。
   - 将 `iosApp` 与 `ToolboxWidgets` 两个 target 的 Signing Team 设为你的个人团队，按需将 Bundle ID 改为你的唯一标识（例如 `com.<你的域名>.dzhz` 与 `com.<你的域名>.dzhz.widget`）；如需启用主屏小组件，在两个 target 中配置你自己的 App Group，并同步修改 `iosApp/iosApp/iosApp.entitlements`、`iosApp/Widget/Widget.entitlements`、`ios/src/iosMain/kotlin/com/xjtu/toolbox/ios/IosWidgets.kt`（`APP_GROUP`）与 `iosApp/Widget/WidgetData.swift`（`group`）中的 App Group 标识。
   - 连接真机运行或 Archive 导出，签名有效期为 1 年。
2. **小范围分发（Ad-Hoc）**：
   - 在开发者后台登记成员设备的 UDID（每年同类设备最多 100 台），在 Xcode Archive 导出时选择 **Release Testing / Ad-Hoc**，即可把签名后的 `.ipa` 发给已登记设备直接安装。
3. **社区公开测试（推荐 TestFlight）**：
   - 在 App Store Connect 创建应用记录后，通过 Xcode Archive 上传构建到 TestFlight。
   - `iosApp/iosApp/Info.plist` 已配置 `ITSAppUsesNonExemptEncryption = false`（仅使用系统 TLS 与校园登录认证），上传后无需每次手填出口合规问卷。
   - **内部测试**（最多 100 名团队成员）无需审核即可安装；**外部测试**（最多 10,000 人，支持公开邀请链接）首次提交需通过 Apple Beta App Review，之后单个构建有效期 90 天。

### 上架 App Store 的现实边界

- **中国大陆 App Store 备案要求**：向中国大陆 App Store 正式分发需要办理 **APP 备案（ICP 备案）**，个人主体办理流程受限。
- **非官方校园客户端审核风险**：项目为学生个人维护的非官方客户端，正式上架 App Store 面临第三方学校系统登录与归属权相关的审核不确定性。
- 因此，个人零成本日常使用优先推荐 **LiveContainer**；具备个人开发者账号时，社区公开分发优先推荐 **TestFlight**。

---

## 本地构建与 CI 产物

- 本地构建步骤、模块结构与开发约定见 [`iosApp/README.md`](../iosApp/README.md)。
- 自动化构建与模拟器验证流水线定义在 [`.github/workflows/ios.yml`](../.github/workflows/ios.yml)：除产出上述三份产物外，CI 会运行 `:ios:iosSimulatorArm64Test`，并在 iPhone / iPad 模拟器中完成冷启动协议页、演示账号主界面与 `xjtu://` URL scheme 唤起冒烟截图校验。
- 模拟器与演示模式通过不代表真实校园网络、CAS / MFA 或真机重签已全部验收；真机首次试用仍建议按 [`iosApp/README.md`](../iosApp/README.md) 中的步骤实测登录、退出与换号隔离。
