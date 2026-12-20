# 校园体育

Android 的「校园体育」：体育课程、乐跑、体质测试。沿用 `AppRoute.Fitness` 和 `fitness` 业务会话；首页体测摘要、小岱查询、学期手账和桌面 / Web 的体测成绩页仍走原来的 `FitnessSource` / `FitnessApi`，桌面 / Web 没有写入入口。

## 范围

| 分区 | 原生支持 |
| --- | --- |
| 体育课程 | 我的课程、按学期、当学期 / 下学期预选、收藏、课程详情、选退课、课程总分与分项 |
| 乐跑 | 学期成绩、A/B 类统计、月 / 日记录、免跑状态、14 周计次日历与达标预测、学校规则 |
| 体质测试 | 公告、各学年成绩与分项历史、毕业分数、体测二维码、评分标准与附加分试算 |

不做：体测预约、免测 / 缓测申请（已下线，旧版遗留的这两类未核对记录读取时作废）；补测查询（只开学校页面，不推测补测资格）；乐跑排行榜、免跑申请；课程签到、请假、作业。

实时乐跑只内嵌学校 H5（`SportsRunWebScreen`），定位、打卡、提交都由学校页面完成。原生跑步实现已删除。

## 代码

- `:shared:model` `CampusSportsModels.kt`：模型、`CampusSportsSource`、不确定写入异常。
- `:shared:data` `CampusSportsApi`（解析学校合同）、`CampusSportsTransport`（会话、加密、请求）、`FitnessProtocol`（v3 加密与签名）。
- `app/.../sports/`：页面、ViewModel、`SportsWriteStore`（待核对写入日志）、`SportsRunWebScreen`。
- WebView 账号存储清理：`util/WebViewAccountStorage.kt`。

缓存、ViewModel、传输实例按账号切换代数隔离，切换后到达的旧响应丢弃。

## 学校合同

核对于 2026-12-01，来源是学校公开 H5（入口 `https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/#/pages/index/index`），未使用任何账号数据。学校升级前端后须重新核对。

- **v3**：前缀 `https://tyxylp.xjtu.edu.cn/v3/api.php/`，`FitnessProtocol` 的 AES/CBC 加密与排序字段签名，表单 `ostype=5&data=密文`。解码支持整段密文、`status/data` 信封及列表；失败信封不能当成空列表或写入成功。
- **legacy**：前缀 `https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/public/index.php/index/`，用体测登录建立的 PHP Cookie 会话。

| 业务 | 路径 | 参数 / 解析要点 |
| --- | --- | --- |
| 课程首页、学期 | v3 `WpCourse/studentCourseHome` | `term_id, course_id`；`all_term[].id/name`，首项为当前学期 |
| 课程列表 | v3 `WpCourse/myCourse`, `listCourse`, `myFavoriteCourse` | `term_id`；可选课列表 `course_type=1/2` 为本学期 / 下学期预选 |
| 课程详情 | v3 `WpCourse/courseDetail` | `course_id, term_id, card_id=0`；用 `button_info` 的 `name/desc/code/is_request` |
| 课程办理 | v3 `WpCourse/taskCourse`, `addFavorite` | 办理前重新核对学期和详情；用学校按钮 code；221 加入课程按学校要求校验口令 |
| 课程成绩 | v3 `WpCourse/getStudentGymScore` | `data.total_score`；`detail[].name/original_score/weight/score` |
| 乐跑学期、成绩 | legacy `extracurricular_activity/getTermList`, `getTermScore` | PHP Cookie 外还需签名的 `uid/school_id/token/login_type/user_type/timestamp/nonce`，签名后追加 `mobileDeviceId/ostype/version` 及 `term_id` |
| 乐跑记录 | legacy `extracurricular_activity/getTermScoreDetails` | 同上认证，带 `name=有效次数`；`type=0` A 类、`type=3` B 类；返回完整 `month/list[].day/desc/val`，无分页、无记录详情编号 |
| 乐跑进度提示 | v3 `Run2/beforeRunV260` | 只读学校统计及 `run_notes/run_tips` |
| 体测公告 | legacy `News/getSchoolNoticeList`, `getSchoolNoticeDetail` | `page/notice_type/type`、详情 `id` |
| 分项历史 | legacy `Report/getItemDetails` | `year_num/item_num`；保留各次 `exam_time/value_1/value_2` |
| 毕业分数 | legacy `fitness/getGraduationScore` | `result/msg/data`；`scoreTotal/scoreGrade`，`allScore` 决定是否显示各学年 |
| 体测二维码 | v3 `WpLogin/UserInfo` | 用 `number` 编码（不用 `qrcode_info`） |

