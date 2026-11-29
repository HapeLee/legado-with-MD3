# 基础阅读功能审查与整改计划

- 日期：2026-11-04
- 基线：versionCode 50042（已含「章节加载 A/B/C」三项改动）
- 范围：书架、阅读、上下章加载、目录、书签/笔记、阅读进度、段评、换源、搜索、朗读、离线缓存、本地书、书籍详情
- 性质：只做审查与计划，本轮不改代码

---

## 1. 结论摘要

1. **正常路径是完整的**：有可用书源、网络正常、目录稳定时，书架 → 搜索 → 加架 → 阅读 → 换源 → 段评 → 朗读全链路可用，功能密度高于同类。
2. **缺陷集中在"变更态"和"失败态"**：目录变了、源挂了、内容空了、搜索无结果时，App 大量使用"静默"处理——不提示、不重试、不解释。
3. **最危险的不是体验，是数据**：目录替换非事务，进程在写入中途被杀会清空整本书的章节表。
4. **第二危险的是"位置"**：目录更新按序号漂移、换源章内位置原样搬运，用户会"被传送到别处"且无法察觉。
5. 共 **4 个 P0 / 14 个 P1 / 6 个 P2**，建议分三批交付，累计约 **16.9 人日**（不含回归）。

**排序理由**：F03（加载无超时）用户感知最强，但 50042 的 8s 卡片已经给了兜底；F01/F02 一旦发生是**不可逆**的（章节表消失、进度错位且用户无法察觉），所以排在前面。体验类问题（F05-F17、F24）放第二批，是因为它们多数依赖状态机/超时语义先落地；F24 例外，无依赖，可随时先发。

### 分批结论

| 批次 | 主题 | 内容 | 预估 | 建议 |
|---|---|---|---|---|
| 批次 1 | 不丢数据、不丢位置、加载有界 | F01-F04 | 5.0 人日 | 单独发一个版本，优先 |
| 批次 2 | 失败态可操作、状态可见、排版跟手 | F05-F17、F24 | 8.4 人日 | 一到两个版本 |
| 批次 3 | 打磨与清理 | F18-F23 | 3.5 人日 | 随版本带走 |

> 工时为纯开发估算，未含回归与联调；建议按 +30% 预留。

### 1.1 本轮补审的功能面（除首轮六大块外）

| 功能 | 结论 | 说明 |
|---|---|---|
| 目录页 | 基本健康 | 分卷、当前章定位、逐章下载态与重试都有；未发现硬缺陷 |
| 书签/笔记 | 机制完善 | 有源指纹+标题校验与文本锚点重定位，跳错会拦；缺"自动尝试定位"（F17） |
| 阅读记录 | 有准确性缺陷 | 空闲时长计入阅读时长（F13） |
| 朗读 | 有可用性缺口 | 切章取正文无超时、失败无提示（F03/F14） |
| 离线缓存 | 入口体验差 | 下载面板是裸数字输入（F15），管理页本身完整 |
| 本地书 | 未发现硬缺陷 | TXT 编码/目录规则切换、EPUB/MOBI/UMD/PDF 解析齐全；大文件导入未深测 |
| 书内搜索 | 未发现硬缺陷 | 正则、替换、历史齐全 |
| 书籍详情 | 小体验项 | 阅读按钮不显示进度（F16） |
| 图片阅读 | 小体验项 | 失败只有占位图、不能点重试（F18） |
| 段评 | 体验缺口 | 白板、无超时、无重试（F08） |
| 自动阅读/翻页/护眼 | 未发现硬缺陷 | 配置项齐全，本轮不列问题 |

---

## 2. 问题台账

