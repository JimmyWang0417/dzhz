# 校园乐跑：实时跑步合同

> **状态（2026-12-02）：** 原生实时跑步实现（前台定位服务、加密草稿、轨迹上传、
> `stopRunV278` 提交）已从本仓库移除，实时乐跑改为内嵌学校 H5。本文保留为
> 学校接口合同与安全边界的参考记录，不再是待实现的代码规格。
> 下文对原生采集、草稿、上传和结果页的描述均为已移除实现的历史约定，
> 不表示当前应用仍提供这些能力。

本文只记录从学校 H5 公开构建产物中核对到的合同，用于理解「跑前配置 → 采集 →
打卡 → 轨迹文件 → 上传 → 提交 → 核对」的字段与语义。所有字段名、单位与失败语义都来自脚本，
不是推测；脚本未见的内容明确标为「未见」。

原始脚本只保存在本机 `.dev-tools/downloads/`，不提交、不运行、不加载。下表是
2026-12-01 的版本；学校升级后必须重新核对。

| 文件 | 字符数 | 作用 |
| --- | --- | --- |
| `pages_run-runing.e26187c6.js` | 65 675 | 跑步中：GPS、打卡、抓拍、结束 |
| `pages_run-detail.b6de0902.js` | 59 655 | 轨迹回放与详情 |
| `pages_run-record.3386574b.js` | 38 646 | 记录列表 |
| `pages-run-index.fc86f57c.js` | 44 645 | 起点页：跑区、时段、开跑校验 |
| `fitness-h5-index.js` | 335 435 | Vuex `map` 模块、请求封装、AES、OSS、坐标转换 |

`pages_run-rule.50796e57.js` 是体测成绩换算表，与乐跑无关，不要据它解析跑步规则。

## 信封与加密

v3 路径前缀 `https://tyxylp.xjtu.edu.cn/v3/api.php/`，表单 `ostype=5&data=密文`。
明文是业务字段加 `timestamp`（秒）、`version=1`、`nonce`（6 位）、`ostype=5`、
`sign=SignMD5(按 key 排序拼接 + salt)`，与 `FitnessProtocol.buildApiPayload` 一致。
响应 `{status, info, data}`，`status==1` 时 `data` 再 AES 解密；`status` 101/102/103
是登录态失效。实现复用 `CampusSportsHttp.request(path, fields, legacy = false, write = true)`，
不新增第二套加密。

轨迹文件使用同一组硬编码 AES-128-CBC 密钥，密文再 Base64；**不做 gzip**。

## 跑前配置 `Run2/beforeRunV260`

无参数。响应 `data` 即整份配置。

| 字段 | 类型 | 含义 |
| --- | --- | --- |
| `run_zone_id` / `run_zone_name` | string | 当前跑区 |
| `run_zone_list[]` | array | `{id, name, point_type, time[{start_time,end_time}]}`；`time` 为 `0,0` 表示不限 |
| `run_zone_latlng[]` | string[] | 跑区多边形，每项 `"lng,lat"`（注意与点位相反） |
| `run_zone_latlng_invalid[]` | string[] | 禁行多边形，格式同上 |
| `is_limit_range` | 0/1 | 是否启用跑区范围限制 |
| `log_logic` | 1/2/3 | 跑区有效性：1 恒真、2 区内点数 ≥ `pass_num`、3 占比 ≥ `pass_rate` |
| `point_type` | 1/2/4 | 普通 / 离线 / 校内外混合 |
| `point_num` | number | **根级**点数，仅在 `event_info` 存在时使用；否则用时段 `min_log_num` |
| `event_info` | object | 存在即走根级 `point_num` 分支 |
| `log_mode` | "2" / 其它 | "2" 为定向打卡（按 `index` 顺序），其它为自由打卡 |
| `repeat_num` | number | 定向跑重复轮数，`clocksNum = pointNum * (repeat_num + 1)` |
| `refresh_point_count` | number | 打卡点刷新阈值 |
| `random_distance` | number | 点位解锁距离随机上限（米），默认 100 |
| `pace_str` | string | 全局配速 `"min~max"`，单位**分/公里** |
| `time_rule_arr[]` | array | 见下 |
| `run_line_info` | object | 见下 |
| `run_start_time` / `run_end_time` | number | 学期可跑时段 |
| `running_time[]` | array | 每日时段 `{start_time,end_time}`，空数组表示不限 |
| `week_time[]` | string[] | 允许的星期，取自 `dayjs().day()`（周日 0） |
| `rule_status` | 0/1 | 1 才可跑 |
| `run_tip_type` | number | 大于 0 禁止开跑 |
| `run_notes` / `run_tips` | string | 须知 / 提示 |
| `run_notes_status` / `run_notes_time` | 0/1 / number | 是否弹须知、停留秒数 |
| `is_capture_zone` | 0/1 | 是否启用抓拍校验 |
| `capture_type` | 1/2 | 1 定时抓拍、2 打卡次数校验 |
| `capture_config.capture_interval` | number | 抓拍匹配容差（秒） |
| `is_register_face` | 0/1 | 0 时禁止开跑，需先在学校页面注册人脸 |
| `offline_gameList_status` | number | 2 表示离线跑区模式 |
| `running_standards_h5` | string | 达标标准页面地址 |

