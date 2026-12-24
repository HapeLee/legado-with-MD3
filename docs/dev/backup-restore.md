# 备份与恢复架构说明

本文档说明 Legado Android 端当前备份与恢复的物理载荷格式、配置键归属、恢复模式语义、WebDAV 传输边界、旧格式兼容策略及已知限制。

---

## 1. 设计原则与边界

1. **数据不丢失**：任何缺失、损坏或被忽略的类别载荷，均不得在清空恢复阶段预先删除本机对应数据。
2. **类别级原子性**：用户以“类别”为唯一选择、预览、恢复与统计单位；多文件类别（书签、阅读记录、HTTP TTS）全部载荷解析通过后再入库，配置类别按类别独立写入与回滚。
3. **配置键唯一归属**：每个可备份配置键只归属于一个逻辑类别，不允许同一个键同时写入专项 JSON 与 `config.xml`。
4. **明确不引入的技术复杂度**：
   - 不生成 `integrity.json`、技术恢复索引或 `BackupManifestTechnical`；
   - 不引入字段级敏感载荷与敏感恢复索引（继续沿用 `LocalConfig.password` / `BackupAES` 加密边界）；
   - `ImportOldData` 保持独立“导入旧版数据”入口，仅增量处理 `myBookShelf.json`、`myBookSource.json`、`myBookReplaceRule.json`，冲突保留现有数据，不扩展 ZIP/目录/Content URI。

---

## 2. 物理载荷与用户类别目录

权威定义见 `BackupRestoreCategoryCatalog` 与 `BackupConfigPayloadCodec`。

### 2.1 配置类（新备份一类一文件）

| 类别 ID | 用户名称 | 新备份物理文件 | 载荷内容 | 旧 `main` 兼容输入 |
|---|---|---|---|---|
| `readSettings` | 阅读界面、菜单与操作设置 | `readerSettings.json` | `{formatVersion: 1, settings, styles, shareStyle}` | `readConfig.json` + `shareReadConfig.json` + `config.xml` 中阅读键 |
| `themeConfig` | 主题与外观设置 | `themeConfigPayload.json` | `{formatVersion: 1, values, themes}` | `themeConfig.json` + `config.xml` 中主题键 |
| `coverConfig` | 封面生成与显示设置 | `coverConfigPayload.json` | `{formatVersion: 1, values, rules}` | `coverRule.json` + `config.xml` 中封面键 |
| `mainNavigation` | 主界面导航与底栏设置 | `mainNavigationSettings.json` | `{formatVersion: 1, values}` | `config.xml` 中导航键 |
| `homepageSettings` | 首页仪表盘与显示设置 | `homepageSettings.json` | `{formatVersion: 1, values}` | `config.xml` 中首页键 |
| `bookshelfSettings` | 书架布局与显示设置 | `bookshelfSettings.json` | `{formatVersion: 1, values}` | `config.xml` 中书架键 |
| `mangaSettings` | 漫画阅读与显示设置 | `mangaSettings.json` | `{formatVersion: 1, values}` | `config.xml` 中漫画键 |
| `settings` | 应用通用设置 | `config.xml` | 其余未归入专项类别的普通设置（含 `<string>`/`<int>`/`<long>`/`<float>`/`<boolean>`/`<set>`） | 原生 `config.xml` |
| `directLinkUploadRule` | 直链上传规则 | `directLinkUploadRule.json` | 单条规则 JSON | 同左 |

- 备份时会把已知配置的默认值一并写出，使恢复能够将后续修改回滚到默认状态。
- 永久排除项（`alwaysIgnoredPreferenceKeys`：设备路径、设备名、启动图标 `launcherIcon`、私密解锁凭据/生物信封、缓存上限、唤醒锁等）既不写入备份，也不在恢复时覆盖。
- 轻量 `BackupConfigIntegrityChecker` 仅在内存中校验键覆盖完整性，不向用户展示底层键名，也不写出额外技术文件。

### 2.2 数据类（单文件或多文件原子类别）

