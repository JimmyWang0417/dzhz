# 图书馆座位图

33 个区域都按标注用 App 风格重绘。没有标注、或标注尺寸和学校当前底图对不上的区域，显示学校原图。

## 数据

- 一个区域一份 JSON：`tools/library-plan/<区域码>.json`，打包进 `shared/model/src/commonMain/resources/content/library-plans.json`（区域名单生成在 `feature/library/.../PlanMapsGenerated.kt` 的 `PLAN_MAP_AREAS`）。
- 坐标一律用学校底图的原始像素，左上角为 (0, 0)，和座位接口 `qseatuist` 的座位矩形同一套坐标。
  底图：`http://rg.lib.xjtu.edu.cn:8086/static/images/ui10/<区域码>.jpg`（校外走 WebVPN）。
- `w`、`h` 必须等于底图尺寸。学校换了底图，App 自动退回原图，这时需要重新标注。
- 区域码、楼层码见 `shared/model/.../LibrarySeatQr.kt`。

已知缺口：插座全部没标（底图上没有这项信息）；窗只有 eastnorthda 标了；
inno1central、inno2central、inno2north2、inno2north3、inno2south2、inno2west 在底图上找不到入口，yanta1floor 入口太多，这 7 个区域都不画入口；
创新港和雁塔其余区域的入口是按门弧或墙上缺口推出来的，没有现场核对。

## 字段

```jsonc
{
  "area": "west3B", "w": 1366, "h": 768,
  "socket": "all",                 // 全区插座：all 每张桌都有 / none 没有；不填 = 不知道（不画插座）
  "rooms":   [[x,y, x,y, ...]],    // 房间外轮廓，多边形
  "walls":   [[x,y, x,y, ...]],    // 室内隔墙，折线
  "windows": [[x1,y1, x2,y2]],     // 窗，贴在房间边上的线段
  "voids":   [[x,y, ...]],         // 中庭、天井等不可走区域
  "tables": [
    {"r": [cx, cy, w, h, 角度]},    // 矩形桌：中心、宽高、顺时针旋转角（度）
    {"p": [x,y, x,y, ...]},        // 异形桌（L 形台、V 形沙发座、十字桌）
    {"a": [cx, cy, 内径, 外径, 起始角, 扫过角]},  // 环形桌
    {"r": [...], "socket": "all"}  // 单张桌覆盖全区插座设置
  ],
  "objects": [                     // 只画背景：shelf / pillar / sofa / stairs / toilet / water / room
    {"k": "shelf", "r": [cx, cy, w, h, 0], "label": "书架"}
  ],
  "pois": [                        // 设施点，推荐座位按距离计算
    {"k": "entrance", "x": 1200, "y": 342, "dir": "right", "main": true},
    {"k": "toilet", "x": 165, "y": 355, "dir": "left", "off": true, "label": "卫生间 · 开水间"}
  ]
}
```

- `pois.k`：entrance / door / toilet / water / stairs / elevator。
- `dir` 是门的朝向；`off: true` 表示设施在本图之外，`x,y` 是箭头位置，`dir` 是它所在的方向。
- `main: true` 的入口在自动旋转 90° 后位于屏幕下方。
- 座位不标：所属桌子和椅背朝向由 App 按距离计算。坐标不必抠到像素级，见下文「规整」。

## 工具

```bash
# 木纹底图（兴庆）从底图提取 rooms / tables，其余人工字段保留
python tools/gen-library-plan.py extract <区域码> <底图.jpg> <lib_seats.json>
# 生成 library-plans.json 和 PlanMapsGenerated.kt（PLAN_MAP_AREAS）
python tools/gen-library-plan.py build
```

`lib_seats.json` 是全部区域的座位快照：登录座位系统后，在浏览器控制台逐个请求
`/qspace?lang=zh&floor=<楼层码>`、`/qseatuist?sp=<区域码>`（带 `X-Requested-With: XMLHttpRequest`）导出。

改完标注或画法后出图自查，结果写到 `feature/library/build/plan-preview/`：

```powershell
$env:LIB_SEATS_DUMP = '<lib_seats.json 路径>'
./gradlew :feature:library:jvmTest --tests '*PlanRenderPreviewJvmTest*' --tests '*LibraryPagePreviewJvmTest*'
```

前者每区输出全景、细看各一张，后者输出竖屏整页（浅色、深色、选中座位）。未设该变量时这两个测试跳过。

## 画法

- 规整（`PlanAlign`）：桌子摆正、同批斜桌角度统一、相近尺寸统一、轴向桌中心对齐成行列；
  桌边座位在桌子坐标系内排成等距直线，单人位对齐附近行列。单个座位最多移动 0.75 个座位边长，超出则保持原位。点选按规整后的位置计算。
- 分层：房间 → 窗、墙、书架等背景 → 桌子 → 座位。座号、设施图标、推荐气泡画在屏幕空间，不随缩放变化，始终正向。
- 缩放按座位的屏幕尺寸切换：小于 8dp 为全景，只画点，桌子按上座率从绿到红；18dp 以上为细看，显示座号、椅背、插座、收藏星标。全景下点击先放大到对应桌子。
- 屏幕方向与底图长边不一致时自动旋转 90°；地图角上可关闭旋转或切回学校原图。