### 时段 `time_rule_arr[]`

| 字段 | 类型 | 含义 |
| --- | --- | --- |
| `start_time` / `end_time` | number | 时段边界；起点页按「当日秒偏移」与当前时间比较 |
| `min_log_num` | number | 该时段最少打卡点数 |
| `min_distance` | number | 最少里程（公里） |
| `pace_str` | string | 该时段配速 `"min~max"`（分/公里） |
| `point_num_online` / `point_num_offline` | number | 仅 `point_type==4` 时使用 |

`map/now` 从 `Date.now()` 减去当日零点再除以 1000，`map/timeRule`
以当日秒偏移筛选 `time_rule_arr`；不能将这一比较当作毫秒时间戳比较。

### 点位 `run_line_info`

| 字段 | 类型 | 含义 |
| --- | --- | --- |
| `point_list[]` | array | `{id, index, jingwei, address, type}`；`jingwei` 是 `"lat,lng"`；`type` 1 必修 / 2 候选 |
| `log_max_distance` | number | 打卡半径（米） |
| `point_max_distance1` / `point_max_distance2` | number | 候选点一级/二级分配半径（公里） |
| `point_num` | number | 线路点位总数 |

点位没有 `name`、`radius`、`mandatory` 字段；半径统一取 `log_max_distance`。
### 分配和解锁

2026-12-02 重新核对公开的 `index.a950452b.js`、`chunk-vendors.336ad250.js`、
`pages_run-runing.e26187c6.js`。关键调用为 `map/setClocks → f560 → 225e/3956 → d460`：
`f560` 是 shuffle，`d460` 为 Fisher–Yates 洗牌，不能将其误读为按 `index` 排序。

1. `pointOptions` 排除已经通过的点；必经候选只取 `type=1`，普通候选只取 `type=2`，
   未知类型不当作普通候选。必经点不受候选半径约束。
2. 必经池和普通池分别洗牌；先取最多 `pointNum` 个必经点，再用一级半径内普通点补齐。
   结果不足则重新从二级池选择。普通跑的 `pointNum` 来自当前时段 `min_log_num`，
   根级 `point_num` 属于活动/其他模式。
3. 定向跑 `log_mode=2` 每次只揭示一个新点；通过后再从尚未通过的候选池分配下一个。
   H5 先截成一个再判断是否不足，因此 `pointNum>1` 的首次分配会再次使用二级候选池。
   不能用“已揭示点数不足 pointNum”拦住这种合法开跑。
4. 定向点的 `dis` 在首次揭示时保存为 `当前两位小数公里数×1000 + floor(random×(random_distance−50))+50`，
   `random_distance` 缺省 100 时需要再跑 50–99 米；配置为 300 时是 50–299 米。
   还必须同时进入打卡半径才能通过。
   重组页面或计时更新不得重新抽取这个门槛。
5. 定向目标总数为 `pointNum×(repeat_num+1)`；普通自由打卡的目标数就是 `pointNum`。
   普通打卡可在同一真实样本上通过多个已分配且落在半径内的点。
6. `isInLimitZone` 检查当前位置二级半径内候选总数是否不少于 `pointNum`，
   与必经点优先选择是两个判断。刷新额度读取 `refresh_point_count`，按账号及上海日期保存。

距离 helper 使用 6378.137 公里地球半径，先量化到 0.1 米。用于候选范围时还会把公里数
保留两位后再比较；用于打卡半径时保持米值。合成坐标差分执行确认：
`(34,108)→(34.009,108)` 为 1001.9 米，但候选比较值为 1.00 公里，不能混用两种精度。