| 类别 ID | 物理载荷 | 说明 |
|---|---|---|
| `bookshelf` | `bookshelf.json` | 合并时通过 `planBookRestore` 处理本地书去重与忽略本地书 |
| `bookmark` | `bookmark.json` + `bookMarking.json` | 书签与划线笔记统一受 `bookmark` 开关控制，两文件均校验后事务写入 |
| `readRecord` | `readRecord.json` + `readRecordDetail.json` + `readRecordSession.json` | 汇总、每日详情、会话三表一体；恢复统一到本地分区，会话按完整身份幂等去重避免时长翻倍，清空恢复时三表同步清空 |
| `httpTTS` | `httpTTS.json` + `httpTtsVoices.json` | 朗读源与 `read_aloud_voices` 一并快照与恢复 |
| `highlightRule` | `highlightRule.json` | 字体与背景图通过 `backup-resource:` 标记关联 `resources/` |
| `server` | `servers.json` | 沿用 `BackupAES`（密钥来自 `LocalConfig.password`）加密；清空恢复前先校验可解密且为合法数组；解密失败归入 `RestoreFailureReason.DECRYPTION` |
| 其余单表数据 | `bookGroup.json`、`bookSeries.json`、`bookSource.json`、`rssSources.json`、`rssStar.json`、`replaceRule.json`、`searchHistory.json`、`sourceSub.json`、`txtTocRule.json`、`dictRule.json`、`keyboardAssists.json`、`homepageModules.json`、`homepageCustomSets.json`、`highlightTagRule.json`、`tagGroupRule.json` | 单文件 JSON 数组 |

### 2.3 资源类

| 类别 ID | 目录 | 在预览页展示 | 恢复规则 |
|---|---|---|---|
| `bubblePackages` | `bubblePackages/`（兼容旧 `bubblePackages.zip`） | 显示在「独立资源」 | 可独立勾选恢复；新备份空时显式记为 `EMPTY`，清空模式会清空本机气泡包 |
| `backgroundResources` | `background/` | 不单独展示（配置关联资源） | 随 `readSettings` 自动带入；备份与恢复均受 `ignoreReadConfig` 与 `KEEP_APPLICATION` 约束；新备份未忽略且为空时显式记为 `EMPTY`，清空模式且 `readSettings` 未忽略、已选、备份中存在/显式为空并通过校验（或单独恢复 `backgroundResources`）时才会清空本机 `bg/` |
| `configResources` | `resources/`（恢复到应用 `config-resources/`） | 不单独展示（配置关联资源） | 新备份为空时显式记为 `EMPTY`；部分勾选时仅按已选配置/高亮规则中实际引用的 `backup-resource:` 相对路径同步，不删除未选或被忽略类别可能仍在用的共享文件；仅在全部依赖类别均未忽略、已选、备份中存在/显式为空并通过校验且清空恢复（或单独恢复 `configResources`）且备份显式包含 `resources/` 或 `EMPTY` 时，才清理本机 `config-resources/` 中不在备份内的旧文件 |

### 2.4 用户清单（`manifest.json`）

- 由 `BackupManifestCodec` 编解码为可读中文 JSON，顶层分为 `备份信息`、`数据内容`、`配置与设置`、`资源文件`（空分组省略），与 App 内备份清单页一一对应，不包含内部键名或技术索引。
- 明确区分 `已备份` / `空` / `缺失` 状态，空类别省略数量字段（恢复扫描与预览阶段进一步将「文件缺失」与「文件存在但内容损坏无法解析」区分展示，并在直接恢复路径分别归因 `MISSING_PAYLOAD` / `INVALID_CATEGORY_DATA`）。
- `main` 旧版备份无 `manifest.json`，扫描器按实际载荷文件自动降级兼容。

---

## 3. 恢复流程与模式语义

主路径：`选择来源（本地 / WebDAV）→ 选择备份文件 → 恢复预览（展示影响）→ 执行恢复 → 结果弹窗 / 详情页`。

