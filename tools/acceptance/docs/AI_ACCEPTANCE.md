# AI 自动验收流程（adb + uiautomator）

给 AI agent 的输入约定：所有命令输出 JSON（或写文件），失败返回非 0 退出码，可直接按 JSON 字段做断言。

## 工具组成

| 组件 | 说明 |
|---|---|
| `tools/acceptance/legado_acceptance.py` | UI 驱动 CLI：`doctor/dump/screenshot/find/tap/tap-xy/wait-text/type/key/swipe/launch/stop/logcat` |
| `tools/acceptance/mock_server/server.py` | 本地假书源服务器（端口 8765），带可控延迟与统计接口 |
| `tools/acceptance/windows/*.ps1` | Windows 环境管理：启动模拟器 / mock / 构建 / 安装 / 人工一键启动 |
| `tools/acceptance/artifacts/` | 验收过程截图与 UI dump（非文档主交付，交付副本在项目 `deliverables/screenshots/`） |

## 0. 启动与健康检查

```powershell
# 仓库根目录，PowerShell 7
powershell -File tools\acceptance\windows\Start-Emulator.ps1 -Headless -ColdBoot
powershell -File tools\acceptance\windows\Start-MockServer.ps1
powershell -File tools\acceptance\windows\Build-App.ps1 -RunUnitTests
powershell -File tools\acceptance\windows\Install-App.ps1

python tools/acceptance/legado_acceptance.py doctor
# 期望 JSON: boot_completed=true, legado_packages 包含 io.legato.kazusa.debug, mock_server="up"
```

如果模拟器已经启动并安装过 App，可跳过启动/构建/安装，仅运行 `doctor`。

> 环境变量：CLI 依次查找 `ANDROID_HOME`、`ANDROID_SDK_ROOT`、`%LOCALAPPDATA%\Android\Sdk` 下的 `platform-tools\adb.exe`、`PATH` 中的 `adb`。只连接一台模拟器时无需指定序列号。

## 1. UI 驱动基础

```powershell
$CLI = "tools\acceptance\legado_acceptance.py"
# 采集 UI 树（输出 JSON 数组：text/desc/class/clickable/center/bounds）
python $CLI dump --out tools\acceptance\artifacts\ui.json --labels-only

# 按文本/描述点击（优先 clickable、较小节点）
python $CLI tap --text "搜索"
python $CLI tap --text "换源" --contains --index 0 --wait 5
python $CLI tap-xy 605 667          # 适合对时序敏感的暂停/停止（直接 adb input tap，无 dump 延迟）

# 等待文本出现（超时返回退出码 2）
python $CLI wait-text --text "进度 4/4" --contains --timeout 30

# 输入 / 按键 / 滑动 / 截图
python $CLI type --text x
python $CLI key --key BACK          # Android keyevent 名称，如 HOME、BACK、ENTER、KEYCODE_ENTER
python $CLI swipe 540 1800 540 600 --duration 300
python $CLI screenshot --out tools\acceptance\artifacts\shot.png
```

约束与技巧：

- 分辨率以 `legado_test36`（1080×2400）为准；若换 AVD/主题，先用 `dump` 读 `center/bounds`，不要硬编码坐标。
- 首页冷启动如有「检测到更新！」底部弹窗，`tap-xy 540 400` 点空白处关闭。
- 中文输入受 Gboard 组合输入影响，自动验收统一用 ASCII 关键字 `x`（mock 不区分关键字）；人工验收可直接输入中文。
- 点击暂停/停止用 `tap-xy`（`605,667` / `690,667`），避免 `dump` 耗时错过精确窗口；其他操作优先 `tap --text` 以抗布局变化。
- mock 对任意关键字返回《星海归途》的 4 个来源，`page > 1` 不提供新结果。

## 2. Mock 统计接口（断言数据源）

| 端点 | 用途 |
|---|---|
| `GET /__reset` | 清空请求统计 |
| `GET /__stats` | 返回 `{requests, search, toc, content}`，键为 `a/b/c/d` |
| `GET /__sources` | 4 个测试书源的 JSON 数组（给 App 深链导入用） |
| `GET /__health` | 健康检查 |
| `GET /sources.json` | 同上书源文件 |
| `GET /book/<key>`、`/toc/<key>`、`/chapter/<key>/<i>`、`/search/<key>` | 假书源端点（App 通过 `10.0.2.2:8765` 访问） |

延迟设计：A 0.3s、D 0.4s、B 4s、C 4s。因此提交搜索后约 0.6s 进度为 `2/4`，4s 后到 `4/4`。

深链导入 4 个测试源：

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" -e shell am start -a android.intent.action.VIEW `
  -d "legado://import/bookSource?src=http://10.0.2.2:8765/__sources"
# 等弹窗出现后点「导入」/「确定」
```

## 3. 自动化验收脚本范式（PowerShell）

以下为每次提交后可复跑的回归脚本骨架，按实际 `dump` 节点文本做断言。

### 3.1 搜索：暂停 / 继续 / 停止

```powershell
python tools/acceptance/legado_acceptance.py doctor
Invoke-RestMethod http://127.0.0.1:8765/__reset | Out-Null
python tools/acceptance/legado_acceptance.py launch
Start-Sleep -Milliseconds 800
python tools/acceptance/legado_acceptance.py find --text "检测到更新！" --contains *> $null
if ($LASTEXITCODE -eq 0) { python tools/acceptance/legado_acceptance.py tap-xy 540 400; Start-Sleep -Milliseconds 400 }