- 数值保留学校含义：缺失不显示成 0，0 分 / 0 次正常显示，「免跑」等状态不转数字。
- 乐跑记录的 `val` 可能是 `1次/2.32公里`：明细只取「次」前的整数；成绩汇总字段仍严格按整数解析。
- legacy 返回「获取登录信息失败!」也视为认证失效。

## 乐跑计分

- A 类 × 1 + B 类 × 0.5，目标 40 分；第 1–14 周每周 A/B 合计最多计 4 次，未用名额不顺延。
- 学校 `total_score_num` 含 B 类，先减 `activity_run_nm` 得 A 类；缺任一统计时不以 0 补齐。
- 第一周周一取日程同一份学期起点缓存，缺失时经教务接口补取并写回；取不到就报错，不猜开学时间。
- 记录全部可解析且 A/B 合计与成绩一致，才自动确认本周用额；否则标「待核对」，按剩余 0–4 次显示可用范围。刷新失败或分页未读完时同样不确认。
- 预测只在本地算，最高分假设后续全为 A 类。

## 评分标准

依据 2026-12-01 用户提供的截图转录（`SportsFitnessStandards.kt`）：七项权重合计 100%，等级分界 60/80/90，标准分最高 100、附加分最高 20；男女、大一大二 / 大三大四的力量与耐力附加分门槛。截图没有完整单项标准分表，所以不推算单项标准分。学校标准变化时需要新的截图来源。

## 写入安全

学校没有提供幂等键，超时的写入无法确认最终结果，所以：

- 写入请求体一次性，关闭连接失败重试和重定向，不自动重登重放；超时、5xx、无法解析或缺少成功 `status` 都记为「结果不确定」。
- 提交前同步写入账号隔离的核对日志（不含口令、原因、图片）；成功或明确被拒才移除。存在未核对记录时禁止再次办理。
- 只有用户核对学校记录后手动确认，才解除本机限制；刷新到的学校状态不自动解除。日志损坏时保持禁止写入，提供恢复入口。
- 删除账号会保留未核对日志；清除应用数据或卸载会丢失，不能据此推定学校请求已取消。
- 只读请求认证失效可重登一次，并用新 token 重新签名。

## 实时乐跑容器

- 复用体育会话，经 hash query 把 token 交给学校页面；只同步体育主机自身未过期的 Cookie，离开时删除本次安装的 Cookie。分享、外部打开等出口会去掉账号与会话参数。
- 认证入口（体育页、带 `site` / `cookieClient` 的 `BrowserScreen`、指向 `xjtu.edu.cn` 的地址）必须等 WebView 账号存储清理确认完成才加载，最多等 15 秒，超时报错重试，不降级。系统 WebView 不支持清理完成回调时要求更新 WebView。
- 可选的样式优化在独立插件仓库 [`xjtu-dzhz/dzhz-plugin-sports-run-ui`](https://github.com/xjtu-dzhz/dzhz-plugin-sports-run-ui)，App 不内置；插件不会自动点「开始乐跑」。

### 锁屏和切换应用（#1065）

Android 各构建均包含后台定位支持。进入实时乐跑后，允许通知和精确定位，在学校页面手动开跑。看到“后台定位已开启”和持续通知后，可以锁屏或切到音乐应用。回到盒子时继续使用本次跑步页面。若未看到开启提示，锁屏或切到后台可能中断定位，建议保持亮屏。手机的省电策略、定位开关和通知通道也可能影响运行。

- 只在校方跑步页观察 `isStart` 与 `runTime`。前台先见到待跑，再观察到开始标志及两个连续递增的正计时值才申请启动。查看成绩、打开待跑页、载入已经计时的页面均不直接启动服务。
- 仅对应的 WebView 维持窗口可见状态，服务就绪后允许设备自动熄屏。定位类型的前台服务不申请全天候后台位置权限，不读取、存储或转交坐标。学校页面继续负责定位、打卡、轨迹处理、提交与计分。
- 在通知中停止后台定位不会结束或保存学校的跑步记录，请回到学校页面操作。暂停、结束、退出、切号、权限失效、计时超过 3 秒没有增长、页面失效或达到 3 小时上限时释放保持。若后台保持中断，返回同一页面时会提示核对轨迹。进程被终止后不自动重启服务。

### 验收范围

模拟器用无网络权限的离线测试页走闭环。需另外用同一台真机、同一路段分别在亮屏前台、熄屏和切换应用下核对学校页面保存的轨迹和里程，特别检查绕圈回到原点时的转角、缺段、直线跳点或页面重载。计时器和终点定位正常不足以证明沿途记录完整。

校方页面的开始、暂停和结束信号仍需实测。厂商冻结、长时间省电、网页后台动画的耗电发热也待验证。反馈请提供设备、系统及 WebView 版本和中断时间，勿附账号、含令牌的页面地址或个人轨迹。