公开 H5 的这条普通跑路径在客户端分配点，未发现额外的选点接口。原生跑前页分配一次，
显式刷新时重抽，开始前用新定位核对点集是否仍可用；页面重组、地图缩放不重抽。
校内外混合、离线同步和人脸抓拍使用额外合同，原生尚未支持时明确阻止开始，
不得把它们当作普通跑并伪造通过结果。

本机留存配置（非本轮从手机联网刷新）为 `log_mode=1`、`point_type=1`、10 个 `type=2`
候选点、时段 `min_log_num=2`、根级 `point_num=0`、候选半径 1/2 公里、
刷新额度 3、`random_distance=300`。当前普通跑不使用定向距离解锁，不能将定向规则强加于它。

## 坐标

学校点位与上传轨迹都是 **GCJ-02**；Android GPS 原始观测是 WGS-84。H5 用
`qqMapTransGpsMap(lat, lng)` 纠偏，常量 `g=6378245`、`d=0.006693421622965943`，
越界（经度 73.66–135.05、纬度 3.86–53.55 之外）原样返回，结果保留 6 位小数。
原生端只在进入样本时转换一次，存 GCJ；地图展示时再转回 WGS，禁止重复转换。

## 校时与切区

- `Run/getTimestampV278`：无参数，响应 `timestamp` 为**秒**。仅用于门禁：与本地时间
  偏差超过 10 分钟拒绝开跑；H5 不写回本地时钟，跑步中与恢复都不再校时。
- `Run/setRunZone`：`run_zone_id`，仅当值变化时发送；成功后立即重读 `beforeRunV260`。

## 上传

### `WpIndex/getOssSts`

无参数，响应字段：`AccessKeyId`、`AccessKeySecret`、`SecurityToken`、`bucket`、
`Expiration`（大写 E）、`callback`。地域硬编码 `oss-cn-hangzhou`，即
`https://{bucket}.oss-cn-hangzhou.aliyuncs.com`；响应里**没有** `endPoint` 或 `dir`。

上传为 **POST multipart**（`uni.uploadFile`，字段名 `file`），不是 PUT：

| 表单字段 | 值 |
| --- | --- |
| `key` | 对象路径 |
| `policy` | `Base64(JSON {expiration: now+1h, conditions: [["content-length-range",0,1073741824]]})` |
| `OSSAccessKeyId` | `AccessKeyId` |
| `signature` | `Base64(HmacSHA1(policyBase64, AccessKeySecret))` |
| `x-oss-security-token` | `SecurityToken` |

对象路径（2026-12-02 真机实测确认）：

```
Public/Upload/{keyName}/run_record/{String(Date.now()).slice(-3)}/{YYYY-MM-DD}/{Date.now()}-{Math.floor(150*Math.random())}.{ext}/{临时文件名}
```

`keyName` 为 `file`（轨迹）或 `pic`（拍照）；`ext` 取自待上传临时文件的后缀（实测为 `cn`），
末段是平台上传封装自动追加的临时文件名（UUID 形态）。提交时 `record_file` 取
`key.split("Public/Upload/file/")[1]`，`record_img` 取 `key.split("Public/Upload/pic/")[1]`。
表单字段只有 `key/policy/OSSAccessKeyId/signature/x-oss-security-token/file`
（**不含 `callback`**，实测未发送），`file` 的 Content-Type 为 `text/plain`。
临时凭据只驻留内存，过期时间按 `Expiration` 判断。

### 轨迹文件

`createTxt(Encrypt(JSON.stringify(points)))`：内容为 AES 后的 Base64 文本，无压缩。

`points` 是**一维对象数组**。`groupPoints` 只是中间分组操作，`record` 的 reduce 会
将各段展开回一维。详情页直接对解密结果 `map` 并读取 `a/o`，没有再次展平二维数组。

| 键 | 含义 |
| --- | --- |
| `a` | 纬度（GCJ-02，6 位小数） |
| `o` | 经度（GCJ-02，6 位小数） |
| `s` | 速度 m/s，2 位小数 |
| `p` | 暂停标记，1 表示该点属于暂停段 |
| `b` | 本次位移累计之前的已跑整公里数 |
| `c` | 配速字符串 `"分′秒″"`，每累计 100 米用该区间的距离/时间计算，非全程平均配速 |
| `l` | GPS 丢失标记，1 表示该点起累计距离断开 |
| `d` / `e` | 脚本保留、实际不出现 |

