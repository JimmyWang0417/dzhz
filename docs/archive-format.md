# 存档格式

设置里的「导出 / 导入存档」在 Android、桌面、Web 三端共用同一种格式，实现在 `feature/settings/.../archive/`。三端各自的落盘容器不统一（Android 是 SharedPreferences + Room + `cache/data_cache*`，桌面是数据根下的 `<store>.properties`，Web 是 `localStorage["xjtu-toolbox.<store>.<key>"]`），统一的是 store 名、键名、值语义和存档这一层。

## 目录布局

```
<archive>/                      # 目录即存档，zip 只是传输形态
  manifest.json
  global/                       # 无账号后缀的 store
    stores/<store>.json
    files/<相对路径>
  accounts/<suffix>/            # suffix = AccountContext.suffixFor(accountId)
    stores/<store>.json
    files/<相对路径>
```

端内名 = `<store>` + 账号后缀；桌面再加 `.properties`，Web 再加 `xjtu-toolbox.` 前缀。例如 `accounts/_2253415556/stores/course_colors.json` ⇄ `course_colors_2253415556.properties`。

账号后缀：`null` → `default`，其余为 `_` + 把非字母数字逐字符换成 `_`（`""` → `_`）。这是多对一映射，`manifest` 记录原始 `accountId`，导入时发现两个账号映射到同一后缀必须报错，不得合并。

## `manifest.json`

| 字段 | 说明 |
|---|---|
| `format` | 固定 `xjtu-toolbox-archive` |
| `version` | 普通档案为 `1`，旧节次键会合并多条日程时为 `2`。遇到未知版本，导入在写入前停止 |
| `createdAt` | ISO-8601 带时区 |
| `createdBy` | `android` / `ios` / `desktop-linux` / `desktop-windows` / `desktop-macos` / `web` / `serve` |
| `appVersion` | 导出端的版本文本 |
| `noAccount` | 可缺省；无账号概念的端导出时为 `true` |
| `accounts[]` | `{accountId, suffix, accountType, lastUsedAt}` |
| `stores[]` / `files[]` | 存档内出现的 store 名与文件相对路径，按码点升序 |
| `redacted[]` | 按策略剔除的条目，导入端据此提示哪些内容没有带过来 |
| `ttlClass` | 可缺省，仅作提示，TTL 由读取方代码决定 |

只有同一个自建日程文件中出现旧版无法区分的行，导出时才把根目录的 `manifest.version` 升到 `2`。例如，两条预约的账号、学期、名称、星期、节次、周次、创建时刻都相同，但起止分钟不同。一条只记节次、另一条有精确分钟时也一样。相同业务键的重复行和单个精确预约仍使用 `1`。各 store 文件保持版本 `1`，行数组内容不变。旧版导入器会在预览时报告不认识版本 `2`，升级后即可恢复。

## `stores/<store>.json`

```json
{
  "format": "xjtu-toolbox/store",
  "version": 1,
  "store": "app_settings",
  "suffix": "",
  "keys": {
    "dark_mode":      { "t": "s", "v": "dark" },
    "favorite_seats": { "t": "set", "v": ["A-1", "B-2"] },
    "last_check_at":  { "t": "l", "v": 1760000000000, "at": 1760000000000 }
  }
}
```

- `t` ∈ `s` / `b` / `i`（int32）/ `l`（int64）/ `f`（float）/ `set`（字符串数组），必须带类型标签，否则 Properties 与 localStorage 无法往返。
- `v` 不可为 `null`：三端写 `null` 都等于删键。空字符串是 `{"t":"s","v":""}`，空 `set` 不等于键不存在。
- `at` 可选，UTC epoch 毫秒，表示最近一次写入。桌面 / Web 的旁挂键 `<key>#written_at` 在存档里一律折进 `at`，不作为独立键出现。
- 输出必须字节稳定：`keys` 按 key 码点升序，`set` 去重升序；注入固定时钟后两次导出字节相同。
- `store`、`suffix` 字段与文件路径一致。

### 督学应用名单