| ID | 级别 | 模块 | 问题 | 证据（文件:行） |
|---|---|---|---|---|
| F01 | P0 | 目录 | 目录替换 delete→insert 非事务，中途失败书变 0 章 | RefreshTocUseCase.kt:57-58；ReadBookLoadDelegate.kt:286-287 |
| F02 | P0 | 进度 | 目录更新后按序号漂移，在线书不做标题重定位 | ReadBook.kt:2002-2028；BookExtensions.kt:550-567 |
| F03 | P0 | 加载 | 预取/朗读取正文无超时；预取失败只打日志且占住 loading 标记 | ReadBook.kt:1399/1645；CacheBookModel.kt:767-781；ReadAloudBookSession.kt:130-133 |
| F04 | P0 | 换源 | 换源只映射章号，章内 offset 原样搬，可能错段/越界 | BookMigration.kt:29-36；111 |
| F05 | P1 | 阅读 | 章节加载失败后无就地重试，8s 卡片反而消失 | ReadBookRouteScreen.kt:879；CacheBookModel.kt 失败分支 |
| F06 | P1 | 书架 | 更新失败不可见（updateError 只写不读） | RefreshTocUseCase 失败分支；书架无 isUpError 引用 |
| F07 | P1 | 空态 | 书架空态无按钮；搜索空态文案无引导 | BookshelfScreen.kt:1692；strings search_empty |
| F08 | P1 | 段评 | 无加载态、无超时、无重试，源慢就是白板 | ParagraphReviewSheet.kt:254-275 |
| F09 | P1 | 阅读 | 首/末章按钮常驻可点，点了静默无反应 | ReadBookMenuBarBottom.kt:171/200；ReadBook.kt:1150 |
| F10 | P1 | 性能 | 每翻一页触发一次预下载（取消+10 次查库） | ReadBook.kt:1083-1087；1962-1993 |
| F11 | P1 | 搜索 | 失败书源被吞，用户不知"没有"还是"源挂了" | SearchBooksUseCase.kt:39-54 |
| F12 | P1 | 书架 | 搜索只搜当前分组，界面不说明范围 | BookshelfViewModel.kt:902-919 |
| F13 | P1 | 记录 | 阅读时长无空闲钳制，挂机时长全部计入 | ReadBook.kt:921-949；984-996 |
| F14 | P1 | 朗读 | 切章取正文失败只 pause，无原因无重试 | BaseReadAloudService.kt:598-602 |
| F15 | P1 | 缓存 | 离线下载只有两个纯数字输入框，无章名/预设/校验 | DownloadSheet.kt:25-70 |
| F16 | P1 | 详情 | 阅读按钮永远"阅读"，不显示进度 | BookInfoScreen.kt:342-349 |
| F17 | P1 | 书签 | 书签位置校验不通过只能"仍跳转"，无定位尝试 | ReadBookmarkNavigateDelegate.kt:56-66 |
| F18 | P2 | 图片 | 图片失败只有错误图，无点击重试 | ImageProvider.kt:239-250 |
| F19 | P2 | 代码 | ReaderElement.Review/Action 死类型 + "Button Pressed!" 占位 Toast；BookChapterReview 实体无人使用 | ReadBookController.kt:617-618；BookChapterReview.kt |
| F20 | P2 | 书架 | 刷新上限取"当前排序前 N 本"，不是最久未更新 | BookshelfViewModel.kt:1114-1117 |
| F21 | P2 | 加载 | preDownload 上界多算一章，末章会白触发 upToc | ReadBook.kt:1975 |
| F22 | P2 | 搜索 | 结果按首个来源分组，无"推荐源"概念，多源合并后仍要用户自己选 | SearchScreen 结果分组 |
| F23 | P2 | 阅读 | 没有"继续阅读"入口（书架/详情页均可；`continue_read` 字符串已存在但无人使用） | — |
| F24 | P1 | 流畅 | 字号/行距/段距/字间距/缩进滑块拖动中逐帧写配置，每帧触发整章重排 + 全书页数重估（追加项，归入批次 2） | GlobalThemePage.kt:114-123；TypographyTabs.kt:357-407；ReadBookContract.kt:1458-1472 |

---

## 3. 批次 1：不丢数据、不丢位置、加载有界（P0）

**顺序与依赖**：F02 与 F04 共用标题匹配 → 先落 `ChapterProgressRelocator`（F02），F04 复用它；F03 产出 `ChapterLoadResult`，F05 的失败态设计依赖它，所以 F03 先于 F05；F01 独立，可随时先做。

```text
F01（独立）                
F02 ──> F04
F03 ──> F05（批次 2）
F24（独立，无依赖，可先发）
```

### F01 目录替换事务化

**现象**：刷新目录时如果进程被杀、或插入抛错，`bookChapterDao` 里这本书的章节被删干净但没插回去。打开书 → "章节不存在"，只能手动再刷一次；如果源已经失效，这本书等于废了。

**根因**：`deleteChaptersByBook` 与 `insertChapters` 是两次独立写，中间有 await 间隙。仓库里已有事务版本 `replaceChaptersAndUpdateBook`（BookRepository.kt:223-235），但只被本地书使用。

**方案**：
1. 在 `BookRepository` 增加统一入口：

```kotlin
suspend fun replaceChapters(
    book: Book,
    chapters: List<BookChapter>,
    oldBookUrl: String = book.bookUrl,
    writeBook: Boolean,
)
```
内部 `appDb.runInTransaction { del(oldBookUrl); if (oldBookUrl != book.bookUrl) del(book.bookUrl); insert(*chapters); if (writeBook) bookDao.update(book) }`。

