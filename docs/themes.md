# 主题

一套主题是一份 `theme.json`，加上它提到的图片。**只有数据，没有代码**：画什么、什么颜色归作者；画在哪、多大、怎么动归 App。内置的「小猫」也是这样一份包，走同一条路读进来。

读取和校验在 `shared/designsystem/.../ui/skin/ThemePackage.kt` 的 `readTheme`，改格式时这篇、代码和 `skills/dzhz-theme/` 一起改。

**现在能做到哪**：App 里只能选内置主题，还不能安装别人做的包，也不能从市场下载；写好的主题可以用下面的命令出图看效果。

## 最小的主题

只有前四项必须写。别的没写就用 App 原来的样子，半成品也能用。

```json
{
  "themeApi": 1,
  "id": "ocean",
  "name": "海",
  "colors": {
    "light": { "accent": "#2F7FB5", "background": "#EEF5F9" },
    "dark": { "accent": "#7CC1E6", "background": "#0F1820" }
  }
}
```

| 字段 | 说明 |
| --- | --- |
| `themeApi` | 格式版本，现在是 1。比 App 认识的新时整份拒绝，提示更新 App |
| `id` | 小写字母开头，可含数字、`.`、`_`，2–32 位 |
| `name` | 1–14 个字 |
| `colors` | 明暗各两个颜色：主色和页面底色。字色、卡片底色、描边都由 App 推出来，保证看得清 |

颜色一律写 `#RRGGBB`，要半透明写 `#AARRGGBB`。红色改不了：不及格、删除、出错用系统的红。

## 画图

图都写在 `art` 里，别处用名字引用。全用 SVG 路径画，各端一样清楚。

```json
"parts": {
  "wave": [{ "d": "M0 6Q5 0 10 6T20 6", "stroke": "#5FA8D3", "width": 1.6 }]
},
"art": {
  "shell": {
    "box": [0, 0, 100, 70],
    "shapes": [
      { "d": "M50 5C80 5 95 40 90 65H10C5 40 20 5 50 5Z", "fill": "#F6D7B8", "stroke": "#C99768", "width": 2 },
      { "use": "wave", "at": [20, 60], "scale": 1.5 }
    ]
  }
}
```

- `box` 是画布的左、上、右、下，相当于 SVG 的 `viewBox`。
- 一笔要么有 `d`，要么用 `use` 引用一组公用笔画。`at`（横、纵）和 `scale` 把它挪到位，`alpha` 是透明度。
- 公用笔画里不能再引用别的公用笔画。
- 一共最多 6000 笔、80 万个路径字符：首页一屏同时画二三十张卡，太多会卡。
- 不支持渐变填充、文字、滤镜。

## 能换的地方

### 首页头图 `hero`

| 字段 | 说明 |
| --- | --- |
| `sky` `skyDark` | 从上到下的渐变色，一到几个 |
| `image` `imageDark` | 铺满的图片，写了就不看渐变和图案。头图在手机上接近正方形，底部会淡进页面 |
| `lightText` | 图偏暗、要配白字时写 `true`，App 会再盖一层暗色罩；不写就用深色字，图要画得淡 |
| `subject` `subjectDark` | 站在大卡上沿的主体，不要就不写 |
| `subjectWidth` `subjectEnd` `sink` | 主体多宽、中线离大卡右边多远、埋进卡片多深，单位 dp |
| `pattern` `patternDark` | 平铺小图案：`art`、`size`、`gapX`、`gapY` |

### 整屏背景 `wallpaper`

`sky` `skyDark` `image` `imageDark` `pattern` `patternDark` 同上。用图片时 App 会盖上页面底色，盖到正文看得清为止，所以图上的细节会变淡。