# 进入搜索页（若停留在书架/首页）
python tools/acceptance/legado_acceptance.py tap --text "搜索"
Start-Sleep -Milliseconds 700
# 点历史关键字 x；若没有历史记录，点搜索框输入 x 后按搜索键（990,2190）
python tools/acceptance/legado_acceptance.py tap --text "x" --index 0

# 0.6s 内暂停并断言冻结
Start-Sleep -Milliseconds 550
python tools/acceptance/legado_acceptance.py tap-xy 605 667
Start-Sleep -Seconds 5
$s = Invoke-RestMethod http://127.0.0.1:8765/__stats
$s.requests.a + $s.requests.b + $s.requests.c + $s.requests.d -eq 4   # 每个源只请求 1 次
python tools/acceptance/legado_acceptance.py wait-text --text "继续" --timeout 3   # 无障碍描述含“继续”；也可只截图/读进度 2/4

# 继续（播放/继续图标与暂停同一位置 605,667）→ 4/4
python tools/acceptance/legado_acceptance.py tap-xy 605 667
python tools/acceptance/legado_acceptance.py wait-text --text "进度 4/4" --contains --timeout 15
python tools/acceptance/legado_acceptance.py screenshot --out tools\acceptance\artifacts\search-results-4.png
```

停止测试：重新点底部 `开始` 搜索后 0.6s `tap-xy 690 667`，等 6s，断言 `/__stats` 仍各 1、页面无 `暂停` 且底部有 `开始`。

### 3.2 搜索：后台持续完成

```powershell
Invoke-RestMethod http://127.0.0.1:8765/__reset | Out-Null
python tools/acceptance/legado_acceptance.py tap --text "开始"     # 或重新触发一次搜索
Start-Sleep -Milliseconds 600
python tools/acceptance/legado_acceptance.py key --key BACK        # 立刻返回书架
Start-Sleep -Seconds 6
$s = Invoke-RestMethod http://127.0.0.1:8765/__stats              # 各源应只请求 1 次
python tools/acceptance/legado_acceptance.py tap --text "搜索"     # 回到搜索页
python tools/acceptance/legado_acceptance.py wait-text --text "进度 4/4" --contains --timeout 5
python tools/acceptance/legado_acceptance.py screenshot --out tools\acceptance\artifacts\search-background-done.png
```

断言：重新进入搜索页后显示 `进度 4/4`、`结果 1`，且 `/__stats` 不再增加。自动翻页仅在用户滚动后触发，因此短结果列表不会自动发第 2 页覆盖进度。

### 3.3 换源：章节数 + 标题匹配 + 续读

前置：书架有《星海归途》A 源且阅读到第 10 章「第10章 星辰大海」（或当前为 B 源第 110 章「星辰大海（修订）」，匹配到 A/B/C 的第 10/9/10 章同样可验证）。从书详情或阅读页菜单点 `换源`，再点面板右上角 `刷新`（869,992）重新搜索并加载目录。

```powershell
Invoke-RestMethod http://127.0.0.1:8765/__reset | Out-Null
python tools/acceptance/legado_acceptance.py tap --text "换源"
Start-Sleep -Milliseconds 700
python tools/acceptance/legado_acceptance.py tap-xy 869 992   # 刷新
python tools/acceptance/legado_acceptance.py wait-text --text "共12章" --contains --timeout 20
python tools/acceptance/legado_acceptance.py dump --out tools\acceptance\artifacts\ui-change-source.json --labels-only
# 期望 dump 文本中包含：第110章 星辰大海（修订）、第110章...共12章、匹配：章节标题、
# 卷十 远山、共10章、匹配：目录进度
```

点击 B 源卡片（文本含 `测试源B`）→ `替换本书` → 等待 `第110章 星辰大海（修订）` → 点 `阅读` → 断言正文标题含 `第110章 星辰大海（修订）` 且来源为 `测试源B（重编号）`。

### 3.4 WebDAV 恢复列表（不实际恢复）

前置：App 已配置 WebDAV（模拟器本机配置，不存入仓库）。首页可见 WebDAV 卡片与 `恢复`。

```powershell
python tools/acceptance/legado_acceptance.py tap --text "恢复"
python tools/acceptance/legado_acceptance.py wait-text --text "选择备份来源" --contains --timeout 5
python tools/acceptance/legado_acceptance.py tap --text "从 WebDAV 恢复" --contains
python tools/acceptance/legado_acceptance.py wait-text --text "选择恢复文件" --contains --timeout 20
python tools/acceptance/legado_acceptance.py screenshot --out tools\acceptance\artifacts\webdav-restore-list.png
# 点第一个备份条目（列表项文本形如 backup2026-12-21.zip）
python tools/acceptance/legado_acceptance.py tap --text "backup" --contains --index 0
python tools/acceptance/legado_acceptance.py wait-text --text "恢复预览" --contains --timeout 15
python tools/acceptance/legado_acceptance.py screenshot --out tools\acceptance\artifacts\webdav-restore-preview.png
```

断言：出现备份文件列表（多个 `backup*.zip`）；进入恢复预览显示类别数、条目数、恢复方式等。**不要点「开始合并恢复」**，避免覆盖真实数据。

## 4. 结果判定与留档

每次运行建议留档：

- `tools/acceptance/artifacts/` 下对应截图与 `ui-*.json`；
- `/__stats` 请求统计 JSON；
- 单元测试报告 `app/build/test-results/testAppCoreDebugUnitTest/TEST-io.legado.app.help.book.ChapterTitleMatcherTest.xml`；
- 构建日志 `app/build/outputs/logs/` 下对应日志。

人工可复现的详细操作与预期见 [`MANUAL_ACCEPTANCE.md`](MANUAL_ACCEPTANCE.md)。