2. `RefreshTocUseCase` 改为：先算好 `book` 与 `toc`，最后一次事务写入（把当前的 `book.sync/update` 合并进去，去掉事务外的 `update`）。
3. `ReadBookLoadDelegate.loadChapterListAwait` 的在线分支同样切换（保留 `replace(oldBook, book)` 的 URL 变更语义）。
4. 事务外只保留 `ReadBook.onChapterListUpdated(book)` 与 `onSuccess` 回调。

**边界**：
- 5000+ 章的 insert 在单事务里约 100-300ms，仍在 IO 线程，可接受；若担心长事务，可改为"先插入到临时表再原子替换"，但复杂度不值得，先做单事务。
- `oldBookUrl != book.bookUrl` 时两个 URL 都要删，注意顺序。
- 事务里不要做网络/IO 之外的挂起调用（Room 事务不能跨线程切换）。

**验收**：
- 刷新 3000 章的书，`am force-stop` 打断 10 次，重开章节数不是 0。
- 单元测试：事务内抛异常 → 章节数保持旧值。

**工作量**：0.5 人日。**风险**：低。

---

### F02 目录变更后的进度重定位

**现象**：源插入分卷/重排/补更早期章节后，`durChapterIndex` 不变但指向了另一章。用户"读到一半被传送到别处"，且没有任何提示。

**根因**：`ReadBook.onChapterListUpdated` 只对本地 TXT 做文件偏移重映射；在线书只做越界钳制。`Book.sync` 只从 DB 取回进度，不参与重映射。已有的 `VerifyBookmarkTargetUseCase` / `RelocateMarkingTargetUseCase` 说明这套能力在书签侧已经写过，只是没用到进度上。

**方案**：
1. 新增 `ChapterProgressRelocator`（domain/usecase）：

```kotlin
data class RelocateResult(val index: Int, val confidence: Confidence)
enum class Confidence { Exact, Fuzzy, Fallback }

fun relocate(
    oldIndex: Int,
    oldTitle: String,
    chapters: List<BookChapter>,   // 新目录，按 index 升序
): RelocateResult
```
匹配顺序：
- 规范化标题完全相同（去空白、去「第N卷/章」前缀差异、全半角、常见标点）→ Exact，取与 oldIndex 距离最近的一条；
- 相似度 ≥ 0.86（Levenshtein 归一化）→ Fuzzy，取分数最高且距离最近；
- 都不中 → Fallback = `oldIndex.coerceIn(0, lastIndex)`，并标记"低置信"，UI 不弹窗但在日志留痕。

2. 接入点：
- `ReadBook.onChapterListUpdated`：在 `book = newBook` 之后、`clearTextChapter()` 之前重定位，并把新的 `durChapterTitle` 写回 `newBook`。
- `RefreshTocUseCase`：如果这本书正是当前阅读书，复用同一重定位；不是当前书则不动（下次打开时 `ReadBook` 初始化会用保存的 title 再校一次，可选增强）。

3. 换源（F04）复用同一个 relocator，避免两套标题匹配。

**边界**：
- 同名章节（"第1章"重复）→ 距离最近优先；
- 标题带书名/作者前缀的源 → 规范化时去掉；
- 目录整体倒序的源 → 先按 index 排序再匹配；
- 低置信时不改 index，避免"越修越错"。

**验收**：
- 单测：前插 3 章、中插 1 卷、整表重命名、倒序 4 组用例。
- 场景：阅读第 100 章时源新增 5 章正文在前 → 刷新后仍停在同一标题。

**工作量**：1.5 人日。**风险**：中（匹配置信度需要样本调）。

---

### F03 正文加载统一超时与失败语义

**现象**：
- 从书架点开书（`prefetchForOpen`）时正文请求没有超时，失败后只写日志、不设 msg、不重试，阅读页永远停在占位页；
- 朗读切下一章取正文同样没有超时，失败只 `pauseReadAloud()`，用户不知道发生了什么；
- 已有的 30s 超时只覆盖 `CacheBookModel.download()` 这一条路径。

**根因**：正文获取有 3 条独立路径（`download()`、`downloadAwait()`、`ReadAloudBookSession.prepareChapter`），各自实现，超时/失败处理不一致。

**方案**：
1. 在 `CacheBookModel` 内集中定义加载语义：

```kotlin
sealed interface ChapterLoadResult {
    data class Success(val content: String) : ChapterLoadResult
    data object Timeout : ChapterLoadResult
    data class Error(val cause: Throwable) : ChapterLoadResult
}

suspend fun loadForRead(chapter: BookChapter, timeoutMs: Long = 30_000): ChapterLoadResult
suspend fun loadForPrefetch(chapter: BookChapter, timeoutMs: Long = 60_000): ChapterLoadResult
```
内部用 `withTimeoutOrNull` 包住 `repository.downloadContentAwait`，并统一 `ReadBook.downloadFailChapters` 计数。