不用图片时还可以加 `layers`，贴着屏幕上下沿画景。每层：

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `art` `height` | 必填 | 用哪张图、多高（dp，至少 4） |
| `at` | `floor` | `floor` 贴底往上长，`ground` 铺在地上，`top` 从顶上垂下来，`beside` 和主体并排（只在卡片里用，一张最多一件） |
| `repeat` | `true` | 横着接着铺满；`false` 只画一份，从宽度的 `x`（0–1）处开始 |
| `stack` | `false` | 往上一层层摞到顶 |
| `lift` | 0 | 离贴着的那条边多远 |
| `minSide` `minWidth` | 60、0 | 卡片太小就不画这层 |
| `night` | 不写 | `true` 只在深色画，`false` 只在浅色画 |

### 功能卡 `scenes`

键是功能的编号（`AppRoute.id`，如 `library`、`campus_card`），没画到的功能用细边白卡加图标。

- `figure` 画在正方形画布里，脚踩底边。卡片从 1×1 到 4×2 都用这一幅，字和画怎么让由 App 排。
- `back`、`ground` 是底色和地面色；`alert` 是出事时换上的一幅（余额不多了）；`layers` 是背景里的场所，同上表。
- `bleed` 写 `true` 表示画的右边和底边是切断的，贴着卡片边放。

### 其他

| 字段 | 说明 |
| --- | --- |
| `icons` | 功能图标，键同 `scenes`，另有底栏的 `HOME`、`PIDAI`、`PROFILE`。24×24 画布，`line` 描边、`solid` 填实，颜色由 App 染 |
| `tiles` | 首页图标的颜色，`light`、`dark` 各正好五个：教务、学习、生活、工具、娱乐 |
| `card` | `outline` 卡片描边粗细，`chipRadius` 小标签圆角 |
| `states` | 没有内容时的画面：`empty` 空、`error` 出错、`closed` 还没开放（没画用 `empty`）、`loading` 加载 |
| `states.loading` | `still` 不动的图，`spin` 来回滚的图，`center` 它在图里的中心，`spinWidth` 多宽，`travel` 滚多远 |
| `controls` | `perch` 站在底栏选中格和搜索框上沿的小东西，`progressTip` 走在进度条头上的，`switchOn` `switchOff` 开关滑块上的 |
| `pidai` | 主题自带哪个小岱，只能填内置的角色编号 |

### 几句话 `copy`

只能换闲话性质的，报错、考试、缴费这些要准确，不给换。

| 字段 | 字数 | 用在哪 |
| --- | --- | --- |
| `loading` | 20 | 没说明在加载什么的时候 |
| `freeDay` | 20 | 日程里没课的那天，标题下面 |
| `greeting` | 6 | 首页问好。键是时段：`lateNight` 0–3 点、`dawn` 4–6、`morning` 7–8、`forenoon` 9–10、`noon` 11–12、`siesta` 13、`afternoon` 14–17、`evening` 18–21、`night` 22–23 |
| `chatter` | 每句 14，最多 40 句 | 混进小岱平时冒的闲话 |

### 字体 `fonts`

`text`、`title`、`number`，写包里 ttf 或 otf 的路径。**位置先留着，App 还不会用它。**

## 图片

放在 `theme.json` 旁边，写相对路径。每张最大 3 MB，长边不超过 4096 像素，建议 WebP、长边 1600 左右。照片和插画要有权使用，注明来源。

## 看效果

```bash
./gradlew :desktop:renderHomePreview -Ptheme=themes/ocean
```

`-Ptheme` 指放着 `theme.json` 的文件夹。图出在 `desktop/build/home-preview/`，深浅各一套：首页、控件陈列页，画了功能卡的再加一张全部卡片。写错了会一次列出所有问题，每条都说明是哪一项。

## 改「小猫」

猫画在 `shared/designsystem/src/jvmTest/.../ui/skin/cat/`，是 Kotlin：猫头、爪子、尾巴是函数，拼起来方便。App 里带的是导出来的 `CatTheme.kt`，别手改。改完重新导出：

```bash
WRITE_THEMES=1 ./gradlew :shared:designsystem:jvmTest --tests '*CatThemeTest'
```

不导出就提交的话，`CatThemeTest` 会报错。
