# Legado-with-MD3 Windows 验收指南（人工 / AI 通用）

本指南适用于 `HapeLee/legado-with-MD3` 的本地验收环境（包含后台换源搜索、章节标题匹配、WebDAV 备份/恢复等能力）。

- Debug 包名：`io.legato.kazusa.debug`
- 主 Activity：`io.legado.app.ui.main.MainActivity`
- 模拟器内访问宿主机：`http://10.0.2.2:8765`（宿主机自身是 `http://127.0.0.1:8765`）
- 验收模拟器：AVD `legado_test36`（Android 16 / API 36，x86_64）
- 要求安装 `universal` APK（x86_64 模拟器不能装仅 arm 的包）

## 0. 环境准备（Windows）

需要以下组件（路径按本机安装位置配置）：

| 组件 | 说明 |
|---|---|
| JDK 21 | 设置 `JAVA_HOME` 指向 JDK 21 |
| Android SDK | 设置 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 指向 Android SDK |
| adb | `%ANDROID_HOME%\platform-tools\adb.exe` |
| emulator | `%ANDROID_HOME%\emulator\emulator.exe` |
| Python | 3.12+（`python --version`） |
| AVD | 默认 `legado_test36`，可自行创建或修改 `Start-Emulator.ps1` 的 `-Avd` |

在 PowerShell 中设置：

```powershell
$env:JAVA_HOME = "你的 JDK21 路径"
$env:ANDROID_HOME = "你的 Android SDK 路径"
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
```

如所在网络无法直连 Maven Central，可按需配置自己的 Gradle 镜像；仓库默认配置不依赖任何本机路径。

## 1. 人工一键启动（带窗口模拟器）

在仓库根目录执行：

```powershell
# 首次或需要重新构建时加 -Build；只验收已有 APK 可以不加
powershell -ExecutionPolicy Bypass -File tools\acceptance\windows\Run-Manual.ps1 -Build
```

`Run-Manual.ps1` 会依次：

1. 启动**带窗口**的 Android 模拟器（可以直接用鼠标点击、看效果）；
2. 启动本地假书源服务器（`127.0.0.1:8765`，模拟器里是 `10.0.2.2:8765`）；
3. 构建 / 安装 / 启动 Debug 包（也可单独运行 `Build-App.ps1`、`Install-App.ps1`）；
4. 打印验收步骤位置。

如果之前已经有无窗口模拟器在跑，先 `Stop-Emulator.ps1` 再运行上面的脚本，或者直接使用已有的 adb 连接（AI 流程就使用无窗口模拟器）。

### 单独运行各步骤

```powershell
# 只构建（可选跑单元测试）
powershell -File tools\acceptance\windows\Build-App.ps1 -RunUnitTests

# 只安装已构建的 universal APK 并启动
powershell -File tools\acceptance\windows\Install-App.ps1

# 无窗口模拟器（给 AI / 后台验收用）
powershell -File tools\acceptance\windows\Start-Emulator.ps1 -Headless -ColdBoot

# 假书源服务器
powershell -File tools\acceptance\windows\Start-MockServer.ps1

# 关闭
powershell -File tools\acceptance\windows\Stop-MockServer.ps1
powershell -File tools\acceptance\windows\Stop-Emulator.ps1
```

### 导入 4 个测试书源

模拟器启动并安装 App 后，用深链导入（宿主机执行）：

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" -e shell am start -a android.intent.action.VIEW `
  -d "legado://import/bookSource?src=http://10.0.2.2:8765/__sources"