2. `ReadBook.downloadAwait`、`ReadAloudBookSession.prepareChapter` 改走 `loadForRead`；预取走 `loadForPrefetch`。
3. **预取失败必须释放状态**：`loadContentAwait` 的 catch 里除了 `removeLoading`，还要 `upMsg(失败原因)` 或发布"可重试"状态（与 F05 的状态机合并，见下）。
4. 朗读侧：`prepareChapter` 返回 `ChapterLoadResult`，`newReadAloud` 在 Timeout/Error 时 `pauseReadAloud()` + snackbar「本章加载超时，已暂停朗读」+ 动作「重试」。

**边界**：
- 用户切章后旧请求返回 → 仍按 `durChapterIndex ± 1` 丢弃，不要因为超时改造破坏这条守卫；
- 预取的 60s 不应阻塞阅读页自己的 30s 请求（预取失败要主动让位）；
- 朗读的"重试"要复用 `switchChapter` 的 generation 机制，避免双重播放。

**验收**：
- `adb emu network delay 40000` 下：打开书 30s 内出错误页并可重试；朗读跨章 30s 内给出提示而不是静音。
- 正常网络下无行为变化（回归）。

**工作量**：2 人日。**风险**：中高（触及阅读/朗读两条主链路，需要回归）。

---

### F04 换源后的章内位置迁移

**现象**：换源后章号对了，但落在别的段落；如果旧位置大于新章长度，直接落到章末。用户体感"进度对了但内容不对"。

**根因**：`BookMigration.migrateInto` 只做 `target.durChapterPos = durChapterPos`，没有长度换算/钳制。

**方案**：
1. 迁移时取旧章长度（优先 `oldChapter.charCount`/缓存正文长度，取不到则用 `wordCount` 估算），新章长度同法；按比例映射：

```kotlin
val ratio = (oldPos.toFloat() / oldLen).coerceIn(0f, 1f)
target.durChapterPos = (ratio * newLen).toInt().coerceIn(0, (newLen - 1).coerceAtLeast(0))
```
2. 长度未知时保留原值，但在 `Book` 上不新增字段，改为在 `ReadBook` 首次定位时钳制（`durChapterPos.coerceIn(0, content.lastIndex)`）并回写，避免脏值长期存在。
3. 与 F02 共用 `ChapterProgressRelocator` 的章号映射。

**边界**：
- 新章长度为 0（空章）→ pos=0；
- 分卷章（volume）→ 直接 0；
- 迁移选项里 `migrateReadingProgress=false` 时不参与。

**验收**：
- 单测：oldPos 800/4000 → newLen 4200 → 840±1；oldPos 9999/4000 → 章末。
- 真机：换源后停留在同一段落的概率显著提升（人工抽 10 本）。

**工作量**：1 人日。**风险**：低。

---

## 4. 批次 2：失败态可操作、状态可见、排版跟手（P1）

### F05 章节状态机与就地重试

**目标**：把"加载中 / 慢 / 失败 / 空内容"收敛成一个状态，页面就地给动作，替代当前"失败文案当正文"的做法。

**方案**：
1. `ReadBook` 增加：

```kotlin
enum class ChapterLoadState { Idle, Loading, Slow, Failed, Empty }
val chapterLoadState: StateFlow<ChapterLoadState>
```
由 `loadContent`/`contentLoadFinish`/超时分支驱动；`Failed` 时保留失败原因。

2. `ReadBookUiState` 投影该状态（替代现在只看 `chapterContentReady` 的布尔）。
3. 阅读页：
   - `Loading/Slow`：沿用 50042 的底部胶囊（正在加载第 N 章 + 重试/换源）；
   - `Failed/Empty`：占位页中央显示原因 + 两个按钮（重试 / 换源），不再是"正文里写一行错误"；
   - 失败不再写入正文缓存，避免下次打开直接显示错误文本。
4. `CacheBookModel` 失败时不再 `downloadFinish(errorText)`，改为回调状态。

**边界**：
- 失败页要能被"下一章/目录跳章"绕过（不阻塞），与 50042 的跨章闸门区分：闸门只挡"正文未就绪"，失败态视为已就绪可放行；
- 朗读开启时不弹胶囊，避免遮挡。

**验收**：弱网/黑洞 IP/空内容三种失败各自有明确文案与可用按钮；错误文本不再进正文缓存。

