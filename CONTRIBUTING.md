# 开发规范

本文件是岱宗盒子（XJTU ToolBox）的开发规范，面向所有向本仓库提交代码、构建安装包或参与发版的开发者。

规范中的「必须」「不得」为强制要求；「应当」「建议」为默认做法，偏离时应当在 PR 中说明理由。

本文件与代码一起接受版本管理。修改规范本身也需要通过 PR，并在同一个 PR 中同步修改负责执行该规则的 CI 检查、单元测试或脚本。

---

## 1. 版本号规范

### 1.1 总则

版本号遵循 [Semantic Versioning 2.0.0](https://semver.org/lang/zh-CN/) 的格式与优先级规则，并在此基础上约定预发布版（测试版、开发版）的编号方式。

| 类型 | 格式 | 示例 |
|---|---|---|
| 正式版 | `MAJOR.MINOR.PATCH` | `5.1.2` |
| 测试版（beta） | `MAJOR.MINOR.PATCH-beta.N` | `5.1.2-beta.1` |
| 开发版（Dev 应用，见 1.9） | `MAJOR.MINOR.PATCH-dev.N` | `5.1.2-dev.3` |

- `MAJOR`、`MINOR`、`PATCH`、`N` 均为非负整数；除 `0` 本身外不得有前导零，`beta.01` 不合法。
- 预发布标识只用小写 `beta`（测试版）和 `dev`（开发版，仅 Dev 应用）。不得使用 `alpha`、`rc`、`snapshot`、`beta1`、`b1` 等写法。
- `versionName` 中不带 `v` 前缀；`v` 只用于 Git tag 和面向用户的展示，例如 `v5.1.2`。
- 版本号一经发布即不可变。同一个版本号不得对应两份内容不同的安装包；需要重新构建时必须递增版本号。

### 1.2 核心版本号 X.Y.Z

核心版本号是当前开发周期最终要发布的正式版号。

1. 必须严格大于当前最新正式版。例如最新正式版为 `5.1.1`，则 `dev` 上的核心版本号至少为 `5.1.2`；不得继续用 `5.1.1` 发 beta，也不得使用比 `5.1.1` 更小的号。
2. 按 SemVer 语义递增：
   - `MAJOR`：存在不兼容的接口、数据格式或行为变更；
   - `MINOR`：向下兼容的功能新增，或需要单独标记的功能版本；
   - `PATCH`：向下兼容的问题修复与常规迭代。
3. 本项目日常迭代默认递增 `PATCH`。例如最新正式版为 `5.1.1`，本迭代包含若干功能改动与修复，目标版本定为 `5.1.2`，开发版从 `5.1.2-beta.1` 开始。只有需要单独标记功能里程碑时才递增 `MINOR`，例如 `5.2.0-beta.1`。
4. 核心版本号在迭代开始时确定。beta 发布后不得随意更换核心版本号，例如不得把 `5.1.2-beta.3` 直接改成 `5.1.3-beta.4`；确需更换目标版本时，必须从新核心版本的 `beta.1` 重新开始。
5. 不得使用两段式（`5.1`）或四段式（`5.1.2.1`）版本号。历史上出现过的 `4.71`、`4.9.8.1` 等写法仅用于兼容旧客户端，不得新增。

### 1.3 beta 序号 N

1. `N` 在每个核心版本内独立编号，从 `1` 开始：`5.1.2-beta.1`、`5.1.2-beta.2`、`5.1.2-beta.3`……
2. 每发布一个 beta，`N` 递增 `1`，不得跳号。
3. 核心版本变化后，`N` 必须重置为 `1`。例如 `5.1.2` 正式版发布后，下一轮开发从 `5.1.3-beta.1`（或 `5.2.0-beta.1`）开始，不得写成 `5.1.3-beta.8`。
4. 不得跨核心版本累加序号，也不得使用 CI 运行号、提交数、日期等全局递增数字代替 `N`。开发版的 `N` 同样按核心版本独立编号。
5. 已发布的 beta 序号不得复用。某个 beta 构建有问题时，发布 `N+1` 修复；如果问题严重且修复尚未就绪，可以先把该预发布转为 draft 或删除，阻止尚未更新的用户继续拉取，详见预览渠道文档。不得删除后重新用同一个 `N` 发布不同内容。
6. 同一核心版本的所有 beta 共用同一个更新日志条目，见 1.5。
7. `N` 只在真正发布时递增：跳过发布的推送、没有新提交而不发的测试版都不占号，见 1.6。

### 1.4 版本顺序与升级路径

客户端判断更新先比 `versionCode`：本机与候选都有 `versionCode` 且不相等时，只按它的大小判断；相等或候选缺失（历史 Release）时，再按 `versionName` 比较，遵循 SemVer 预发布优先级：

```text
5.1.2-beta.1 < 5.1.2-beta.2 < ... < 5.1.2 < 5.1.3-beta.1 < ...
```

必须满足以下升级路径：

| 当前版本 | 目标版本 | 是否应收到更新 |
|---|---|---|
| `5.1.2-beta.N` | `5.1.2-beta.N+1` | 是 |
| `5.1.2-beta.N` | `5.1.2` | 是 |
| `5.1.1` 正式版，未选测试版 | `5.1.2-beta.1` | 否 |
| `5.1.1` 正式版，已选测试版 | `5.1.2-beta.1` | 是 |
| `5.1.2` 正式版 | `5.1.2-beta.N` | 否 |

由此得到两条硬性要求：

1. `X.Y.Z` 正式版必须大于同一核心版本的所有 `X.Y.Z-beta.N`。这是 SemVer 的固有顺序，不得通过修改 `versionCode`、发布日期或发布渠道绕过。
2. beta 用户必须能升级到对应的正式版。正式版发布时：
   - `versionName` 必须是不带后缀的 `X.Y.Z`；
   - Release 不得标记为 prerelease；
   - 更新清单中的版本号必须是 `X.Y.Z`；
   - 不得只发布正式版 APK 而不更新客户端使用的更新清单。

测试版不做灰度分桶。在设置里选择测试版的用户会收到所有测试版。更新清单和 Release 说明里不再写 `rollout`：5.2.1 及更早的客户端找不到这个字段时按 100% 处理，新客户端不解析它。

`versionCode` 的要求：

- 必须单调不减。任何新安装包的 `versionCode` 不得小于它要覆盖的线上版本。
- 同一核心版本的正式版 `versionCode` 不得低于该版本所有 beta 包；建议在正式版发布前递增一次，确保严格大于 beta。
- 客户端检查更新优先比较 `versionCode`（#1021）：`versionName` 万一给高了，可以在 `versionCode` 继续递增的前提下改回去，客户端照样收得到。这不是跳过 `versionName` 递增的理由，上面的升级路径仍以 `versionName` 为准（同一核心版本内的预发布共用一个 `versionCode`，靠它排序）。
- 发版流程在 GitHub Release 正文里写一行 `<!-- versionCode: N -->`，客户端从这里读；R2 清单自带 `versionCode` 字段。不要删这行注释。

### 1.5 版本号写在哪里

| 位置 | 要求 |
|---|---|
| `app/build.gradle.kts` 的 `defaultConfig.versionName` | 只写本次迭代的目标正式版核心号，例如 `5.2.2`。不得手写 `-beta.N`、`-dev.N`；预发布后缀由 CI 统一生成。 |
| `app/build.gradle.kts` 的 `defaultConfig.versionCode` | 按发布节奏递增；发布前确认不低于线上任何可覆盖版本。 |
| `desktop/build.gradle.kts` 的 `desktopPackageVersion` | 必须与 `app` 的 `versionName` 逐字相同，且只能是 `x.y.z`（jpackage 限制）。`PackagingConsistencyGuardTest` 会校验。 |
| `shared/model/src/commonMain/resources/content/changelog.json` | 在数组顶部为核心版本 `X.Y.Z` 增加条目。beta 与正式版共用该条目；匹配逻辑会忽略 `-beta.N` 后缀。 |
| `README.md` 的版本徽章 | 发版后如有必要更新。 |
| CI 与发布脚本 | 不得硬编码版本号；必须从 `app/build.gradle.kts` 读取核心版本号，并据此生成 beta 后缀、tag 与更新清单。 |

发版前应当检查仓库中是否还有遗漏的版本字面量：

```bash
grep -rn "5\.[0-9]\+\.[0-9]\+" --include="*.kts" --include="*.kt" --include="*.md" . | grep -v "/build/"
```

把示例中的版本号换成当前版本；重点检查构建脚本、桌面端版本、更新日志与文档。

### 1.6 发版流程中的版本号操作

**开始一个新版本**

1. 确认当前最新正式版 tag 与版本号。
2. 把 `dev` 上 `app/build.gradle.kts` 的 `versionName` 提升为一个严格大于最新正式版的核心版本号，并同步递增 `versionCode`。
3. 在 `shared/model/src/commonMain/resources/content/changelog.json` 顶部追加该核心版本的条目；内容可以先占位，发版前补全。
4. 同步修改 `desktop/build.gradle.kts` 的 `desktopPackageVersion`。
5. 提交并推送到 `dev`。这次推送发布一个开发版；测试版 `X.Y.Z-beta.1` 由 `beta-sync` 在下一个发布日发出，急用时手动触发（见 [`docs/release.md`](docs/release.md)）。

**日常开发**

- 功能分支从 `dev` 拉出，通过 PR 合回 `dev`。
- 每次推送 `dev` 发布一个开发版（Dev 应用，APK 只发 GitHub，R2 仅发布 `dev.json`）。测试版由 `beta-sync` 每 2 天检查一次，`dev` 有新提交才发。序号由构建流程按同一核心版本递增，开发人员不需要手动修改 `N`。
- 如果本次改动包含新的用户可见功能或修复，确认 `shared/model/src/commonMain/resources/content/changelog.json` 中对应核心版本的条目已更新。
- 不得为了让版本号「看起来更新」而手动修改 beta 序号或核心版本号。

**跳过开发版**

1. 正常推送：CI 构建并发布开发版 `X.Y.Z-dev.N`。
2. 不想发开发版：在 head commit 的提交信息中加入 `[skip dev]`（`[skip preview]` 同效）。通过 PR 合并时，把标记写在 PR 标题里，确保它进入合并提交信息。CI 仍会执行版本号与更新日志校验、单元测试和 release 收缩检查，只是不构建、不发布开发版。
3. 测试版不受这两个标记影响：`beta-sync` 只看 `dev` 比上一个测试版有没有新提交。要立刻发测试版，手动运行 `Build & Release`（选 `dev`、`track=beta`）或 `beta-sync`（勾 `force`）。
4. 不得用跳过标记来绕过测试或版本号检查。该标记只控制「发不发」，不控制「测不测」。

**推送前检查清单**

- [ ] 本地相关单元测试已通过；涉及构建配置时，至少跑过一次 `assemblePreview` 或 `minifyReleaseWithR8`。
- [ ] 本次是否跳过开发版已经确定。
- [ ] 核心版本号严格大于最新正式版，`shared/model/src/commonMain/resources/content/changelog.json` 有对应条目，`desktopPackageVersion` 已同步。
- [ ] 如果跳过：`[skip dev]` 已写入 head commit 或 PR 标题。
- [ ] 推送后检查 Actions 结果：开发版已发布，或按预期跳过。

**发版节奏**

- 每周评估一次是否发正式版；不发则记下原因和下次评估要解决的问题。
- 决定发版后冻结功能：`dev` 只收与本次发版有关的修复，新功能等下一个核心版本。
- 发版条件：已知的崩溃、数据丢失、账号与隐私问题全部解决；release 方式的测试版真机跑过主要流程；`main` 没有 `dev` 缺的提交（`git log dev..main` 为空）。

**发布正式版**

1. 确认 `shared/model/src/commonMain/resources/content/changelog.json` 的核心版本条目完整，`issues` 只写发版时仍然存在的问题。
2. 确认 `versionCode` 不低于该核心版本的所有 beta 包。
3. 通过 PR 将 `dev` 合并到 `main`；不要在这一步修改核心版本号。
4. CI 在 `main` 上构建 `X.Y.Z` 正式版，创建正式 Release 并更新更新清单。
5. 正式版发布后，立即在 `dev` 上把核心版本号提升到下一个版本，并递增 `versionCode`（为 `main` 上的热修复预留空间），同时在 `shared/model/src/commonMain/resources/content/changelog.json` 顶部追加新核心版本的占位条目。
   - 如果忘记这一步，下一次 `dev` 构建的版本号将不大于最新正式版，CI 应当拒绝发布，见 1.7。

**热修复**

- 安全漏洞、隐私泄露、严重数据损坏或大面积无法使用，且影响当前正式版时启动，不等 `dev` 上的其他功能。
- 只带必要的修复和相关测试，分支名用 `hotfix/*`，通过 PR 合入 `main`。
- 从 `main` 拉出修复分支，递增 `PATCH` 发布新的正式版，例如 `5.1.3`；不要使用 `5.1.2.1`。
- 修复发布后，把 `main` 合并回 `dev`。解决冲突时保留 `dev` 上更高的核心版本号与对应的 `versionCode`，不要把 `dev` 降回热修复版本。

### 1.7 校验与失败处理

以下情况必须在 CI 或发布检查中直接失败，不得依赖人工记忆：

- `dev` 的核心版本号不大于当前最新正式版；
- `versionName` 带有非 `beta` 的预发布标识，或 beta 序号格式不合法；
- 预览 tag 不是 CI 生成的 `v<核心版本>-beta.<N>`，或同一个 beta 序号被不同内容复用（只允许同一次构建的重跑）；
- `shared/model/src/commonMain/resources/content/changelog.json` 缺少当前核心版本的条目；
- `desktopPackageVersion` 与 `app` 的 `versionName` 不一致；
- 新版本（该 `versionName` 还没有 tag）的 `versionCode` 不大于上一个正式版；或低于同核心版本已发布的 beta 包（正式版可以与 beta 同号，但不能更低）。CI 的 `Validate versionCode` 步骤执行这条；
- 带 `[skip dev]` / `[skip preview]` 的推送跳过了单元测试、版本号校验或更新日志校验。该标记只允许跳过开发版的构建与发布。

### 1.8 预发布序号的生成

- `N` 由 CI 每次构建时算出（`.github/scripts/prerelease_version.sh`）：查 GitHub 上同一核心版本、同一轨道已发布的 tag（`v<核心版本>-beta.N` 或 `-dev.N`），取最大 `N` 加 1，没有就取 `1`；同一个 run 重跑时按提交 SHA 找回上次的号。
- 测试版 APK 的 `versionName`、`preview.json`、Release 的 `name` 都是 `X.Y.Z-beta.N`，tag 是 `vX.Y.Z-beta.N`；开发版见 1.9。
- `6.0.1` 之前主应用的预览包是 `X.Y.Z-dev.<运行号>`，已停用。现在的 `-dev.N` 只用于独立的 Dev 应用，不与主应用的版本比较。

### 1.9 开发版独立应用

- `dev` 每次推送构建的开发版是独立应用「岱宗盒子 Dev」（包名 `com.xjtu.toolbox.dev`，#926），与正式版 / beta 并存，数据和登录各自独立；Dev 应用只接收开发版，主应用只在正式版与测试版之间切换，设置里另有「安装开发版（独立应用）」。
- 开发版 APK 的 `versionName` 是 `X.Y.Z-dev.N`，tag 是 `vX.Y.Z-dev.N`，Release 的 `name` 是 `Dev-X.Y.Z-dev.N`。`Dev-` 前缀不能去掉：客户端靠它认出 Dev 应用的包，旧客户端（开发版还和正式版同包名时）也靠它不把 Dev 包当成更新。
- 固定 tag `legacy-dev-transition` 的预发布是给同包名旧开发版的过渡版，装上后自动切回 beta。不要删除它，也不要让它被清理步骤匹配。
- 本地构建 Dev 应用：`./gradlew :app:assembleDebug -PdevApp`。

---

## 2. 分支与发布

| 分支 | 用途 | CI 行为 |
|---|---|---|
| `main` | 正式发布分支 | 构建正式版，创建 `vX.Y.Z` Release，更新正式渠道 |
| `dev` | 日常集成分支 | 每次推送发布开发版（head commit 带 `[skip dev]` 时只跑检查）；测试版由 `beta-sync` 定时发布 |
| `feat/*`、`fix/*`、`chore/*` 等 | 功能与修复分支 | 通过 PR 合回 `dev` |

- 功能与修复分支从 `dev` 拉出，默认合回 `dev`；只有发版时才把 `dev` 合入 `main`。
- 推送到 `main` 后，CI 用签名密钥构建 Release APK，并按 `versionName` 创建或更新对应的 GitHub Release；Release 说明由 `shared/model/src/commonMain/resources/content/changelog.json` 自动生成，其中 `issues` 字段写发版时仍存在的问题。
- 应用内公告（含投票）统一在 `dzhz-server` 管理后台 `https://admin.dzhz.top/announcements` 创建、编辑、发布和下线；`announce` 分支的 `bulletin.json` 是服务端为旧版 App 自动导出的兼容产物，不要手改或再用讨论区发公告。
- 开发版的发与不发由 head commit 的 `[skip dev]` 决定，测试版由 `beta-sync` 或手动触发决定；不要通过删除或修改已有 Release 来模拟跳过。
- 不得直接向 `main` 推送日常开发提交；紧急热修复也应当通过分支与 PR 完成。
- 进 `main` 的 PR 只收 `dev`、`hotfix/*` 和只改 `.github/` 的 `ci/*`，由 `main-guard` 检查。
- `main` 上的独有提交当天合回 `dev`；暂时合不了的开 Issue 记录原因。
- 讨论区命令、插件市场、投票统计的实现在 [`xjtu-dzhz/automation`](https://github.com/xjtu-dzhz/automation)，本仓库只留事件入口，按 SHA 固定。改实现去那边，再更新入口的 SHA；应用内公告不再走 `automation`。
- 不得手动创建或删除 CI 生成的 Release/tag，不得修改其版本号或安装包附件；发布记录的止血操作按预览渠道文档执行。
- 预览渠道的止血与分发细节见 [`docs/release.md`](docs/release.md)。该文档如与本文冲突，以本文为准。

### 2.1 应用内公告

- 标题不超过 20 字，正文不超过 120 字；详细内容发布于社区，公告附链接。
- 「重要」：影响使用、账号或数据安全，或需用户限期操作。
- 「必须更新」：旧版本无法正常使用或存在安全问题，停用原有更新渠道或服务，或版本有特别重大的改进。因重大改进使用的，须经开发组商定。
- 其他公告使用「通知」；面向开发者的内容发布于社区。
- 除「必须更新」外，均须设置截止时间，一般为 7 天，最长 30 天。
- 同一时间「重要」公告不超过 2 条。
- 发布前须在手机上预览，并由另一名成员复核。

## 3. 提交与 PR

- 提交信息使用 Conventional Commits 风格：`feat(scope): ...`、`fix(scope): ...`、`refactor(scope): ...`、`chore(scope): ...`、`docs: ...`、`test: ...`、`ci: ...`。
- `scope` 使用模块名或功能名，例如 `home`、`schedule`、`update`、`ci`；没有明确范围时可以省略。
- 一个提交只做一件事。格式化、重命名与行为修改尽量分开，便于 review 和回滚。
- 只改 `.github/**`、文档的提交推到 `main` 不会触发正式版构建（`build.yml` 有 paths-ignore），不需要靠 `[skip ci]` 防重发。
- GitHub 的定时（`schedule`）是尽力而为：整点最挤，常晚几小时甚至整次丢掉，cron 分钟别用 0 / 30。要紧的任务别只靠定时，留着 `workflow_dispatch` 手动补跑。
- PR 描述应当说明：改了什么、为什么改、如何验证（命令、测试结果、必要的截图或录屏）。
- 涉及 UI 的改动应当附截图或录屏；涉及更新与发版的改动应当说明版本号与升级路径。
- 不得在提交、Issue、PR 或截图中包含账号、密码、Cookie、API Key、签名口令或其他凭据。

合并前真机检验：

- 涉及 Android 应用运行或界面的 PR，**应当**在最终确认合并前安装本 PR 最新且 `gate` 通过的 CI 构建包，在真机上完整走一遍改动涉及的流程；确有困难（如缺少特定系统环境或校内网络环境）时，至少安装检查相关界面与基础功能可正常打开不崩溃，并在 PR 中注明未覆盖项与原因。
- 获取包时使用本 PR 最新 CI 构建包（如 Actions 运行产物或后续直链 / PR 更新渠道）。PR Gate 只产出 Android 的「岱宗盒子 PR」（包名 `com.xjtu.toolbox.pr`，Debug 编译、公开的测试签名，与正式版 / beta / Dev 数据隔离；在 Dev 应用的开发者选项里可以直接装，见 [`docs/release.md`](docs/release.md)，未开 R8；R8 混淆与资源收缩问题仍由 §1.6 发版前 release 方式测试版兜底），不为每个 PR 全平台打包。草稿 PR 默认不出包，需贴 `ci/apk` 标签。
- 无安卓真机兜底：PR 作者没有安卓真机时，可先使用 **Android 模拟器**安装本 PR 最新 CI 构建包自验改动涉及的界面与流程（在「机型 / 系统」处注明为模拟器及系统版本），同时在 PR 中 `@xjtu-dzhz/dzhz-dev` 或请合并人 / 有真机的协作者下载该 PR 最新 CI 包完成真机代验。
- 豁免范围与非 Android 端：纯文档（`*.md`、`docs/**`，不含打进包的 `resources/content/`）、Issue / Discussion 模板、非构建类脚本与非构建 workflow、仅 `server/` / `desktop/` / `web/` 改动、仅单元测试（`*Test.kt`）、纯注释、仅改 `pr-gate.yml` / `build.yml` 且不影响应用代码，以及公共层中仅限 `jvmMain` / `wasmJsMain`（不影响 Android）的改动可豁免 Android 真机检验；依赖升级与影响打包的 Gradle 构建脚本改动仍需真机启动检查。涉及桌面端、Web 等非 Android 平台特有代码时，按需由对应环境的开发者拉取分支或本地构建验证即可。
- 仅在 CI 排队、故障或下载受阻时允许例外改用本地构建包替代，并在 PR 中注明原因。
- 证据要求：勾选 PR 模板并填写「机型 / 系统」（使用模拟器自验时注明模拟器及系统版本）；涉及 UI 改动所附的截图 / 录屏尽量来自该 CI 构建包。
- 责任人与复测：合并前原则上由 PR 作者自验（无安卓真机时可按上述兜底由模拟器自验 + 协作者/合并人真机代验），且合并人需确认已有一方在真机上验过；合并前修 review 意见推新 commit 后，若影响运行逻辑应当基于新 CI 包复测。

Review 与合并：

- 第一轮 review 意见都要回应：要么修改，要么说明为什么不改。
- 第二轮起只修真问题：会导致行为出错、崩溃、丢数据或有安全隐患的才改；Minor、Trivial、架构建议、代码风格这类回一句「这个 PR 不处理」即可，觉得值得做就另开 Issue 记录。
- 代码风格检查不作为合并门槛：复杂度、多余括号之类，CodeFactor 标红也不挡合并。
- 满足三个条件即可合并：编译和测试通过，review 走完一轮，以及适用 PR 已完成合并前真机检验（豁免项除外）。
- CodeRabbit 仅在开 PR 时自动审一次（配置见根目录 `.coderabbit.yaml`），后续推送不再自动重审，也不把 PR 标为「要求修改」；需要重审时评论 `@coderabbitai review` 手动触发。回应首轮意见后，PR 作者也可以尝试新建一条仅含 `@coderabbitai approve` 的顶层评论关闭其评审讨论（是否允许触发与提交审批取决于仓库配置，不会自动合并 PR，也不会绕过 GitHub 的其他合并要求）。

## 4. 构建、测试与模块边界

- 本地环境：JDK 21、Android SDK 37。构建命令见 [`README.md`](README.md)。
- 提交 PR 前至少运行与改动相关的单元测试；App 模块的基线命令是：

  ```bash
  ./gradlew :app:testDebugUnitTest
  ```

- CI 会运行 `pr-gate`：按模块依赖找出这次改动影响到的模块，它们的编译和测试都要通过；对不上模块的改动（根构建脚本、版本目录等）跑全量。依赖关系从 Gradle 脚本里读，新增模块不用改 CI；要强制全量就贴 `ci/full` 标签。不要把 Android/JVM 专属依赖带进 `:core` 的 `commonMain`。
- 扫描全仓库源码的规则检查在 [`guard/`](guard)，它是独立构建，不依赖业务模块，改了代码的 PR 都会跑，本地用 `./gradlew -p guard test`。新增一条就在里面加一个 `*GuardTest`：用 `Repo` 取源码，用 `KotlinText` 分清代码、注释和字符串；附一条「检查本身认得出违规写法」的用例；例外写进名单并注明原因，名单里用不上的条目会报错。只看一个模块自己的检查仍放在那个模块里。
- `String.format`、`toSortedMap`、`java.time`、`Dispatchers.IO` 在 JVM 上能编译、在 wasmJs 上不能，只看 import 查不出来。改共享层后应当真编一次 wasmJs，例如 `./gradlew :shared:model:compileKotlinWasmJs :feature:home:compileKotlinWasmJs`。
- 共享层（`:shared:{model,navigation,designsystem,network}`、`:feature:*`、`:core`）同时有 iOS 目标（`iosArm64`、`iosSimulatorArm64`）。新增 `expect` 时要在 `iosMain` 补 `actual`，暂时做不了的可以先 `TODO()` 或返回空值并写明原因。iOS 的 klib 在 Windows、Linux 上也能编，例如 `./gradlew :shared:model:compileKotlinIosArm64`；链接与运行要在 Mac 上，见 [`iosApp/README.md`](iosApp/README.md)。`pr-gate` 会把公共层编译到 `iosArm64`，编不过不能合并；链接、模拟器测试和启动验证在 `iOS Build`，只在 iOS 自己的文件变动或手动触发时运行。
- 只做 Android 的开发者可以在用户级 `~/.gradle/gradle.properties`（不进仓库）写 `toolbox.ios=false` 关掉 iOS 目标，省去 Kotlin/Native 工具链下载与同步时间；不得在仓库根的 `gradle.properties` 或 CI 里关掉它。
- 修改桌面端时运行 `./gradlew :desktop:test`；涉及安装包时确认 `desktopPackageVersion` 已同步。

新功能写在哪：

- 新功能**必须**写在公共层（`commonMain`），包括页面、ViewModel、取数和解析、文案、各种判断规则。写在 `app` 里的功能只有 Android 能用，桌面、Web、鸿蒙和 iOS 都要等人再搬一遍；
- 只有必须调各端私有接口的部分才写在 `app` 或 `androidMain`：弹通知、定时唤醒、后台任务，读写系统日历、定位、蓝牙、相机、录音，桌面小组件，以及应用内更新、一镜到底、自动勿扰这类 Android 才有的功能；
- 用到这些接口时，也只把调系统的部分留在 Android。什么时候提醒、提醒什么这类规则写在公共层，留接口给各端实现；
- 需要直连学校的功能代码照旧放 `:data`（见下方模块说明）；
- 公共层不加没有鸿蒙（`ohosArm64`）版本的库，也不用 Compose 1.13 才有的接口：鸿蒙端直接编译公共层源码，目前是 Compose 1.12；
- PR 往 `app` 加了新文件的，必须在描述里说明为什么不能放公共层；
- 加新页面要在各端登记，位置见 [`docs/mobile-shell.md`](docs/mobile-shell.md#加一个页面)。

模块依赖方向：

- `:feature:*` 只依赖 `:shared:{model,navigation,designsystem,network}`，功能模块之间不得互相依赖。例外有两个。`:feature:agent-rive` 是 `:feature:agent` 里骨骼角色的画法，依赖后者，只由 `:app`、`:desktop`、`:web` 引用，`:core` 和 `:server` 不引用（免得把原生库带进去）。`:feature:termreport` 是学期手账和年度手账，要把校园卡、小游戏、小岱、首页的数据放在一起算，所以依赖那几个功能模块和 `:shared:data`；没有 wasmJs 目标；
- 功能模块要的数据接口（`*Source`、`AgentTransport` 等）放 `:shared:model`，因为 `:shared:data` 没有 wasmJs 目标；实现由各平台壳注入（Android、桌面用 `:shared:data`，Web 用 `:shared:network` 的 serve 客户端，iOS 用 `:shared:data` 的 Ktor 实现）；
- 界面文案写在模块的 `l10n/zh-CN.json` 和同目录的 `en.json`，构建时生成 `XxxStrings`，页面里用 `XxxStrings.current.键名`；参数写成 `{name}`，两种语言的参数要一致。译法拿不准的在英文后面加 `(?)`。不用翻译的中文（解析学校页面的关键字、只给模型或日志看的文字）在行尾写 `// l10n-ignore`，`L10nGuardTest` 会查；
- 大段文字和静态数据放成单独的文件，不写成 Kotlin 字符串，见 [`docs/bundled-content.md`](docs/bundled-content.md)；
- 搜索框做本地过滤时用 `String.matchesSearch`（`io.github.xjtudzhz.pinyin`，拼音、首字母都能搜），不再各写 `contains(query, ignoreCase = true)`；只用在名称、标题这类短字段上，正文、描述仍用 `contains`（长文里拼音前缀几乎处处命中）。要按匹配程度排序的列表用 `:shared:model` 的 `searchRanked`（原文 < 全拼 < 首字母）。注意空查询两者都算搜不到，空查询显示什么由调用方先判断。它来自另开的 [xjtu-dzhz/kmp-pinyin](https://github.com/xjtu-dzhz/kmp-pinyin)，暂时 vendor 在 `:thirdparty:pinyin`、经 `:shared:model` 的 `api` 带给各模块；要改匹配规则先改上游再同步过来（见 `thirdparty/pinyin/README.md`）；
- `:core` 只放各端共用的应用壳（`shell/`；手机端再往上一层是 `main/`、`nav/`，见 [`docs/mobile-shell.md`](docs/mobile-shell.md)）与演示模式（`demo/`），不放功能代码；
- `:data` 放同时用到 `:shared:data` 和功能模块的代码，例如后台提醒检查、小岱工具层、学辅资料页、学期手账的联网取数。目标是 jvm、android 和 iOS，网页端用不到：不依赖平台的放 `commonMain`，用到 OkHttp、`java.*` 的放 `jvmAndAndroidMain`；只依赖其中一边的代码仍应放进 `:feature:*` 或 `:shared:*`；
- `:ios` 是 iOS 壳，依赖 `:core`、`:shared:data`、`:data` 与 `:feature:termreport`，在手机上直连学校，不连 `:server`；取数用 `ktorMain` 的公共代码，经 `shared/data/src/iosMain` 的 `campus` 包给 `:ios` 用；
- 通用控件、玻璃、转场和卡片板在独立的组件库 [compose-dzhz-ui](https://github.com/xjtu-dzhz/compose-dzhz-ui)，盒子经子模块 `thirdparty/compose-dzhz-ui` 直接引源码。首次拉取后执行 `git submodule update --init`。改控件先改库，合入后在盒子里把子模块更新到新提交；同时改两边时在 `local.properties` 写 `dzhz.ui.dir=本机的库目录`；`:shared:designsystem` 只留盒子自己的（主题包、课程颜色、小岱卡片、GitHub 帖子）；
- 不得提交构建产物、APK/AAB、`build/` 目录、签名文件或本地配置。唯一的例外是 `app/pr-test.keystore`：它是故意公开的测试签名，只签 PR 测试包。

## 5. 凭据与本地文件

以下文件已被 `.gitignore` 忽略，只能存在于本地或 CI Secrets，不得提交：

- `release.jks`、`keystore.properties`；
- `feedback.properties`；
- `leaderboard.properties`（线上小游戏排行榜服务端在独立仓库 `Guochaoo/dzhz-server` 部署，审核 AK 走 `wrangler secret`，扩展词表走 `BANNED_EXTRA`）；
- `local.properties`。

需要新增本地配置时，应当同时更新 `.gitignore`，并在文档中说明配置项与获取方式；不要把真实凭据写进示例。

## 6. 规范维护

- 本文件是开发规范的唯一入口。新增规则直接追加到对应章节，不要在多个文档里维护互相矛盾的副本。
- 修改规则时，必须在同一个 PR 中更新负责执行该规则的 CI 检查、单元测试或脚本。规则与实现不一致时，以本文件为准，并尽快修正实现。
- 模块专属的设计与实现细节放在 `docs/` 下，只写现行行为与约束，不写开发过程记录；过时内容直接删除。

| 文档 | 内容 |
|---|---|
| [`docs/release.md`](docs/release.md) | 发版渠道、预览构建、止血、R2 分发、PR 测试包 |
| [`docs/desktop.md`](docs/desktop.md) | 桌面端打包、CI、凭据存储 |
| [`docs/api-contract.md`](docs/api-contract.md) | serve 模式运行方式与 `/api/*` 契约 |
| [`docs/archive-format.md`](docs/archive-format.md) | 三端通用的存档格式 |
| [`docs/pidai.md`](docs/pidai.md) | 小岱：中断、结果卡、读文档、语音输入、MCP |
| [`docs/pidai-rive.md`](docs/pidai-rive.md) | 小岱 Rive 角色原型：结论、素材属性、体积与开销 |
| [`docs/plugins.md`](docs/plugins.md) | Android 插件：包格式、API、构建与安装、限制 |
| [`docs/mobile-shell.md`](docs/mobile-shell.md) | 手机外壳：安卓、iOS、鸿蒙共用哪些，各端要接什么 |
| [`docs/one-take-sharedview-kit.md`](docs/one-take-sharedview-kit.md) | 首页卡片「一镜到底」转场 |
| [`docs/themes.md`](docs/themes.md) | 主题包：格式、能换什么、怎么出图看效果 |
| [`docs/ui-guidelines.md`](docs/ui-guidelines.md) | 界面约定：刻度、颜色、页面骨架、控件怎么选、玻璃件 |
| [`docs/campus-sports.md`](docs/campus-sports.md) | Android 校园体育的接口、缓存和办理边界 |
| [`docs/library-plan.md`](docs/library-plan.md) | 图书馆座位图：标注数据、工具、画法 |
| [`docs/bundled-content.md`](docs/bundled-content.md) | 随包带的文本（校园指南等）：放哪、怎么读、各端怎么带 |
| [`iosApp/README.md`](iosApp/README.md) | iOS 端：现状、运行方式、代码位置、开发提示 |
