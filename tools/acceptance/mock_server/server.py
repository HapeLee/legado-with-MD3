#!/usr/bin/env python3
"""Local mock Legado book server used by the acceptance suite.

It serves four deterministic book sources (A/B/C/D) plus a tiny control API:
  GET /__stats                     request counters (JSON)
  GET /__reset                     reset counters
  GET /__config?search_delay_b=5   tune artificial delays (seconds)

Run:  python tools/acceptance/mock_server/server.py --port 8765
Android emulator reaches the host through http://10.0.2.2:8765
"""
from __future__ import annotations

import argparse
import json
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE_PORT = 8765
BASE_URL = "http://10.0.2.2:8765"

BOOK_NAME = "星海归途"
AUTHOR = "测试作者"

A_TITLES = [
    "第1章 启程", "第2章 初遇", "第3章 暗流", "第4章 试探",
    "第5章 夜谈", "第6章 风波", "第7章 迷雾", "第8章 抉择",
    "第9章 远行", "第10章 星辰大海", "第11章 归途", "第12章 尾声",
]
B_TITLES = [
    "第101章 启程", "第102章 初遇", "第103章 暗流", "第104章 试探",
    "第105章 夜谈", "第106章 风波", "第107章 迷雾", "第108章 抉择",
    "第109章 远行", "第110章 星辰大海（修订）", "第111章 归途", "第112章 尾声",
]
C_TITLES = [
    "第一章 启程", "第二章 初遇", "第三章 暗流", "第四章 试探",
    "第五章 夜谈", "第六章 风波", "第八章 抉择", "第九章 远行",
    "第十章 星辰大海",
]
D_TITLES = [
    "卷一 起风", "卷二 入城", "卷三 旧友", "卷四 密信",
    "卷五 山雨", "卷六 长夜", "卷七 破晓", "卷八 决断",
    "卷九 启程", "卷十 远山",
]

SOURCES = {
    "a": {
        "name": "测试源A（当前）",
        "titles": A_TITLES,
        "search_delay": 0.3,
    },
    "b": {
        "name": "测试源B（重编号）",
        "titles": B_TITLES,
        "search_delay": 4.0,
    },
    "c": {
        "name": "测试源C（缺章）",
        "titles": C_TITLES,
        "search_delay": 4.0,
    },
    "d": {
        "name": "测试源D（异名）",
        "titles": D_TITLES,
        "search_delay": 0.4,
    },
}

_lock = threading.Lock()
_stats = {"requests": {}, "search": {}, "toc": {}, "content": {}}
_config = {}


def bump(kind: str, key: str) -> None:
    with _lock:
        _stats["requests"][key] = _stats["requests"].get(key, 0) + 1
        _stats[kind][key] = _stats[kind].get(key, 0) + 1


