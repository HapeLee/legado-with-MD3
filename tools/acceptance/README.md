# Legado Windows 验收工具集

面向 `HapeLee/legado-with-MD3` 的本地验收环境：一套脚本同时支持 **人工带窗口操作** 与 **AI 无窗口自动点击 / 断言**。

## 目录

```
tools/acceptance/
├── legado_acceptance.py          # AI 友好的 adb + uiautomator UI 驱动 CLI（JSON 输出）
├── mock_server/
│   ├── server.py                 # 4 个可控延迟的假书源服务器（端口 8765）
│   └── book_sources.json         # 可直接导入 App 的测试书源
├── windows/
│   ├── Start-Emulator.ps1        # 启动 AVD legado_test36，默认带窗口；-Headless 给 AI
│   ├── Stop-Emulator.ps1
│   ├── Build-App.ps1             # Gradle 构建（-RunUnitTests 会跑章节匹配单测）
│   ├── Install-App.ps1           # 安装 universal APK，设置 App 中文 locale，启动
│   ├── Start-MockServer.ps1      # 启动 / 检查 mock server
│   ├── Stop-MockServer.ps1
│   ├── Run-Manual.ps1            # 人工一键：模拟器窗口 + mock + 安装（可选 -Build）
│   └── Run-Manual.bat            # 双击入口
├── docs/
│   ├── MANUAL_ACCEPTANCE.md      # 人工验收步骤、坐标与预期
│   └── AI_ACCEPTANCE.md          # AI 自动点击、断言流程与 PowerShell 范式
└── artifacts/                    # 运行产物：截图、UI dump、mock 日志（可重新生成）
```

## 快速开始

### 人工查看效果

```powershell
# 仓库根目录；首次加 -Build 重新构建并安装
powershell -ExecutionPolicy Bypass -File tools\acceptance\windows\Run-Manual.ps1 -Build
```

然后按 `docs/MANUAL_ACCEPTANCE.md` 操作。

### AI 自动验收

```powershell
powershell -File tools\acceptance\windows\Start-Emulator.ps1 -Headless -ColdBoot
powershell -File tools\acceptance\windows\Start-MockServer.ps1
powershell -File tools\acceptance\windows\Install-App.ps1

python tools/acceptance/legado_acceptance.py doctor
python tools/acceptance/legado_acceptance.py dump --labels-only
```

完整断言流程见 `docs/AI_ACCEPTANCE.md`。

## CLI 摘要

| 命令 | 作用 |
|---|---|
| `doctor` | 输出 adb 路径、设备、API 版本、已装 legado 包、当前焦点、mock server 状态 |
| `dump [--out FILE] [--labels-only]` | 导出 UI 树 JSON（含 text/desc/class/clickable/bounds/center） |
| `screenshot --out FILE` | 截图到本地 PNG |
| `find --text TEXT [--contains]` | 查找节点，返回 JSON 数组；未找到退出码 2 |
| `tap --text TEXT [--contains] [--index N] [--wait SEC]` | 按文本/描述点击 |
| `tap-xy X Y` | 直接按坐标点击（时序敏感场景） |
| `wait-text --text TEXT [--contains] [--timeout SEC]` | 等待文本出现，超时退出码 2 |
| `type --text TEXT` | `adb shell input text` |
| `key --key BACK` | Android keyevent（如 BACK / HOME / ENTER） |
| `swipe X1 Y1 X2 Y2 [--duration MS]` | 滑动 |
| `launch` / `stop` | 启动 / 强制停止 App |
| `logcat --out FILE [--lines N] [--clear]` | 导出 logcat |

## Mock 服务器

- 宿主机：`http://127.0.0.1:8765`；模拟器内：`http://10.0.2.2:8765`
- 测试书：《星海归途》（测试作者）
- 4 个测试源：
  - `a`：12 章「第1章…第12章」，search delay 0.3s
  - `b`：重编号「第101章…第112章」，其中第110章「星辰大海（修订）」，delay 4s
  - `c`：中文数字「第一章…第十章 星辰大海」，缺第 7 章共 9 章，delay 4s
  - `d`：异名「卷一 起风…卷十 远山」共 10 章，delay 0.4s
- 控制/观测端点：`/__health`、`/__reset`、`/__stats`、`/__sources`、`/__config`、`/sources.json`、`/book/<key>`、`/toc/<key>`、`/chapter/<key>/<i>`、`/search/<key>`
- 关键字任意 ASCII（建议 `x`）；`page > 1` 不返回新结果。

启动：`python tools/acceptance/mock_server/server.py --port 8765`（或 `Start-MockServer.ps1`）。重新生成书源：`python tools/acceptance/mock_server/server.py --write-sources`。

## 环境依赖

- Windows + PowerShell 7（`pwsh`）
- Python 3.12+
- JDK 21、Android SDK（platform-tools、emulator、system-image；需设置 `ANDROID_HOME` 或使用 `%LOCALAPPDATA%\Android\Sdk`）
- AVD `legado_test36`（Android 16 / API 36，x86_64）。如需自行创建：`avdmanager create avd -n legado_test36 -k "system-images;android-36;google_apis;x86_64" -d pixel_7`
- 包名 `io.legato.kazusa.debug`；设备分辨率按 1080×2400 编写，不同分辨率请以 `dump` 为准

环境变量 `JAVA_HOME` / `ANDROID_HOME` 未设置时脚本会尝试常见默认路径，其他机器请自行设置。