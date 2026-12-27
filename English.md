# Legado Mind

<p align="left">
  <a href="https://github.com/PingLabX/legado-mind">简体中文</a> ｜
  <a href="https://github.com/PingLabX/legado-mind/blob/dev/3.26.34/English.md">English</a>
</p>

---

## 📖 Introduction

**Legado Mind** is an AI-enhanced fork based on [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) (Release `3.26.34`).
It focuses on effortless in-reader AI assistance and uses an independent package ID (`io.legato.kazusa.mind`) so it can coexist side-by-side with the upstream app without overwriting your existing installation or data.

---

## ✨ Fork Highlights

* **Translucent Draggable AI Floating Button:** A subtle floating AI shortcut in the reader that stays translucent while reading, snaps cleanly to the left or right edge with persisted position, and auto-hides whenever reader menus, search bars, text selection menus, or bottom sheets are active.
* **5 One-Tap In-Reader AI Actions:**
  * **Chapter Summary:** Streaming summary of the current chapter with local caching.
  * **Previous Recap:** Recaps up to 5 preceding chapters (reusing cached summaries when available) to refresh your memory without spoiling upcoming events.
  * **Chapter Characters:** Lists characters appearing or mentioned in the current chapter, along with roles, relationships, and chapter actions.
  * **Foreshadowing & Details:** Highlights subtle clues, callbacks, subtext, and potential upcoming developments while separating facts from speculation.
  * **Ask AI:** Opens AI Chat pre-loaded with the current book and chapter context.
* **Built-in & Customizable Prompts:** Works out of the box with curated default prompts, and every task prompt can be customized or reset in **Me → AI Config → Prompt Settings**.
* **Enhanced Result Sheets:** Supports reasoning-level selection, one-tap copy, cache-bypassing regeneration, and continuing the discussion in AI Chat.
* **Independent Updates & Clean Privacy:** In-app update checks point to `PingLabX/legado-mind`, and upstream third-party analytics configuration has been removed.

---

## 📦 Releases & Source

* **Repository:** [PingLabX/legado-mind](https://github.com/PingLabX/legado-mind)
* **Releases:** [GitHub Releases](https://github.com/PingLabX/legado-mind/releases)

---

## ❤️ Acknowledgements

Built upon and grateful to:

* [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) *(direct upstream)*
* [gedoor/legado](https://github.com/gedoor/legado) *(original Legado project)*
* [Luoyacheng/legado](https://github.com/Luoyacheng/legado), [rimvoid/legado](https://github.com/rimvoid/legado), [ItosEO/COUI-Kit](https://github.com/ItosEO/COUI-Kit), [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix), [feice11/mochi-compose](https://github.com/feice11/mochi-compose), [komikku-app/komikku](https://github.com/komikku-app/komikku), and [jordond/MaterialKolor](https://github.com/jordond/MaterialKolor).
