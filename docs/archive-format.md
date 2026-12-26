# 存档格式

设置里的「导出 / 导入存档」在 Android、桌面、Web 三端共用同一种格式，实现在 `feature/settings/.../archive/`。三端各自的落盘容器不统一（Android 是 SharedPreferences + Room + `cache/data_cache*`，桌面是数据根下的 `<store>.properties`，Web 是 `localStorage["xjtu-toolbox.<store>.<key>"]`），统一的是 store 名、键名、值语义和存档这一层。

## 目录布局

```
<archive>/                      # 目录即存档，zip 只是传输形态
  manifest.json
  optional/appearance.json      # 可选的外观偏好，仅补缺项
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
| `version` | 当前为 `1`；不认识就报错，端内不做任何改动 |
| `createdAt` | ISO-8601 带时区 |
| `createdBy` | `android` / `harmony` / `ios` / `desktop-linux` / `desktop-windows` / `desktop-macos` / `web` / `serve` |
| `appVersion` | 导出端的版本文本 |
| `noAccount` | 可缺省；无账号概念的端导出时为 `true` |
| `accounts[]` | `{accountId, suffix, accountType, lastUsedAt}` |
| `stores[]` / `files[]` | 存档内出现的 store 名与文件相对路径，按码点升序 |
| `redacted[]` | 按策略剔除的条目，导入端据此提示哪些内容没有带过来 |
| `ttlClass` | 可缺省，仅作提示，TTL 由读取方代码决定 |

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

## `optional/appearance.json`

鸿蒙的偏好导出只含部分显示设置。如果将这些键声明为完整的 `global/stores/app_settings.json`，旧版镜像导入会删除未列出的本机设置。因此这里使用独立的可选路径，沿用 v1 的类型编码（`store=app_settings`，空后缀），不列入清单的 `stores` 和 `files`。只枚举标准路径的旧读取端会跳过该文件。

共享导入器在合并、镜像两种模式下都只补缺项。导入前校验设置名、值类型、配色组合和本机冲突。若同一存档另有完整的应用设置记录，或预览之后出现与待补设置冲突的本机编辑，应停止并重新预览。可选文件不恢复账号、协议、网络模式、任意文本、图片或依赖账号身份的页面顺序。完整存档仍按原标准路径处理。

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

二进制文件（后缀不区分大小写匹配 `.jpg`、`.jpeg`、`.png`、`.webp`、`.gif`、`.ttf`、`.otf`、`.woff2`）按原始字节进出 zip 与目录，不经 UTF-8 编解码；档案格式版本仍保持 `1`（`ARCHIVE_VERSION = 1`）。`manifest.files[]` 同时列出文本与二进制相对路径，按码点升序。

数组按固定键排序输出，不依赖数据库返回顺序。

## 不进存档的内容

凭据与会话（`xjtu_credentials`、`xjtu_accounts`、`xjtu_cookies`、`cookies_*`、`sites_*`、`agent_config_secure*`、`github_community`、`community_images_*`）、serve 访问令牌（`serve`）、WebDAV 同步凭据与状态（`webdav_credentials`、`webdav_sync`，永不进档案也不进 `redacted`，镜像档红线永不清空）、`*_fallback` 迁移残留、`data_cache_meta`（换包判据），以及 Android `data_cache*` 目录本身（换包即清空，不是用户数据）。

## 导入

默认合并：

- 两边都有的键按 `at` 新者胜，任一方缺 `at` 时本机胜；
- 本机有、存档没有的键保持不变；存档有、本机没有的写入；
- `set` 整体覆盖，不做并集（否则「取消收藏」永远同步不过去）；
- 三族行数组（自建日程、下载任务、书架）**逐行**按业务身份比对，不当成一整份文件：自建日程认「账号 + 学期 + 课名 + 星期 + 节次 + 周次 + 创建时刻」，下载任务认去掉签名的视频地址，书架认 `ssno`。本机没有的行追加并在本机重新分配自增主键（两台设备的自增 `id` 互不相干），两边都有的本机胜。

用户可在导入时选「用备份替换本机」：只对存档里出现过的 store 与 `files/` 族生效，删除本机多出的键；行族里内容不同的行按存档改写（保留本机主键），行族不删行；存档没出现的 store（含其他账号）一个字不动。上文的凭据类 store 无论如何都不删。替换前不自动备份。

落地是一步一步的，每一步先记下原来的样子；镜像档中途失败就按记录撤回（行族在 Android 上一族一个 Room 事务，撤回时删掉新插的行、写回被替换的行），撤不回的笔数会写进失败原因。缺 `manifest.json`、`format` 或 `version` 不认识、JSON 截断时在写第一笔之前就报错。

桌面启动时导入数据根下的 `archive/` 目录或 `*.zip`；本机导出写到 `<数据根>/export/`，不在扫描位置，不会被自己导回来。

Android 启动时只认迁移队列 `files/archive/`：处理完的档案挪进 `processed/`，失败的挪进 `failed/`；设置页预览用的副本放在 `files/archive_preview/`，启动时只清理、不导入。导过的档案身份记在 `files/archive_imported.txt`。

## TTL

存档只存 `at`，不存过期判定；同一份数据被不同端读到时按各自代码里的 TTL 判断。只有墙上时钟可以落盘，负的 age 按 0 处理。各档位：课表族 `forever` / `term`（90 天）、成绩报表 7 天、CDN 空教室 1 天、直查空教室 7 天、座位数 365 天、站点快照 12 小时、反馈回复 6 小时、考勤 2 小时（全量重扫 3 天）、收纳 30 天 / 7 天。

## WebDAV 自动同步目录布局

多端自动同步共用同一个 `<rootUrl>/<remoteDir>/` 目录（与单包备份 `dzhz-archive.zip` 位于同一目录下，格式版本仍保持 `ARCHIVE_VERSION = 1`）：

```
<rootUrl>/<remoteDir>/
  state.json                        # schemaVersion, rev, updatedAt, updatedBy, sharedPath, sharedSha256, profiles{}, blobs{}, accountIds[]
  shared/snapshot-<rev>-<dev>.zip   # 无凭据、不含形态槽位键与重媒体二进制的共享快照
  profiles/<slotId>.json            # 分形态布局槽位：mobile-compact / tablet-wide / desktop-web
  blobs/<sha256>.bin                # 头像与壁纸等媒体去重对象
```

- **旧版迁移**：远端不存在 `state.json` 但存在 `dzhz-archive.zip` 时，首次同步或预览自动读取旧包并按三方合并平滑迁移到 `state.json` + `shared/snapshot-*.zip`；旧包不主动删除。
- **并发与回滚**：写 `state.json` 采用 `If-Match` 乐观锁与 `412` 重试；本地写回前记录最近 3 次回滚快照（`sync_rollback/patches.json`），支持一键撤销。
- **Android 旁挂时间戳店**：Android 用独立 SharedPreferences `archive_written_at`（`ArchiveRegistry.WRITTEN_AT_STORE`）记录各键最近写入时间，以支持按 `at` 做跨端合并；该店标为 `excluded`，**永不进入存档、同步快照或系统备份**（`data_extraction_rules.xml` 已排除）。

## 测试

跨端互换用同一份存档夹具，三端各导入一次并断言同一批值（Web 侧见 `ArchiveInteropTest`）。另需覆盖：字节稳定、往返可读、坏存档不改端内数据、凭据不出现、后缀规则、`#written_at` 归一化。桌面只能比解析后的键值，`.properties` 首行时间戳注释导致字节不可比。
