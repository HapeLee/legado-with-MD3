# Legado Mind（阅读 Mind）

<p align="left">
  <a href="https://github.com/PingLabX/legado-mind">简体中文</a> ｜
  <a href="https://github.com/PingLabX/legado-mind/blob/dev/3.26.34/English.md">English</a>
</p>

## 📖 介绍

**Legado Mind（阅读 Mind）** 是基于开源项目 [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)（Release `3.26.34`）维护的个人分支版本，聚焦于**阅读过程中的 AI 深度辅助体验**，同时使用独立应用包名（`io.legato.kazusa.mind`），可与原版软件完全共存、互不覆盖。

---

## ✨ 分支新增与增强特性

在继承 `legado-with-MD3` 现代 Material Design 3 / Jetpack Compose 阅读体验的基础上，本分支重点增强了阅读页 AI 交互：

* **半透明可拖动 AI 悬浮球：** 阅读小说时一键展开快捷 AI 菜单；平时半透明不遮挡正文，支持全屏拖拽、松手自动吸附左右边并记忆位置，在菜单/搜索/划词/弹窗出现时自动隐藏避让（可在阅读「更多设置」或快捷菜单中随时开关）。
* **5 项阅读高频 AI 快捷能力：**
  * **章节梗概**：流式提炼当前章核心剧情与悬念，结果自动本地缓存。
  * **前情回顾**：自动汇总前最多 5 章内容（优先复用已缓存梗概），快速找回剧情脉络且不剧透后续。
  * **本章人物**：结合当前章与前章上下文梳理出场人物、身份定位、人物关系与本章动向。
  * **伏笔与细节解析**：挖掘本章暗线、伏笔呼应、潜台词与后续看点，明确区分事实与推测。
  * **问 AI**：自动携带当前书名与章节上下文进入 AI 对话，随时自由追问。
* **提示词开箱即用且可自定义：** 以上功能均内置高质量默认提示词，点击即用；同时可在 **我的 → AI 配置 → 提示词设置** 中自由编辑、单条重置或全部恢复默认。
* **结果弹窗增强：** 统一支持深度思考档位切换、一键复制、绕过缓存重新生成以及一键转入 AI 对话继续追问。
* **独立共存与干净隐私：** 使用独立包名 `io.legato.kazusa.mind` 与独立应用名「阅读 Mind」，版本检查指向 `PingLabX/legado-mind`，并移除了上游的第三方统计配置。

---

## 🛠️ 基础核心功能

1. **多格式支持：** 支持本地 TXT、EPUB 等多种格式阅读与智能扫描。
2. **高度自定义：** 切换字体、背景、行距、段距、加粗、简繁转换、多套 UI 引擎与主题配色。
3. **净化替换：** 强大的内容替换、规则净化与正文编辑能力。
4. **多种翻页模式：** 覆盖、仿真、滑动、滚动等模式随心切换，支持听书与漫画阅读。
5. **完全开源：** 无广告，数据保存在本地，支持 WebDAV 自主备份与同步。

---

## 从源码构建

首次检出后运行 `git submodule update --init modules/miuix modules/coui modules/mochi`。使用 JDK 21、在 `local.properties` 配置 `sdk.dir` 或设置 `ANDROID_HOME`，安装 Android 36、37.0、37.2 平台后准备 UI 子模块本地产物：

```shell
python scripts/prepare-ui-forks.py
```

随后可运行 Gradle 编译基础版（`appCore`）：

```shell
./gradlew :app:assembleAppCoreDebug
./gradlew :app:assembleAppCoreRelease
```

---

## 📦 版本发布

* **项目仓库：** [PingLabX/legado-mind](https://github.com/PingLabX/legado-mind)
* **版本下载：** [GitHub Releases](https://github.com/PingLabX/legado-mind/releases)

---

## ❤️ 致谢

本项目基于并衷心感谢以下优秀开源项目：

* [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3)（本分支直接上游，提供现代 Compose / MD3 阅读器架构与 AI 基础框架）
* [gedoor/legado](https://github.com/gedoor/legado)（开源阅读 Legado 原项目）
* [Luoyacheng/legado](https://github.com/Luoyacheng/legado) / [rimvoid/legado](https://github.com/rimvoid/legado)
* [ItosEO/COUI-Kit](https://github.com/ItosEO/COUI-Kit) / [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) / [feice11/mochi-compose](https://github.com/feice11/mochi-compose)
* [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) / [komikku-app/komikku](https://github.com/komikku-app/komikku) / [jordond/MaterialKolor](https://github.com/jordond/MaterialKolor)
* 以及所有为开源阅读社区贡献力量的开发者们。

## ⚠️ 免责声明

本软件为开源、可配置的本地化阅读与网页内容浏览工具，默认不内置任何第三方网站内容、书籍资源或解析规则。用户自行配置书源、导入本地文件或配置第三方 AI 模型服务所产生的一切行为与责任由用户自行承担。