| 模式 | 枚举 | 数据类别行为 | 配置与资源行为 |
|---|---|---|---|
| 默认合并恢复 | `USE_BACKUP` | 备份记录更新匹配项、补充缺失项，保留本机独有记录 | 以当前设置为底座，仅覆盖备份中存在的字段 |
| 自定义恢复（逐类选策略） | `BY_CATEGORY` | 每类独立选择「保留应用内容 (`KEEP_APPLICATION`)」或「使用备份内容 (`USE_BACKUP`)」（数据类保留时仍会合并补充本机缺少的备份记录） | `KEEP_APPLICATION` 保持本机现状；`USE_BACKUP` 按备份覆盖 |
| 清空恢复 | `CLEAR_THEN_RESTORE` | 二次确认后，仅清空「已选 + 存在 + 可解析 + 未忽略」类别再按备份写入（显式空备份会清空本机） | 先以默认值为底座重置再写入备份；显式空/含目录资源按第 2.3 节保护共享目录边界 |

### 关键安全与原子性边界

- **ZIP 解压边界（`BackupZipExtractor`）**：本地与 WebDAV 恢复/预览统一走安全解压，拦截路径穿越、绝对路径/盘符、大小写归一化重复条目、空包/非 ZIP、单文件与总大小上限；解压目录在 `finally` 中清理，避免明文残留。
- **XML 安全与兼容（`readBackupConfigXml`）**：禁止 `<!DOCTYPE` / `<!ENTITY`（防 XXE）；支持 `<set>` 字符串集合；未知标签安全跳过保持前向兼容。
- **凭据安全（`RestoreConfigNormalizer`）**：`webDavPassword` 解密失败时一律丢弃，禁止将无法解密的 AES Base64 密文当作明文回写。
- **明文与加密边界**：备份 ZIP 中仅 `servers.json` 与 `config.xml` 内的 `webDavPassword` 通过 `BackupAES`（密钥来自 `LocalConfig.password`）加密；`config.xml` 中的其余应用偏好以及各类专项配置 JSON（含 `llmApiKey` 及第三方接口配置）均以明文保存在备份包中（仅对 `alwaysIgnoredPreferenceKeys` 中的本地登录密码与私密空间/生物凭据做永久排除），请勿将未加密的备份 ZIP 视作加密保险箱。
- **嵌套 JSON 资源标记（`BackupResourceMarkerPolicy`）**：`resolveReadSettingsMarkers` 按 JSON 字段与嵌套自定义图标 Map 语义解析 `backup-resource:`，避免正则吞掉转义反斜杠破坏 `readerSettings.json`。
- **单层包裹目录兼容（`Restore.normalizeBackupRoot`）**：若用户手动将备份目录整体压缩为单层子目录 ZIP，预览与恢复均自动向下解包一层。

---

## 4. 进度反馈、并发隔离与 WebDAV 边界