```

等 App 弹出导入确认后，点“导入/确定”。也可以把 `tools\acceptance\mock_server\book_sources.json` 推到模拟器本地，再从“书源管理 → 导入书源 → 本地文件”选择。

> 4 个测试源分别对应：A 源（12 章，正常编号，搜索 0.3s）、B 源（重编号第 101–112 章，第 110 章「星辰大海（修订）」，搜索 4s）、C 源（中文数字且缺第 7 章，9 章，搜索 4s）、D 源（异名「卷一…卷十」，10 章，搜索 0.4s）。测试书名为《星海归途》，搜索关键字可以输入任意 ASCII，例如 `x`。

## 2. 人工验收步骤与预期

### 验收项 A：后台持续搜索、暂停、继续、取消

准备：`http://127.0.0.1:8765/__reset` 重置 mock 统计；进入首页 → 顶部搜索按钮 → 输入 `x` → 点键盘搜索。

1. **首轮去重**：提交后约 0.6s，页面上方应显示 `结果 1 · 进度 2/4`（A/D 源已返回，B/C 源 4s 延迟中挂起），下方有 `暂停`、`停止`。
2. **暂停**：点 `暂停`。
   - 暂停按钮变为播放/继续图标（▶），列表和进度条冻结在 `2/4`；
   - 等 5s 以上仍保持 `2/4`；
   - 浏览器访问 `http://127.0.0.1:8765/__stats`，每个源请求数应保持为 1（`{"requests":{"a":1,"b":1,"c":1,"d":1},...}`）。
3. **继续**：点刚才的播放/继续图标（▶），几秒后进度到 `4/4`，结果卡片右侧显示聚合来源数 `4`；暂停/停止按钮消失，底部按钮变回播放/开始图标（▶）。
4. **取消**：重新发起一次搜索，在 0.6s 左右点 `停止`，等 6s 以上：进度停在 `2/4`，按钮变回播放/开始图标（▶），不再继续请求；`/__stats` 各源仍为 1。
5. **后台持续（关键）**：重新发起搜索，看到 `2/4` 后立刻按系统返回键回到书架。
   - 在书架停留 6s 以上（可打开 `/__stats` 观察请求数不再变化）；
   - 再次点顶部搜索回到搜索页，应直接看到 `结果 1 · 进度 4/4`，没有重新变成 `2/4`，`/__stats` 请求数仍各为 1；
   - 说明搜索由应用级会话托管，切页不会中断，完成后回到页面直接展示结果。

> 说明：为了不让「只有 1 条结果」的页面刚进入就自动触底加载第 2 页，本次修改把自动翻页限定为**用户实际滚动后**才触发；页脚「上拉或点击按钮加载更多」仍可手动加载下一页。

### 验收项 B：换源列表显示各书源章节数与匹配规则

准备：书架放入《星海归途》（A 源），读到第 10 章「第10章 星辰大海」；或者从 A 源搜索进入书籍详情并阅读第 10 章。打开书详情 → `换源`（或在阅读页呼出菜单 → `换源`），再点换源面板右上角的 `刷新` 按钮触发重新搜索。默认已开启「加载目录」（`ChangeSourceSettingsRepository.loadToc` 默认 `true`），等待搜索和目录加载完成后，换源 Sheet 每张卡片应显示：

- 最新章节标题；
- 当前书源下按章节标题/目录进度匹配到的章节序号与标题；
- `共 N 章`；
- `匹配：章节标题` 或 `匹配：目录进度`。

右上角「更多」菜单可以切换：

- `加载目录`（开关，控制是否抓每源目录并显示章节数/匹配信息）；
- `章节对齐：目录进度` / `章节对齐：章节标题`（两种规则切换，默认章节标题）。

在 A 源第 10 章进度下刷新换源，预期 4 个 mock 源显示：

| 书源 | 卡片匹配明细示例 | 命中规则 |
|---|---|---|
| A（当前） | `[10] 第10章 星辰大海 · 共12章` | 章节标题 |
| B（重编号） | `[10] 第110章 星辰大海（修订） · 共12章` | 章节标题（忽略“第110章”前缀 + 括号修订） |
| C（中文数字、缺章） | `[9] 第十章 星辰大海 · 共9章` | 章节标题（中文数字与阿拉伯数字等价） |
| D（异名卷标题） | `[10] 卷十 远山 · 共10章` | 目录进度（标题对不上时自动回退） |