**工作量**：1 人日。**风险**：中（与 50042 的 A 卡片逻辑合并，需要清理旧分支）。

---

### F06 书架"更新失败"可见

**方案**：
1. `BookShelfItem`/`BookItem` 读取 `book.isUpError`，在封面角标或标题行加一个红色小点，无障碍描述"更新失败"。
2. 长按菜单增加「重新更新」「查看原因」（原因取 `AppLog` 最近一条该书的更新错误）。
3. 批量刷新结束后，如果有失败，snackbar 汇总「3 本更新失败」，点击跳到筛选后的列表。

**边界**：失败标记在下次刷新成功时清除（`removeType(updateError)` 已有）。

**工作量**：0.5 人日。

---

### F07 空态闭环

**方案**：
1. 书架空态：`EmptyMessage(buttonText = "去搜索", onButtonClick = 全局搜索)`；第二入口「导入书源」跳书源管理。
2. 搜索空态：文案改为「没搜到「xxx」」+ 副文案「试试放宽搜索范围或换关键词」+ 按钮「搜索全部书源」（当前 scope 非全部时）。
3. 书架搜索无结果：提示「当前分组没有，搜索全部」并提供一键切换。

**工作量**：0.5 人日。

---

### F08 段评加载态与超时

**方案**：
1. 打开面板即显示骨架（3 行灰条），不是空白。
2. `loadReviewPage` 加 `withTimeoutOrNull(12s)`；超时/失败显示「段评加载失败」+「重试」按钮。
3. 重试只重跑当前 URL，复用 `ReviewWebViewCache` 的 key，避免重复建 WebView。
4. 缓存上次失败的 URL→原因，5 分钟内再次点开直接显示错误+重试，不重复请求。

**工作量**：0.5 人日。

---

### F09 首末章按钮状态

**方案**：底栏上一章/下一章按钮加 `enabled = durChapterIndex > 0` / `< chapterSize - 1`；点击禁用态时给 snackbar「已经是第一章/最后一章」。菜单里的「下一章」项同样处理。

**工作量**：0.3 人日。

---

### F10 预下载节流

**方案**：
1. `onComposeManualPageCommitted` 不再直接调 `preDownload()`，改为 `requestPreDownload()`：记录 `lastPreDownloadChapterIndex`，只有 `durChapterIndex` 变化或距上次 ≥ 30s 才真正执行。
2. `preDownload` 内把逐章 `getChapter` 换成一次 `getChapterList(bookUrl, start, end)` 范围查询，命中缓存集合后只对缺失章节发请求。
3. 滚动模式下合并 300ms 内的多次提交。

**验收**：连续翻 50 页，DB 查询次数从 ~500 降到 ≤ 20；翻页帧率无回退。

**工作量**：0.5 人日。

---

### F11 搜索失败源汇总

**方案**：
1. `SearchRunEvent.Progress/Finished` 增加 `failedSources: Int` 与 `failedSourceNames: List<String>`（限前 20）。
2. 结果页 footer 显示「12 个书源失败，查看」；点开一个 sheet 列出源名+错误摘要，提供「禁用该源」「重试该源」。
3. 全失败且 0 结果时，空态直接给「书源全部失败，去检查书源」按钮。

**工作量**：1 人日。

---

### F12 书架搜索范围

**方案**：搜索态标题副标题显示「在『分组名』内搜索」；搜索无结果时提供「搜索全部」。若产品上更希望"搜索即全局"，则改为默认全量+分组内二次过滤，二者择一，建议前者（改动小、心智清晰）。

**工作量**：0.5 人日。

---

### F13 阅读时长空闲钳制

**方案**：`upReadTime` 里 `endTime` 与上次 `readStartTime` 的差值超过 `MAX_IDLE_GAP`（建议 3 分钟）时，按 `lastActivity + MAX_IDLE_GAP` 记账，剩余部分丢弃；`commitSessionInternal` 再加一次上限保护（单 session ≤ 2 小时）。息屏/退到后台时立即 `commitReadSession()`（已有 pause 钩子，确认覆盖息屏）。

**验收**：挂机 40 分钟后翻一页，阅读记录只 +3 分钟。

**工作量**：0.5 人日。

---

### F14 朗读失败提示

**方案**：`prepareReadAloudJob.onError` 与 `prepareChapter` 的超时分支统一走 `notifyReadAloudFailure(reason)`：暂停 + snackbar「朗读已暂停：本章加载失败」+ 动作「重试本章」。通知栏同步更新状态，避免用户以为只是没声音。

**工作量**：0.5 人日。

---

### F15 离线缓存面板重做