1. **进程内互斥与防重入**：底层由 `BackupRestoreLock` 串行化备份与正式恢复写入；本地与 WebDAV 恢复预览使用独立缓存临时目录，不持有 `BackupRestoreLock`，并发射 `PREPARE`/`READ_BACKUP` 阶段进度且支持取消；UI 层由 `BackupConfigViewModel.activeOperationJob` 防止双击并发触发，执行中的备份/正式恢复弹窗设 `dismissible = false` 禁止中途关闭，而测试同步、拉取列表与恢复预览弹窗支持取消。
2. **后台自动备份隔离与目标完整性**：`Backup.autoBack()` 沿用原有触发门槛（退出阅读页/应用/漫画阅读页受 `!BuildConfig.DEBUG` 与 24 小时 `LocalConfig.lastBackup` 冷却期限制），通过 `autoBackupMode` 决定实际目标——`both` 模式下即使云端当天已有同名备份仍会补写本地备份，`LocalConfig.lastBackup` 仅在所有本次选中目标全部完成后才推进；本地备份先暂存校验（含 SAF CRC32 与原子替换/回滚），且 `emitProgress = false`，不会向 `BackupRestoreProgressBus` 广播从而劫持前台手动操作进度弹窗。
3. **恢复快照与统计优化**：恢复流程在 `KEEP_APPLICATION` 模式下直接复用恢复前 `beforeSnapshots` 并逐表容错，避免二次全库序列化与单表异常中断整次恢复；结果构建复用首次扫描结果并对无变化/跳过/失败类别跳过 `RestoreChangeStatsCalculator` JSON 对比，降低 `REFRESH_RUNTIME` 阶段耗时与峰值内存。
4. **WebDAV 连通性预检与错误分类**：
   - `WebDav.check()` / `checkOrThrow()` / `existsOrThrow()` / `ensureDirectory()` 强制走网并禁用客户端缓存，校验真实 HTTP 2xx 与有效 WebDAV 目录 XML（`isWebDavCollection`），离线、登录页 HTML、空响应或 401/403/404/5xx 不再误报成功；`AppWebDav` 与 `WebDavManager` 均通过 `ensureDirectory()` 校验并确保目录可访问；
   - `AppWebDav.upConfig()` 校验全部 4 个远端目录 `makeAsDir()` 返回值并保留原始异常；`ensureConfigured()` 在 URL/目录/账号/密码变化时自动重新校验；
   - `WebDavFailureKind` 统一区分 `INVALID_ADDRESS`、`CREDENTIALS_EMPTY`、`ACCOUNT_EMPTY`、`PASSWORD_EMPTY`、`AUTHENTICATION`、`NETWORK`、`REMOTE_SERVICE`、`CONFIG_CHANGED`、`UNKNOWN`；
   - `AppWebDav.lastBackUp()` 在已配置账号但断网或初始化失败时返回 `Result.failure`，使首页卡片正确展示失败重试与设置入口而非误报「暂无备份」。
5. **多入口协同**：
   - 首页 WebDAV 卡片接入统一 `BackupRestoreWorkflowHost`，并订阅 `BackupSettingsGateway` 变更与 `BackupRestoreProgressBus` 完成事件自动刷新；
   - 阅读器菜单可见性按本地是否配置账号判断（离线不隐藏），「拉取云端进度」真实拉取 WebDAV 进度并按新旧比较应用或弹出确认。
6. **返回栈与四套主题引擎**：
   - `BackupManifestScreen`、`RestorePreviewScreen`、`RestoreResultScreen` 通过 `SubPageBackSuppression` 协调 `MainActivity` 的非预测性返回 `BackHandler`，确保关闭预测性返回并横竖屏旋转后系统返回键仍归子页处理；
   - 备份/恢复全部页面与弹窗统一使用 `AppText`、`AppAlertDialog`、`stableRestoreErrorColor()`，兼容 MD3、Mochi、COUI、Miuix 四套主题引擎。

---

## 5. 已知限制与后续演进

以下项目属于当前已知行为边界或有意延后的非核心重构项；每项均列出当前行为、暂不改动的原因与后续演进方向，便于后续按独立 PR 推进。

### 5.1 存储、资源与恢复行为边界