### 验收项 C：按章节标题匹配后切换书源无缝续读

在换源 Sheet 中点击 B 源卡片 → 弹出「请选择操作」→ 点 `替换本书`：

1. 书详情变为 `测试源B（重编号）`；
2. 进度区应显示 `在读 · 第110章 星辰大海（修订）`、`共 12 章`、`已读 10 章`；
3. 点 `阅读`：正文标题和内容应直接是 B 源 `第110章 星辰大海（修订）`，无需手动翻章节。

### 验收项 D：WebDAV 备份恢复列表与恢复预览（PR #2716）

模拟器中已配置好 WebDAV 账号（仅保存在本机 App 数据中，不写入仓库/文档）。如需重新配置：首页 WebDAV 卡片 → `设置`，或 `我的 → 备份与恢复 → WebDav 设置`，依次填写：

- WebDav 服务器地址：`https://dav.jianguoyun.com/dav/`
- WebDav 账号 / 密码 / 子文件夹（默认 `legado`）
- 设备名称（可选）

验收步骤：

1. 首页 WebDAV 卡片应显示最近备份时间（例如 `最近备份：2026年12月21日 19:18`）；
2. 点卡片上的 `恢复`；
3. 弹出「选择备份来源」：`本地文件恢复` / `从 WebDAV 恢复`；点 `从 WebDAV 恢复`；
4. 弹出「选择恢复文件」：应列出 WebDAV 上的备份文件列表（例如 11 个 `backup2026-*.zip`），点其中一项；
5. 进入「恢复预览」页：显示恢复来源、备份包含的类别与条目数（如 `17 个类别、7940 项数据`）、已选择类别数（如 `17/17`）、恢复方式（`合并恢复`）以及各类别本机/备份数量；
6. 旧备份会显示 `旧版备份，文件中没有清单`，这是兼容逻辑；新格式备份（PR #2716 之后生成）会显示中文清单。底部可选择 `开始合并恢复` 或 `更改恢复方式`。

> 为避免覆盖用户的真实书架/书源，验收只点到「恢复预览」即可，不要实际点「开始合并恢复」。本机测试也未覆盖云端备份。

### 验收项 E：清理并分类后的书源包

交付的书源文件位于 `deliverables/book-sources/cleaned_book_sources.json`（304 个有效源，已重新分组）。导入方法：

- 书源管理 → 右上角菜单 → 导入书源 → 本地文件 → 选择该 JSON；
- 或把文件放到可访问 HTTP 地址后用 `legado://import/bookSource?src=...`。

导入后可在书源管理按分组查看：`精选·核心书源`、`可用·主力书源`、`备用·单书源`。

## 3. 常见问题

- **模拟器弹出“检测到更新！”**：点弹窗外空白处（约屏幕坐标 `540,400`）即可收起；自动化可 `tap-xy 540 400`。
- **中文输入**：Android 16 模拟器 Gboard 中文拼音输入对 `adb input text` 不稳定，自动验收建议使用 ASCII 关键字（如 `x`）或直接点历史记录；人工直接键盘输入即可。
- **换源卡片一开始没显示章节数**：确认「更多」菜单里的 `加载目录` 已开启；首次打开旧版本默认值可能被旧配置覆盖，可在菜单里手动打开一次，重新构建安装的版本默认开启。
- **WebDAV 列表为空/失败**：先在 WebDav 设置里点 `测试 WebDav 配置`，确认账号可访问且子文件夹下存在 `backup*.zip`。
- **无法构建**：检查 JDK21、Android SDK 环境变量，以及当前网络是否需要 Gradle 镜像（见第 0 节）。

---

AI 自动点击与断言流程见同目录 [`AI_ACCEPTANCE.md`](AI_ACCEPTANCE.md)；底层 CLI 用法见 [`../README.md`](../README.md)。