**方案**：
1. 章节区间选择器：起止章显示「第 N 章 · 标题」，支持「从当前章」「到最新章」两个预设。
2. 输入非法时按钮禁用并给出原因，不再静默失败。
3. 底部显示「已缓存 X/Y 章」与「查看下载队列」（跳缓存管理页）。
4. 缓存管理页已有进度，不动。

**工作量**：1 人日。

---

### F16 详情页阅读按钮显示进度

**方案**：FAB 文案改为「继续阅读 · 第 N/M 章」（未读过则「开始阅读」）；副标题显示上次阅读时间。页面内已有「读到第 N 章 / 已读完」行（BookInfoScreen.kt:1597-1625），数据现成（`book.durChapterIndex`/`totalChapterNum`/`durChapterTime`），只改 CTA 文案与状态。

**工作量**：0.3 人日。

---

### F17 书签"尝试定位"

**方案**：书签校验不通过时，除「仍跳转」外增加「尝试定位」：用 `bookmark.bookText` 在目标章（按标题匹配到的章）正文里做子串/相似匹配，命中则跳转到匹配位置；失败再提示。复用 `RelocateMarkingTargetUseCase` 的候选内容加载方式，只对已缓存章节生效。

**工作量**：1 人日。

### F24 排版滑块逐帧重排（追加项，可独立于批次先发）

**现象**：拖动字号滑块时画面"一顿一顿"，长章尤其明显；松手后还要再等一次重排。行距/段距/字间距/缩进同理。

**根因**：
- `GlobalThemePage.kt:114-123` 的字号滑块、`TypographyTabs.kt:357-407` 的缩进/字间距/行距/段距滑块，全部在 `onValueChange` 里直接 `UpdateConfig`；
- 这些配置的 `actions = {UpdateChapterStyle, ReloadContent}`（`ReadBookContract.kt:1458-1472`），`ReloadContent` 命中 `invalidatesDirectReaderPages()`（`ReadBookController.kt:3323-3331`），控制器于是每帧 `rebuildDirectReaderPages()`：取消排版任务、清空页表、整章重排，并 `requestWholeBookPageEstimate()` 重估全书页数；
- 从 18 拖到 30 约 12 帧 = 12 次整章重排。

**方案**：
1. 拖动期间只更新本地预览值（`mutableFloatStateOf`），不发 intent；
2. `onValueChangeFinished` 时一次性 `UpdateConfig`；
3. `TinySliderSettingItem` 已内建该回调，注释也写明"拖动中每帧写设置会与内部 `LaunchedEffect(value)` 打架"（`TinySettingItems.kt:287-308`），进度条/亮度滑块已在用，照抄即可；
4. 字号滑块目前直接读 `styleConfig.textSize`，需要补一个本地预览值，松手后由 flow 回写。

**边界**：
- 拖动中配置被其他入口改掉时，松手以本地值为准；
- 步进按钮（+/-）必须走同一条落库路径，不能只改滑动；
- 不改变任何重排结果，只改变触发时机。

**验收**：
- 拖动一次字号（10 个刻度）只发生 1 次整章重排（`rebuildDirectReaderPages` 计数前后对比）；
- 拖动过程无跳帧（`gfxinfo`），松手后 300ms 内完成重排。

**工作量**：0.3 人日。**风险**：低（纯触发时机调整）。

### 4.1 改动文件矩阵（批次 1-2）

