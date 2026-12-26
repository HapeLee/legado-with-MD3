# 首页模块 (Homepage Modules) 配置规范

[[toc]]

源的 `homepageModules` 字段允许开发者声明该源在首页展示的内容模块。这些模块通过 JSON
数组进行定义，支持高度自定义的布局和数据来源。

## 1. 数据结构 (Data Structure)

`homepageModules` 是一个包含多个模块定义对象的 JSON 数组。

### 模块通用字段

| 字段               | 类型       | 必须 | 说明                                         |
|:-----------------|:---------|:---|:-------------------------------------------|
| **key**          | `String` | 是  | 模块唯一标识。建议使用 `[a-z0-9_]` 字符。用于保存用户的排序/显隐设置。 |
| **type**         | `Enum`   | 是  | 模块类型。定义了渲染方式和交互逻辑。                         |
| **title**        | `String` | 是  | 模块默认标题。用户可在本地自定义覆盖。                        |
| **kindTitle**    | `String` | 否  | 用于匹配源「发现」规则中的分类标题。匹配成功后自动继承其 URL 和规则。      |
| **url**          | `String` | 否  | 显式指定数据接口 URL。优先级高于 `kindTitle`。支持变量替换。     |
| **args**         | `String` | 否  | 附加参数。在 `buttonGroup` 类型中为 JSON 数组字符串；在 `customHtml` 类型中为完整的 HTML 模板文本。 |
| **layoutConfig** | `Object` | 否  | 布局配置对象，用于调整列数、行数、图标、卡片高度等。                 |

## 2. 模块类型 (Module Types)

### 列表与轮播类

| 类型        | 描述    | 特点                    |
|:----------|:------|:----------------------|
| `banner`  | 横滑轮播图 | 适合展示高权重的精品推荐，使用大图封面   |
| `ranking` | 排行榜列表 | 垂直列表展示，带排名序号          |
| `card`    | 推荐卡片  | 横向滑动的卡片流，同时显示封面、标题及简介 |

### 网格类

| 类型             | 描述    | 特点               |
|:---------------|:------|:-----------------|
| `grid`         | 标准网格  | 最常用的展示形式，支持自定义行列 |
| `gridRanking`  | 网格排行榜 | 多行多列的排行展示，横向翻页   |
| `infiniteGrid` | 无限网格  | 垂直滚动的网格流，无限加载    |
| `waterfall`    | 错位瀑布流 | 垂直错位排列的书架流，无限加载  |

### 功能类

| 类型            | 描述    | 特点                                         |
|:--------------|:------|:-------------------------------------------|
| `buttonGroup` | 快捷按钮组 | 渲染为一组圆形/图标按钮，支持自动填充宽度与自动分列。通常用于放置常用分类或功能入口 |
| `customHtml`  | 自定义 HTML 模板 | 用 WebView 渲染 `args` 中的单文件 HTML，不请求书源。推荐遵循 Reeden 分享模板契约 |

### 自定义 HTML 模块 (`customHtml`)

- 模板文本存在 `args` 中，必须是**单文件 HTML**：CSS/JS 全部内联，无 CDN、网络字体、外链图片。
- 推荐遵循 Reeden 分享模板契约：`<meta name="reeden-template-version/name/type/width">` +
  `window.ReedenShareTemplateMock` + `window.ReedenShareTemplate.render(payload)` +
  `data-reeden-capture=""` 截图根节点。
- 请在模块管理中手动添加 HTML 模板。书源同步会跳过 `customHtml` 声明。
- 「允许读取阅读数据」默认关闭，模板可以使用 `window.ReedenShareTemplateMock` 预览。信任模板时可以开启，首页会注入
  `window.__REEDEN_SHARE_PAYLOAD__` 并调用 `window.ReedenShareTemplate.render(payload)`。修改 HTML 后需重新授权。
- 注入的 payload 字段见下节；缓存封面会转成体积受限的缩略图 data URI，因此 WebView 禁用网络（`blockNetworkLoads`）也能显示真实书封。
- WebView 启用 JavaScript 但禁用网络加载（`blockNetworkLoads`），并阻止页面跳转与本地资源访问。
- 卡片高度默认按模板内容**自适应**：加载后每 150ms 测量一次内容底边，前 900ms 无条件采样，之后连续 3 次不变即判定收敛，最长采样 3 秒（范围 80–2000dp）。
  不使用持续观察器，避免高度上报与重组互相触发；`layoutConfig.height` 只作为加载前的初始高度（80–1200dp），加载后按实际内容高度覆盖。
  `layoutConfig.autoHeight: false` 可关闭自适应，固定使用 `height`。
- 对写死 420px/375px 宽度的 Reeden 海报，宿主会把根容器宽度收敛到视口，避免横向溢出被裁。
- WebView 以 `loadDataWithBaseURL(null, …)` 加载，origin 是 opaque 的，模板**不能使用** `localStorage`/`indexedDB`（会抛 `SecurityError`）；状态请在内存里维护。
- payload 与具体模块无关，首页内多个 HTML 模块共享同一份构建结果；下拉刷新时失效重建。封面缩略图只解码一次。
- 仓库内提供可直接粘贴的示例模板：`app/src/main/assets/homepage/html_template_sample.html`。
- 添加入口：首页右上角设置 → 首页模块管理 → 右上角的「+」（或列表底部的「添加自定义 HTML 模块」、
  分组详情页的同名按钮），无需书源；若尚无分组会自动创建名为「自定义 HTML」的本地分组。也可在书源
  模块浏览的「添加模块」弹窗中选择「自定义 HTML」。打开弹窗后点「载入示例模板」即可填入样例。