`record.file` 先按 `p` 切段，末段若为暂停段则丢弃，然后展开全部保留段。
内部暂停点保留 `p=1`，缺失路段保留 `l=1`，不补点、插值或跨断点累计距离。
H5 过滤 falsy 值，因此 0 速度、0 公里等键可缺省。没有真实样本时暂停不生成 `(0,0)` 点。

## 提交 `Run/stopRunV278`

2026-12-01 用手机 Chrome DevTools 直接读了运行中的 H5 store，`map/record` 模板与
`fitness-h5-index.js` 的记录构造函数都核对过。请求恰好 16 个键：

| 字段 | H5 实际取值 |
| --- | --- |
| `term_id` | 写死 `1`（配置里的 `term_id` 是 `"4774"`，H5 不发） |
| `game_id` | `areaCode`，即 `config.game_id` / `run_zone_id`（本校 `"18"`） |
| `start_time` / `end_time` | 秒；`startTime/1000`。`start_time == 0` 时改为 `end_time - used_time`，若仍晚于首个打卡点再减 180；非 0 且晚于首个打卡点则改为 `首个打卡点 - 3` |
| `log_data` | `JSON.stringify(point_list)`，空数组时为 `""` |
| `file_img` | 固定 `""` |
| `is_running_area_valid` | `isRunningAreaValid ? 1 : 0` |
| `mobileDeviceId` / `mobileModel` / `mobileOsVersion` | 写死 `1`（H5 本身如此，不是脚本占位） |
| `step_info` | 固定 `{"interval":60,"list":[]}` |
| `step_num` | 写死 `1` |
| `used_time` | 秒，等于 `time` 计数器，暂停不计 |
| `distance` | 公里；累加值，模板初值 `"0.0"` |
| `record_img` | 拍照 OSS key，无则 `""` |
| `record_file` | 轨迹 OSS key，取 `full.split("Public/Upload/file/")[1]` |

记录对象里还有 `type`、`showType`、`_id`、`beforePass`、`log_num`、`file`、`run_zone_name`、
`log_mode`、`point_type_str` 等字段，但提交前被过滤掉，只发上表 16 个。
`beforePass = 1e3 * distance > 200`（即 >0.2 km）。

自由跑（`type=="2"`）走 `Run/stopFreeRunV220`，请求体相同，但不需要打卡点。

响应：成功时 `data` 是对象，含 `record_id`（详情页直接用它与列表 `id` 对应）。
`info == "跑步记录已存在"` 时拦截器返回字符串 `"has"`，页面据此视为已存在并删除本地
草稿。其他失败只 toast `info`，脚本未见幂等键或去重字段。

原生端约定：`record_id` 是唯一强关联；提交前持久化草稿，连接失败/超时/无法解析
一律进入「结果待核对」，不自动重试，不重定向重放。

## 打卡记录序列化

`point_list` 每项键：`latitude`、`longitude`、`longtitude`（错拼，与 `longitude` 同时出现）、
`point_id`、`time`（秒）。H5 先形成通过点的数据，再按照当前 `clocks` 的分配顺序组装，
不能将最后结果简单理解成按 `index` 或通过时间排序。未打卡的点只发
`{point_id: id}`，不带经纬度与时间。脚本没有最小打卡间隔校验。

## 采集侧校验（脚本实测）

| 规则 | 值 |
| --- | --- |
| 单点速度 | > 10 m/s 丢弃（toast「获取位置信息失败（103）」） |
| 采样间隔 | 两点时间差 < 2 s 丢弃（104） |
| 零位移 | 距离为 0 丢弃（105）；坐标未变丢弃（102） |
| 单跳距离 | > 150 m 标记 `lose=1`（106），不再累计距离 |
| 定位失败 | 107；指数退避 `min(1000*2^(n-1), 10000)` |
| 最小保存距离 | 公里数保留两位后乘 1000 必须严格大于 200 m |
| 精度 | 脚本未见 `accuracy` / `android_gps_*` 字段；`enableHighAccuracy` 为 true |
| 模拟定位 | 脚本未见检测 |
| 未上传记录 | 本地 ≥ 3 条禁止开跑 |

原生额外使用系统原始采集时间，跑前定位最多 5 秒，采集断档超过 15 秒另起段，
精度大于学校过程门槛的样本不入轨迹，模拟定位暂停。150 米跳点不再因时间间隔较长
而补算距离；开始定位按用户要求允许到 100 米，仍提示超过学校建议精度的风险。
这些额外约束防止把未观测路段当成真实运动，不代表学校网页存在相同精度过滤。
零位移不反复添加轨迹样本，但保留定位新鲜度，避免站定等候时被误判为 GPS 中断，
也避免放大 `pass_num` 或区域占比的样本数。噪声锚点没有移动时仍检查最近样本的两秒间隔。