| 项目 | 现状与位置 | 本次不改原因 | 后续演进方向 |
|---|---|---|---|
| 段评气泡包合并模式 | `Restore.restoreBubblePackageTree` 在 `USE_BACKUP` 模式下恢复非空 `bubblePackages/` 仍调用 `BubblePackageManager.replacePackageTree` 整树替换，会覆盖本机独有气泡包 | 气泡包管理器目前只提供整树原子切换事务，直接按目录合并需要补齐包级索引校验、单包冲突策略与失败回滚，超出本次修复范围 | 在 `BubblePackageManager` 增加包级 `mergePackageTree`（同名包覆盖、本机独有包保留），清空模式继续走 `replacePackageTree` |
| 阅读背景图同名去重 | `Backup.backupBackgrounds` 按文件名去重，不同目录同名背景仅保留一份（跨包/跨设备恢复时已先恢复 `background/` 并通过 `rewriteReadStyleBackgroundPaths` 将 `styles[].bgStr*` 的旧绝对路径重映射到本机 `externalFiles/bg/`） | 运行时 `ReadBookConfig` 的 `externalFiles/bg/` 目录本身是扁平按文件名索引，修改命名与路径解析会连带改动阅读器背景加载与既有样式格式 | 后续统一阅读器资源寻址（如内容哈希索引）时消除同名覆盖限制 |
| 备份侧资源路径清理策略 | `Backup.backupReaderResources` 与 `Backup.backupConfigResources` 已对 `content://`（含 `bookmarkBadgeImage`）走 `DocumentFile` 取名并做安全清洗、按结构化 JSON 字段改写 `readerSettings.json`；资源复制失败时仍保留原设备路径，`Restore.applyConfigMap` 写回前已校验 `target != null && target.isFile`，缺失时触发 `MISSING_RESOURCE` 告警 | 复制失败时保留原字段避免破坏配置，恢复阶段缺失资源会触发 `MISSING_RESOURCE` 告警 | 后续可在备份阶段增加复制失败告警明细提示 |
| `servers.json` 与加密凭据密码 | `BackupAES` 以 `LocalConfig.password` 派生密钥加密 `servers.json` 与 `config.xml` 中 `webDavPassword`；跨设备密码不同时解密失败 | 需保持与上游 `main` 的既有加解密协议 100% 兼容，不可单方面改变密文格式 | 若未来引入独立备份口令或恢复时口令输入弹窗，可把 `RestoreFailureReason.DECRYPTION` 扩展为可交互输入口令重试 |
| 早期遗留高亮规则去重 | `HighlightRule` 主键为 `id`；默认规则已使用固定 ID 走 `REPLACE` 不重复，但极早期版本生成的随机 UUID 同名规则在合并模式下仍可能并存（清空恢复可一次清净） | 不同设备手工新建的同名规则是否属于同一条规则在合并模式下存在语义歧义，不宜仅按名称强删 | 如有明确需求，可在规则层补充内容指纹或由用户在规则管理页提供去重工具 |
| `manifest.json` 时间精度 | `BackupManifestCodec` 将 `createdAt` 格式化为 `yyyy-MM-dd HH:mm:ss` 可读时间，读回时损失毫秒精度 | 清单面向用户可读，秒级时间已满足全部展示与识别需求 | 若未来需要精确毫秒排序，再视需要增加独立时间戳或 ISO-8601 毫秒格式 |
| 恢复阶段 `REFRESH_RUNTIME` 耗时 | 恢复后需抓取恢复后快照并对有变化类别计算精确「新增 / 更新 / 删除」统计，书源/阅读记录极大时仍有秒级计算耗时 | 已通过复用 `beforeSnapshots`、复用首次扫描结果及跳过无变化类别 Diff 大幅提速；进一步加速需要改为 DAO 写入侧增量记账，改动面较大且易引入统计偏差 | 后续可在 DAO 层或事务提交点探索轻量变更计数，替代整表 JSON 序列化对比 |

### 5.2 周边模块、UI 细节与跨模块债务