### 注入字段（Injected Payload）

`customHtml` 渲染时注入的 `window.__REEDEN_SHARE_PAYLOAD__` 由本地数据生成，常用字段：

注入的 payload 是**全类型字段超集**，一次生成所有 Reeden 模板类型需要的字段；模板只读取自己需要的部分，
无需依赖 `reeden-template-type` 是否匹配。所有字段均来自本地阅读记录、书架与书签。

| 字段组 | 关键字段 | 对应模板类型 |
|:--|:--|:--|
| `profile` / `generatedAt` / `appearance` | `name`、`bio`、`colorTheme`、`showCover`、`hideComment` | 通用 |
| `bookList` / `books` / `cards` / `gallery` / `list` / `book` | `items[].title/author/cover/description/tags/readStatusText/readProgressPercentText` | `bookList` |
| `cover` | `title`、`author`、`cover` | `cover` |
| `myReading` | `totalCount/finishedCount/displayCount/goalBooks/books` | `myReading` |
| `statistics` | `totalMinutes/totalWords/totalDays/noteCount/wordsPerMinute/monthlyRecords[].readMinutes` | `statistics` |
| `goal` | `todayWords/todayMinutes/goalWords/goalMinutes/goalBooks/yearlyBooks/yearlyMinutes/motto` | `dailyGoal`、`yearlyGoal` |
| `review` | `content/createdAt/author/rating` | `review` |
| `note` | `description/commentSegments/sectionName/createAt` | `note` |
| `theme` / `screens` | `colors.*`、`screens[].page/label/darkMode` | `themePreview` |
| `characterChat` / `relationGraph` | `messages`、`nodes/relations` | `characterChat`、`characterRelation` |
| `params` | `layout/theme/angle/depth/pitch/showCaptions/showControls/autoplay/subtitle/title/motto` | 3D 画廊系列 |

`items[].cover` 是本地封面的 `data:` URI（无封面时字段值为 `null`）；私密书籍不注入。
`statistics.monthlyRecords` 按阅读记录月份聚合；`note` 取最近一条**公开书籍**的书签正文；`goal` 的今日数据来自当天阅读记录。
`goal.goalWords`（10000）与 `goal.goalBooks`（20）目前没有对应的用户设置，是占位默认值；`review.rating` 无数据时为 `null`。

## 3. 布局配置 (LayoutConfig)

通过 `layoutConfig` 对象，可以精细化控制模块的表现。

| 属性        | 类型       | 适用类型                                | 默认值 | 说明                                      |
|:----------|:---------|:------------------------------------|:----|:----------------------------------------|
| `columns` | `Int`    | `grid`, `waterfall`, `infiniteGrid` | 3   | 每行显示的列数                                 |
| `icon`    | `String` | `buttonGroup`                       | -   | 按钮组的默认统一图标 URL                          |
| `icons`   | `Object` | `buttonGroup`                       | -   | 图标映射表。例：`{"排行": "http://path/to/icon"}` |
| `height`  | `Int`    | `customHtml`                        | 320 | 初始高度（dp，80–1200）；加载后按内容自适应覆盖        |
| `autoHeight` | `Boolean` | `customHtml`                     | true | 关闭后固定使用 `height`，不再按内容测量              |

## 4. 数据绑定逻辑 (Data Binding)

1. **自动匹配**：如果提供了 `kindTitle`，系统会遍历源 `exploreKinds()` 返回的列表。如果某个分类的
   `title` 与之完全一致，该模块将自动使用该分类的 `url`。
2. **静态指定**：如果提供了 `url`，系统将直接请求该 URL。
3. **降级逻辑**：若 `kindTitle` 未匹配且无 `url`，模块将回退至源的主 `exploreUrl`。

## 5. 完整 JSON 示例

```json
[
  {
    "key": "top_banner",
    "type": "banner",
    "title": "精品强推",
    "kindTitle": "首页推荐"
  },
  {
    "key": "quick_nav",
    "type": "buttonGroup",
    "title": "分类导航",
    "args": "[\"武侠\", \"仙侠\", \"都市\", \"历史\"]",
    "layoutConfig": {
      "icon": "https://example.com/icons/default.png",
      "icons": {
        "武侠": "https://example.com/icons/wuxia.png"
      }
    }
  },
  {
    "key": "hot_rank",
    "type": "ranking",
    "title": "热门榜单",
    "kindTitle": "排行榜",
    "layoutConfig": {
      "rows": 5
    }
  },
  {
    "key": "explore_waterfall",
    "type": "waterfall",
    "title": "发现更多",
    "kindTitle": "全部",
    "layoutConfig": {
      "columns": 2
    }
  }
]
```