| 文件 | 涉及项 | 动作 |
|---|---|---|
| `data/repository/BookRepository.kt` | F01 | 新增事务版替换入口 |
| `domain/usecase/RefreshTocUseCase.kt` | F01/F02 | 改走事务；成功回调前重定位 |
| `ui/book/read/ReadBookLoadDelegate.kt` | F01 | 在线目录加载改走事务 |
| `domain/usecase/ChapterProgressRelocator.kt`（新增） | F02/F04/F17 | 标题规范化 + 相似度匹配 |
| `model/ReadBook.kt` | F02/F03/F05/F09/F10/F13/F21 | 状态机、超时语义、节流、时长钳制 |
| `model/CacheBookModel.kt` | F03/F05 | `ChapterLoadResult`、失败不再写正文 |
| `service/readaloud/ReadAloudBookSession.kt` | F03 | 走统一加载器 |
| `service/BaseReadAloudService.kt` | F14 | 失败提示与重试动作 |
| `domain/usecase/BookMigration.kt` | F04 | 章内位置按比例映射 |
| `ui/book/read/ReadBookContract.kt` | F05/F09 | UiState 状态字段、按钮可用性 |
| `ui/book/read/ReadBookRouteScreen.kt` | F05 | 失败态 UI |
| `ui/book/read/ReaderChapterLoadHint.kt` | F05 | 扩展 failed 态 |
| `ui/book/read/ReadBookController.kt` | F19 | 删占位分支 |
| `ui/main/bookshelf/BookshelfViewModel.kt` | F07/F12/F20 | 空态动作、搜索范围、刷新排序 |
| `ui/main/bookshelf/BookshelfScreen.kt` | F07 | 空态按钮 |
| `ui/main/bookshelf/BookItem.kt` | F06 | 失败角标 |
| `ui/book/search/*` + `domain/usecase/SearchBooksUseCase.kt` | F11/F22 | 失败源汇总、推荐源 |
| `ui/book/read/sheet/ParagraphReviewSheet.kt` | F08 | 骨架/超时/重试 |
| `ui/book/read/sheet/GlobalThemePage.kt` | F24 | 字号滑块改为松手落库 |
| `ui/book/read/sheet/TypographyTabs.kt` | F24 | 缩进/字间距/行距/段距同上 |
| `ui/book/read/sheet/DownloadSheet.kt` | F15 | 章节选择器重做 |
| `ui/book/info/BookInfoScreen.kt` | F16 | 按钮显示进度 |
| `ui/book/read/ReadBookmarkNavigateDelegate.kt` | F17 | 尝试定位 |
| `model/ImageProvider.kt` | F18 | 错误图点击重试 |
| `data/entities/BookChapterReview.kt` | F19 | 删除 |
| `res/values*/strings.xml` | 全部 | 新增/修改文案（4 个 locale） |

---

## 5. 批次 3：打磨与清理（P2）

| ID | 内容 | 方案 | 工作量 |
|---|---|---|---|
| F18 | 图片失败无重试 | 点击错误图时清掉该 path 的 LRU 缓存并重新 `getImage`，同时给一个短 toast「正在重新加载」 | 0.5 |
| F19 | 死代码 | 删除 `ReaderElement.Review/Action` 与 `Button Pressed!` 分支；删除 `BookChapterReview`（已确认未注册进 `AppDatabase`，删除无 schema 影响） | 0.3 |
| F20 | 刷新上限语义 | `refreshBooks` 按 `lastCheckTime` 升序取前 N，而不是按书架排序取前 N | 0.5 |
| F21 | preDownload 越界 | 上界改 `chapterSize - 1`，越界才触发 `upToc` | 0.1 |
| F22 | 搜索推荐源 | 用已有的内容质检结果给每个源打分，结果卡展示「推荐源」，加架时默认用它 | 1.5 |
| F23 | 继续阅读入口 | 书架顶部一张「继续阅读」卡片（最近一本 + 进度 + 直达） | 0.6 |

---

## 6. 数据与接口影响

- **不新增数据库字段、不做 schema 迁移**（F06 用现有 `BookType.updateError` + AppLog；F04 只改写入值；F02 只改内存 index）。
- 唯一可能触及 schema 的是 F19 删除 `BookChapterReview`——已确认它没有被 `AppDatabase` 注册，属于纯死类，删除不触发迁移。
- `ReadBook` 对外新增 `chapterLoadState` 流与 `ChapterLoadResult`，属于新增 API，不破坏现有调用方。

---

## 7. 测试计划

### 7.1 单元测试

| 对象 | 用例 |
|---|---|
| `ChapterProgressRelocator` | 前插/中插/重命名/倒序/重名/空目录 |
| `replaceChapters` 事务 | 插入抛错后旧章节仍在 |
| `loadForRead/loadForPrefetch` | 超时、正常、取消、章节不存在的返回类型 |
| 时长钳制 | 空闲 40 分钟只记 3 分钟；单 session 上限 |
| 搜索事件 | 失败源计数与名字去重 |
| 排版滑块 | 拖动 10 刻度只落库 1 次、只重排 1 次 |

### 7.2 设备场景

1. **弱网**：`adb emu network delay 20000/40000` 分别验证打开书、翻章、朗读跨章、段评。
2. **黑洞源**：把书源 URL 指向不可达 IP，验证 30s 内出错误页且可重试/换源。
3. **超大目录**：5000 章的书刷新、跳章、搜索目录。
4. **进程杀死**：刷新目录中 `am force-stop`，重开验证章节完整。
5. **目录变更**：手工改数据库或换源制造"前插 3 章"，验证进度不漂。
6. **换源**：10 本不同源的书，记录换源前后章节/段落是否一致。
7. **滚动模式**：跨章占位、预下载节流、边界提示。
8. **本地书**：TXT 编码切换、目录规则切换、EPUB 图片。
9. **朗读**：TTS 跨章、暂停恢复、通知栏状态。
10. **无障碍**：禁用态按钮的朗读描述、空态按钮可聚焦。
11. **排版滑块**：拖动字号 18→30，观察重排次数与曲线；松手后 300ms 内新页面稳定。