| 项目 | 现状与位置 | 本次不改原因 | 后续演进方向 |
|---|---|---|---|
| `ImportOldData` 入口边界 | 仅增量处理 `myBookShelf.json`、`myBookSource.json`、`myBookReplaceRule.json`，冲突保留本机数据；`importOldBookshelf` 按 `bookUrl` 与 `(name, author)` 去重 | 属于历史遗留独立导入工具，与普通备份/恢复职责分离 | 保持独立小工具定位 |
| 遗留 `WebDavManager` 与 `OnboardingViewModel` | 仓库中仍保留无调用方的 `WebDavManager`（其 `restoreWebDav` 已对齐 `BackupZipExtractor` 与 `RestoreOperationResult`）；新手引导页 `OnboardingViewModel` 仍直写 `LocalConfig.password`、直调 `Restore.restore` 且支持中途取消 | 涉及非备份模块与引导流程，不在本分支职责范围内 | 在独立清理 PR 中移除 `WebDavManager`，并将 `OnboardingViewModel` 迁至 `BackupRestoreUseCase` 与 Gateway |
| 非备份模块二级 WebDAV 入口与覆盖进度提示 | 远程书籍、导书、`LocalBook`、WebService 等二级入口尚未全部按 `AppWebDav.ensureConfigured()` 统一初始化；阅读器 `MenuCoverProgress` 静默处理部分上传失败 | 改动面跨多个非备份业务模块，与本次备份/恢复主题无关 | 按模块逐一接入 `AppWebDav.ensureConfigured()` 与统一 `WebDavFailureKind` 错误反馈 |
| 全局共享组件与次要 UI 细节 | 全局共享组件次要交互（`MediumTonalButton` 触控热区 < 48dp、`SeriesButton` 未显式设 `selected`、`CollapsibleHeader` 缺合并语义）未顺带修改；`OptionCard` 已支持 `selected` 语义与 `heightIn`、`CheckboxItem` 已补省略号，备份清单与恢复预览分组标题已加 `heading()`；`BackupResultDialog`/`RestoreResultDialog` 在 `result == null` 时提前 `return` 跳过退场动画；部分历史零引用旧 string key 尚未全量清扫 | 修改其余全局共享组件会影响全应用无关页面；次要动画与全仓 string 清扫违背最小垂直切片原则 | 在单独的 UI 基础组件无障碍/字体缩放专项与资源清理 PR 中统一治理，并为结果弹窗改用 `show` 驱动退场动画 |
| 配置架构门禁范围 | `build.gradle.kts` 中 `verifyConfigArchitecture` 已将 `io/legado/app/feature/` 纳入 UI 层 DAO 访问检查，但 `legacyPreferenceCallBaseline` 仍无自动下调棘轮 | 门禁脚本属于全仓架构治理基线，超出备份恢复 PR 边界 | 在架构门禁专项中补齐基线棘轮 |

### 5.3 验证与自动化覆盖边界

- **纯 JVM 单测覆盖**：已覆盖清单编解码、扫描器（清单与目录计数）、载荷策略、资源标记、ZIP 安全解压、配置归一化、书架恢复规划、变更统计与 WebDAV 失败分类。
- **Robolectric 单测覆盖**：`BackupManifestScannerTest` 通过 Robolectric 运行真实 `XmlPullParser`，覆盖旧版 `config.xml` 的 `<set>` 往返、无 `name`/未知标签子树跳过与 `<!DOCTYPE`/`<!ENTITY` XXE 拦截；`WebDavClientTest`、`BubblePackageTreeRestoreTest`、`OptionSheetAndDialogContractTest`、`ReadButtonConfigMigrationTest` 均通过 Robolectric 验证。
- **ViewModel 与状态保存单测覆盖**：`BackupConfigViewModelTest`、`RestoreResultScreenSaveableTest`、`RestoreFailureMessageTest` 与 `BackupHighlightResourcePreservationTest` 已覆盖进度隔离、批量策略、防重入、零订阅 Effect 队列、Saveable 状态保存及高亮资源保留逻辑。
- **尚未自动化覆盖**：涉及 Room 事务、SAF `DocumentFile`、OkHttp/Cronet 真实网络、`Backup.backupLocked`/`Restore.restore*`/`AppWebDav`/`BackupConfigViewModel`/`ImportOldData` 以及四套主题引擎渲染的端到端链路，当前依赖真机手工验收；后续可补充 Android Instrumentation 测试覆盖核心 Room 恢复与清空回滚路径。
- **全量设置项与无障碍实测**：应用设置项总数较多，当前以代表性核心类别真机验证 + 键归属/编解码单测保障，未做全量逐项开关穷举回归；TalkBack 屏幕阅读器全流程实测与 Release R8 全量真机回归待后续补齐。