[小岱督学](pidai.md#小岱督学android)将所选应用的包名集合存为全局设置 `pidai_study/targets`，随存档导入导出，也参与 WebDAV 同步（`CORE_SYNC`）。实验性无障碍选项仅在内存中保留。存档和同步都不包含系统授权或督学运行状态，恢复名单不会切换检测方式、授予权限或启动督学。

## `files/**`

已经是 `AppJson` 编码的 JSON 原样搬运，不重新建模。

| 路径 | 内容 |
|---|---|
| `files/agent_sessions/index.json`、`convo_<id>.json` | 小岱会话索引与会话内容 |
| `files/courses/custom_courses.json` | 自建课程行数组（`id` 是导出端本机的自增主键，导入时不沿用） |
| `files/media/download_tasks.json` | 下载任务 |
| `files/jiaocai/jiaocai1_shelf.json` | 教材书架 |
| `files/schedule/<key>.json` | 课表族缓存（课表、考试、教材、学期、开学日等），课表族只走这里，不走 `stores/` |
| `files/schedule/score_report.json` | 成绩报表缓存，文件名不带学号（账号已由路径区分）；导入时也认旧名 `score_report_<学号>.json` |
| `accounts/<suffix>/files/profile/avatar_custom.jpg` | 用户自定义头像（二进制原始字节，不经 UTF-8 编解码） |
| `global/files/themes/<themeId>/`（预留） | 自定义/混搭主题包预留（`theme.json` 及旁侧图片/字体资源） |

二进制文件（后缀不区分大小写匹配 `.jpg`、`.jpeg`、`.png`、`.webp`、`.gif`、`.ttf`、`.otf`、`.woff2`）按原始字节进出 zip 与目录，不经 UTF-8 编解码。二进制文件本身不改变档案版本。`manifest.files[]` 同时列出文本与二进制相对路径，按码点升序。

数组按固定键排序输出，不依赖数据库返回顺序。

## 不进存档的内容

凭据与会话（`xjtu_credentials`、`xjtu_accounts`、`xjtu_cookies`、`cookies_*`、`sites_*`、`agent_config_secure*`、`github_community`、`community_images_*`）、serve 访问令牌（`serve`）、WebDAV 同步凭据与状态（`webdav_credentials`、`webdav_sync`，永不进档案也不进 `redacted`，镜像档红线永不清空）、`*_fallback` 迁移残留、`data_cache_meta`（换包判据），以及 Android `data_cache*` 目录本身（换包即清空，不是用户数据）。

升级后清哪些缓存、什么时候算换了版本，各端同一份规则，见 `UpgradeCaches`：安卓清 `data_cache*` 目录，iOS、桌面、网页清 `schedule_cache*`。启动时先清理，再导入存档，刚导入的内容不会被清掉。

## 导入

默认合并：

- 两边都有的键按 `at` 新者胜，任一方缺 `at` 时本机胜；
- 本机有、存档没有的键保持不变；存档有、本机没有的写入；
- `set` 整体覆盖，不做并集（否则「取消收藏」永远同步不过去）；
- 三族行数组（自建日程、下载任务、书架）**逐行**按业务身份比对，不当成一整份文件：自建日程认「账号 + 学期 + 课名 + 星期 + 节次 + 周次 + 创建时刻」。若 `0 ≤ startMinuteOfDay < endMinuteOfDay ≤ 1440`，还要比对这两个分钟值，避免同一节次内的不同预约被合并。旧档案缺少分钟字段或区间无效时沿用原键。下载任务认去掉签名的视频地址，书架认 `ssno`。本机没有的行追加并在本机重新分配自增主键（两台设备的自增 `id` 互不相干），两边都有的本机胜。

新旧自建日程混合导入时先匹配完整业务键。两边只有一边提供有效分钟，另一边缺少起止分钟两列或两列都是 `-1` 时，只有同一旧键在本机和档案各对应一条日程才视为同一行。档案中重复出现的完整业务键只计一次。合并保留本机内容，镜像可从档案补全分钟，旧档案也不会抹掉本机已有的精确时间。两种方式都保留原来的本机编号。

若同一旧键对应多个预约，按各自的完整业务键保留所有行。此时无法判定旧行属于哪个预约，缺少分钟的日程可能需要手动核对。仅缺起点或终点、区间非法时不与精确预约配对。以上规则用于离线导入，WebDAV 三方合并仍依赖同步基线。

用户可在导入时选「用备份替换本机」：只对存档里出现过的 store 与 `files/` 族生效，删除本机多出的键；行族里内容不同的行按存档改写（保留本机主键），行族不删行；存档没出现的 store（含其他账号）一个字不动。上文的凭据类 store 无论如何都不删。替换前不自动备份。

落地是一步一步的，每一步先记下原来的样子；镜像档中途失败就按记录撤回（行族在 Android 上一族一个 Room 事务，撤回时删掉新插的行、写回被替换的行），撤不回的笔数会写进失败原因。缺 `manifest.json`、`format` 或 `version` 不认识、JSON 截断时在写第一笔之前就报错。

桌面启动时导入数据根下的 `archive/` 目录或 `*.zip`；本机导出写到 `<数据根>/export/`，不在扫描位置，不会被自己导回来。

Android 启动时只认迁移队列 `files/archive/`：处理完的档案挪进 `processed/`，失败的挪进 `failed/`；设置页预览用的副本放在 `files/archive_preview/`，启动时只清理、不导入。导过的档案身份记在 `files/archive_imported.txt`。

## 默认培养方案

学业进度在账号对应的 `degree<suffix>` 存储中用 `default_plan_<账号原文的 SHA-256 十六进制摘要>` 保存默认方案。值为 JSON 字符串，包含方案代码 `code`、名称 `name`、学院 `college` 和年级 `grade`。抵扣确认仍使用独立的 `confirmed` 键。临时预览不写入默认方案，选择也不会提交给教务系统。

默认方案随手动备份导出，启用 WebDAV 后按核心设置同步。恢复教务默认会删除当前账号的选择，下一次同步按共同基线传播删除。普通合并导入会保留本机独有的选择，镜像导入只对备份声明的存储执行删除。已导出的备份和历史快照不会随本机清除而改写。

## TTL

存档只存 `at`，不存过期判定；同一份数据被不同端读到时按各自代码里的 TTL 判断。只有墙上时钟可以落盘，负的 age 按 0 处理。各档位：课表族 `forever` / `term`（90 天）、成绩报表 7 天、CDN 空教室 1 天、直查空教室 7 天、座位数 365 天、站点快照 12 小时、反馈回复 6 小时、考勤 2 小时（全量重扫 3 天）、收纳 30 天 / 7 天。

## WebDAV 自动同步目录布局

多端自动同步和单包备份 `dzhz-archive.zip` 共用同一个 `<rootUrl>/<remoteDir>/` 目录。

```
<rootUrl>/<remoteDir>/
  state.json                        # schemaVersion, rev, updatedAt, updatedBy, sharedPath, sharedSha256, profiles{}, blobs{}, accountIds[]
  shared/snapshot-<rev>-<dev>.zip   # 无凭据、不含形态槽位键与重媒体二进制的共享快照
  profiles/<slotId>.json            # 分形态布局槽位：mobile-compact / tablet-wide / desktop-web
  blobs/<sha256>.bin                # 头像与壁纸等媒体去重对象
```

- **旧版迁移**：远端不存在 `state.json` 但存在 `dzhz-archive.zip` 时，首次同步或预览自动读取旧包并按三方合并平滑迁移到 `state.json` + `shared/snapshot-*.zip`；旧包不主动删除。
- **账号不同的设备**　本机没有保存的账号的存储、文件、头像和自建日程行，以及这一端不认识的存储和文件，不参与合并和删除判断，不写进本机，上传时原样放回。自建日程按行里的 `accountId` 区分，没写账号的行归本机；好友课表等几个账号共用的存储按键名里的账号区分。规则只有一份，在公共层的 `SyncScope`，各端在 `SyncSnapshotProvider` 里说明本机有哪些账号、认识哪些数据。新增的存储或文件如果某一端读不回来，那一端必须声明不认识，否则下次同步会被当成用户删除。
- **账号变动后的第一次同步**　基线记录当时本机有哪些账号（`localAccountIds`，只存在本机）。有账号从本机移除后，本机缺少的内容不算用户删除；新登录的账号，本机若留有没有写入时间的旧副本，以云端为准。旧版本的基线没有这项记录，升级后第一次同步时任何一边缺少的内容都按保留处理，所以升级前后删除、还没同步到各设备的内容会恢复一次。
- **删除账号**　只影响本机。选择清除本地数据时，先作废整份基线再清空该账号的内容，云端和其他设备上的都还在，重新登录后可以取回；选择保留时，本机和云端都不动。退出登录不移除账号，照常参与同步。
- **整段存放的自建日程**　旧桌面版和旧 Serve 还会把自建日程整段写成 `global/stores/custom_courses.json`，各账号混在一起。新版只按行同步 `files/courses/custom_courses.json`，云端那份原样留给旧版本，不再更新，也不进预览。升级后第一次同步时，同一条日程以云端的行为准。自建日程有内容却解析不了时，同步会报错停止，不当成没有日程。
- **分钟级预约兼容性**　升级后的首次合并会用旧节次键和原有行哈希识别未改动的预约，保留尚未同步的删除。合并成功后按分钟区间保存新基线。旧版已经合并丢失的记录需要从仍保留明细的备份恢复。
- **同步目录升级**　首次发布包含上述冲突行的合并快照时，`state.json` 的 `schemaVersion` 从整数 `1` 升为对象 `{"major":2}`。缺省值仍为 `1`。旧客户端按整数读取且不检查数值，所以只写数字 `2` 无法阻止旧端覆盖明细。遇到对象时旧版会报告“远端 state.json 格式无效”，此时应升级客户端，切勿删除或手改远端文件。
- **防止版本回退**　目录升级后，即使只剩一条预约，后续同步仍沿用新版协议。成功同步过新版目录的设备还会在本机基线中保存最低版本。发现远端目录变回旧版或缺少 `state.json`，同步会在合并前停止，避免误把缺行当成删除。请恢复完整的新版同步目录，或改用新的空目录。
- **并发与回滚**：写 `state.json` 采用 `If-Match` 乐观锁与 `412` 重试；本地写回前记录最近 3 次回滚快照（`sync_rollback/patches.json`），支持一键撤销。
- **Android 旁挂时间戳店**：Android 用独立 SharedPreferences `archive_written_at`（`ArchiveRegistry.WRITTEN_AT_STORE`）记录各键最近写入时间，以支持按 `at` 做跨端合并；该店标为 `excluded`，**永不进入存档、同步快照或系统备份**（`data_extraction_rules.xml` 已排除）。

## 测试

跨端互换用同一份存档夹具，三端各导入一次并断言同一批值（Web 侧见 `ArchiveInteropTest`）。另需覆盖：字节稳定、往返可读、坏存档不改端内数据、凭据不出现、后缀规则、`#written_at` 归一化。桌面只能比解析后的键值，`.properties` 首行时间戳注释导致字节不可比。