### 7.3 验收口径

- 目录替换后章节数完整性：100%（杀死 10 次 0 失败）。
- 打开书/翻章的最长等待：≤ 30s（超时必出可操作界面）。
- 目录变更后位置正确率：样本 ≥ 90% 停在同标题。
- 翻页 DB 查询：从 ~10 次/页降到 ≤ 1 次/页。
- 阅读时长误差：挂机场景 ≤ 3 分钟。
- 排版滑块：一次拖动只触发 1 次整章重排。

---

## 8. 发布与回滚

- 批次 1：`COMMIT_NUMBER +1` 单独发版，重点回归"打开书/翻章/换源/朗读"四条主链路。
- 批次 2：可拆两个版本（F05-F12 / F13-F17），每版都保留上一版 APK 作为回滚包（同签名可直接覆盖安装，数据不丢）。
- 批次 3：随版本带走，不单独发。
- 每个批次都跑一次 `lintVital`，不允许新增 error/warning。

### 8.1 风险清单

| 风险 | 触发点 | 缓解 |
|---|---|---|
| 阅读/朗读主链路回归 | F03、F05 改动 `ReadBook` 与装载路径 | 先做 F03 的最小版（只加超时，不改返回结构），F05 再动状态机；两批分开回归 |
| 长事务卡顿 | F01 一次插入 5000 章 | 事务只包 DB 写，不包网络/解析；插入前一次性构造 List，避免事务内查询 |
| 标题匹配误判 | F02 大量重名章节 | 低置信不改 index；只在 Exact/Fuzzy 高分时移动，并记日志便于回溯 |
| 比例映射误差 | F04 源排版差异大 | 只做线性比例 + 钳制，不追求段落级精确；换源后首次定位可回退到章首 |
| 多语言遗漏 | 新增文案 | 4 个 locale 同步补，`lint` 检查 `MissingTranslation` |
| 埋点缺失无法验收 | F03/F05 | 先加 `ReaderPerfTrace` 的"章节装载耗时/失败原因"标记，再改逻辑 |

---

## 9. 明确不做

1. 不重写 `ReadBook` / `ReadBookController`（风险远大于收益，当前问题是边界处理，不是架构）。
2. 不引入自建书源、不做社区、不做账号体系。
3. 不改阅读页视觉与转场（现有克制是对的）。
4. 不为"失败态"堆 toast（就地动作优先）。
5. 不做数据库大迁移（F19 删除的实体未注册进 Room，不需要迁移）。

---

## 10. 证据索引

- 目录事务：`domain/usecase/RefreshTocUseCase.kt:57-58`、`ui/book/read/ReadBookLoadDelegate.kt:286-287`、`data/repository/BookRepository.kt:223-235`
- 进度漂移：`model/ReadBook.kt:2002-2028`、`help/book/BookExtensions.kt:550-567`
- 无超时路径：`model/ReadBook.kt:1373-1400,1643-1650`、`model/CacheBookModel.kt:767-781`、`service/readaloud/ReadAloudBookSession.kt:118-133`
- 换源位置：`domain/usecase/BookMigration.kt:27-37,111`
- 失败态：`ui/book/read/ReadBookRouteScreen.kt:879`、`model/CacheBookModel.kt` 失败分支
- 书架：`ui/main/bookshelf/BookshelfViewModel.kt:902-919,1114-1117,1160-1200`、`ui/main/bookshelf/BookshelfScreen.kt:1692`
- 段评：`ui/book/read/sheet/ParagraphReviewSheet.kt:254-275`
- 搜索：`domain/usecase/SearchBooksUseCase.kt:39-54`、`ui/book/search/SearchViewModel.kt:669-715`
- 阅读记录：`model/ReadBook.kt:921-949,984-996`
- 朗读：`service/BaseReadAloudService.kt:446-602`
- 缓存面板：`ui/book/read/sheet/DownloadSheet.kt:25-70`
- 死代码：`ui/book/read/ReadBookController.kt:617-618`、`data/entities/BookChapterReview.kt`
- 排版滑块重排：`ui/book/read/sheet/GlobalThemePage.kt:114-123`、`ui/book/read/sheet/TypographyTabs.kt:357-407`、`ui/book/read/ReadBookContract.kt:1458-1472`、`ui/book/read/ReadBookController.kt:3323-3331`、`ui/widget/components/settingItem/TinySettingItems.kt:287-308`