def delay_for(kind: str, key: str) -> float:
    with _lock:
        override = _config.get(f"{kind}_delay_{key}")
        if override is not None:
            return float(override)
        if kind == "search":
            return float(SOURCES[key]["search_delay"])
        if kind == "toc":
            return 0.35
        return 0.05


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # quieter default logging
        print("[mock] %s - %s" % (self.address_string(), fmt % args), flush=True)

    def _send(self, status: int, body: bytes, content_type: str) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _json(self, obj, status: int = 200) -> None:
        self._send(status, json.dumps(obj, ensure_ascii=False).encode("utf-8"),
                   "application/json; charset=utf-8")

    def do_GET(self):  # noqa: N802
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        query = urllib.parse.parse_qs(parsed.query)

        if path == "/__stats":
            with _lock:
                self._json(json.loads(json.dumps(_stats)))
            return
        if path == "/__reset":
            with _lock:
                for k in _stats:
                    _stats[k].clear()
            self._json({"ok": True})
            return
        if path == "/__config":
            with _lock:
                for k, values in query.items():
                    _config[k] = values[0]
                self._json({"ok": True, "config": dict(_config)})
            return
        if path == "/" or path == "/__health":
            html = "<h1>Legado acceptance mock server</h1><p>Book: 星海归途</p>"
            self._send(200, html.encode("utf-8"), "text/html; charset=utf-8")
            return
        if path == "/__sources" or path == "/sources.json":
            self._json(build_book_sources())
            return
        if path == "/cover.png":
            # 1x1 transparent PNG
            png = bytes.fromhex(
                "89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c489"
                "0000000d49444154789c6360000000020001e221bc330000000049454e44ae426082"
            )
            self._send(200, png, "image/png")
            return

        parts = [p for p in path.split("/") if p]
        if len(parts) >= 2 and parts[0] == "search":
            key = parts[1]
            if key not in SOURCES:
                self._json({"error": "unknown source"}, 404)
                return
            bump("search", key)
            time.sleep(delay_for("search", key))
            src = SOURCES[key]
            keyword = (query.get("q") or [""])[0]
            # 故意忽略关键字：任何查询都能命中，方便自动化输入 ASCII 关键字
            books = [{
                "name": BOOK_NAME,
                "author": AUTHOR,
                "intro": f"验收测试小说（{src['name']}，关键词：{keyword}）",
                "coverUrl": f"{BASE_URL}/cover.png",
                "bookUrl": f"{BASE_URL}/book/{key}",
                "lastChapter": src["titles"][-1],
            }]
            self._json({"books": books})
            return

        if len(parts) >= 2 and parts[0] == "book":
            key = parts[1]
            if key not in SOURCES:
                self._json({"error": "unknown source"}, 404)
                return
            src = SOURCES[key]
            self._json({
                "name": BOOK_NAME,
                "author": AUTHOR,
                "intro": f"验收测试小说（{src['name']}），共 {len(src['titles'])} 章",
                "coverUrl": f"{BASE_URL}/cover.png",
                "lastChapter": src["titles"][-1],
                "tocUrl": f"{BASE_URL}/toc/{key}",
            })
            return

        if len(parts) >= 2 and parts[0] == "toc":
            key = parts[1]
            if key not in SOURCES:
                self._json({"error": "unknown source"}, 404)
                return
            bump("toc", key)
            time.sleep(delay_for("toc", key))
            src = SOURCES[key]
            chapters = [{
                "title": title,
                "url": f"{BASE_URL}/chapter/{key}/{i}",
            } for i, title in enumerate(src["titles"])]
            self._json({"chapters": chapters})
            return

        if len(parts) >= 3 and parts[0] == "chapter":
            key = parts[1]
            try:
                index = int(parts[2])
            except ValueError:
                self._json({"error": "bad index"}, 400)
                return
            if key not in SOURCES or not (0 <= index < len(SOURCES[key]["titles"])):
                self._json({"error": "not found"}, 404)
                return
            bump("content", key)
            time.sleep(delay_for("content", key))
            src = SOURCES[key]
            title = src["titles"][index]
            body = (
                f"<div id=\"content\"><p>这是{src['name']}的《{BOOK_NAME}》章节：{title}。</p>"
                f"<p>章节序号：{index + 1}。本段文字用于验收换源后的章节对齐与无缝续读。</p>"
                f"<p>如果切换书源后页面标题与当前章节标题一致，说明标题模糊匹配生效。</p></div>"
            )
            self._send(200, body.encode("utf-8"), "text/html; charset=utf-8")
            return

        self._json({"error": "not found", "path": path}, 404)


def build_book_sources() -> list[dict]:
    rules = []
    for key, src in SOURCES.items():
        rules.append({
            "bookSourceName": src["name"],
            "bookSourceGroup": "验收测试",
            "bookSourceUrl": f"{BASE_URL}/{key}",
            "bookSourceType": 0,
            "enabled": True,
            "enabledExplore": False,
            "searchUrl": f"{BASE_URL}/search/{key}?q={{{{key}}}}&p={{{{page}}}}",
            "ruleSearch": {
                "bookList": "$.books[*]",
                "name": "$.name",
                "author": "$.author",
                "intro": "$.intro",
                "coverUrl": "$.coverUrl",
                "bookUrl": "$.bookUrl",
                "lastChapter": "$.lastChapter",
            },
            "ruleBookInfo": {
                "name": "$.name",
                "author": "$.author",
                "intro": "$.intro",
                "coverUrl": "$.coverUrl",
                "lastChapter": "$.lastChapter",
                "tocUrl": "$.tocUrl",
            },
            "ruleToc": {
                "chapterList": "$.chapters[*]",
                "chapterName": "$.title",
                "chapterUrl": "$.url",
            },
            "ruleContent": {
                "content": "#content@text",
            },
            "respondTime": 15000,
            "weight": 0,
        })
    return rules


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--port", type=int, default=BASE_PORT)
    parser.add_argument("--write-sources", action="store_true",
                        help="write book_sources.json next to this script and exit")
    args = parser.parse_args()
    if args.write_sources:
        out = __import__("pathlib").Path(__file__).with_name("book_sources.json")
        out.write_text(json.dumps(build_book_sources(), ensure_ascii=False, indent=2),
                       encoding="utf-8")
        print(f"wrote {out}")
        return
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print(f"mock server listening on http://127.0.0.1:{args.port} (emulator: http://10.0.2.2:{args.port})",
          flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()