定位订阅由 Android 页面和前台服务共用的 `SportsRunLocationTracker` 管理，支持系统
GPS、融合定位和网络提供器；请求高精度、两秒间隔且不批量延迟。连续 15 秒无有效更新时
重建订阅并请求一次当前位置；暂停、页面退到后台或销毁时取消对应监听和未完成请求。
跑步中的订阅由前台服务持有，不随页面停止；页面回到前台会重查权限并重新连接预览定位。
较差的其他提供器不能立即覆盖仍新鲜的较好位置，重复或倒序采样不重复交付。

地图允许显示两分钟内的上次真实位置，超过五秒后标注“上次定位 N 秒前，正在重新获取”；
这仅用于显示，不能用于开始、刷新选点、补里程或补打卡。跑步地图直接订阅服务的最新
位置，避免把最后一个轨迹点误当成当前定位。权限撤销后再次继续会同时恢复定位和计时器。

原生当前每账号保留一条未处理草稿，上传或明确放弃前不能开始另一条；
尚未实现 H5 的三条待上传队列。不会为开始新跑而自动覆盖旧草稿。

## H5 容器接入状态（2026-12-02）

用户最新选择直接封装学校 H5。Android 新增 `SportsRunWebScreen` 并接到实时乐跑入口，
复用 `fitness` 会话，以 hash query 启动学校跑步页，独立处理 WebView 定位授权和主题样式。
原生链路已移除，本文件仅保留接口研究记录。

容器已完成地图高度、主题、手势、定位回中与缩放、提示关闭状态及加载显示的适配，
具体行为见 `campus-sports.md`。真机已检查查询页面和 H5 地图交互，
真实跑步提交、学校计分及长期后台定位仍未完成验证。

## 成绩判定

客户端 `passRules` 只检查当前时段的最低公里数、目标打卡数、配速；
其平均速度先用两位小数公里数及活动秒数计算并保留两位，再换算配速。
`max_distance` 不能据此推断为客户端额外的拒绝条件。`is_running_area_valid` 独立计算：
`log_logic=1` 恒为真；2 检查跑区内轨迹样本数 ≥ `pass_num`（不是 `min_log_num`）；
3 检查跑区内样本占比 ≥ `pass_rate`。暂停样本不参与分母；禁区仅在限制跑区开关开启时排除。

这些是客户端提示和提交字段，不能代表服务端完整的作弊检测或最终 A/B 类判定算法。
原生结果页区分“本地预检”“上传接收”“学校有效状态”；只有 `record_status=1` 才展示
学校判定有效，仍由学期成绩确认最终计次。服务端私有判分逻辑未取得源码，不能声称已完全复刻。

## 核对

- `WpRun/getTermRunRecord`：`{term_id, page}`，每页 10 条；列表项含 `id`、`start_time`（秒）、
  `distance`、`title`、`record_status`。
- `Run/recordDetailV270`：`{record_id, record_uid, year_num}`；`record_status==1` 才是有效成绩，
  否则显示 `record_failed_reason`。
- 列表没有按时间或 ID 过滤的参数；只有 `record_id` 能强关联本次提交。
- 从上传直接打开详情时，H5 默认 `year=""`、`visit_uid=""`，原生使用同样参数读取本次 ID；
  响应编号若存在则必须相同，缺少 `record_status` 视为待核对。查询失败保留已接收草稿及重试入口。
- 对象上传后先保存 `trackKey`；学校提交发出前原子保存 `UNCERTAIN`，
  中断、取消或回执丢失后不盲目重传。`RECEIVED` 及已有记录不再写入；缺少编号的非重复回执不算成功。

## 未确认

1. 学校服务端完整的有效性、A/B 类关联、反作弊和跨时段判定。
2. 固定 `mobile*` / `step*` 的服务端用途，以及重复错拼的经度字段读取优先级。
3. 原生真实跑步的 OSS 上传、学校接收、有效状态与成绩计次闭环。
4. 真机熄屏长时间定位、漂移、重启及权限撤销的实际表现。
5. 离线/混合、人脸抓拍、活动跑的完整原生支持。

文档与测试只保留字段合同及合成数据，不保留个人打卡坐标、记录时间、记录 ID 或真实 OSS 对象名。
