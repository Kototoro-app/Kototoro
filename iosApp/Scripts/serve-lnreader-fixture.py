#!/usr/bin/env python3
"""Local LNReader fixture: a repository index, a plugin bundle, and the novel site it parses.

Run this on the host; the iOS simulator shares loopback. The plugin exercises the real bridge:
popularNovels renders through `fetchViaWebview` (whose page sets a cookie), and parseNovel follows
a redirect while checking the final URL and sending the cookie the web view obtained.
"""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

PORT = 8791
BASE = f"http://127.0.0.1:{PORT}"
SITE = f"{BASE}/site/"

PLUGIN = r"""
"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
var cheerio_1 = require("cheerio");
var fetch_1 = require("@libs/fetch");
var storage_1 = require("@libs/storage");
class FixtureNovels {
    constructor() {
        this.id = "fixture.novels";
        this.name = "Fixture Novels";
        this.site = "__SITE__";
        this.version = "1.2.3";
        this.pluginSettings = {
            marker: { label: "Show marker", type: "Switch", value: false },
            greeting: { label: "Greeting", type: "Text", value: "Hello" },
            mode: { label: "Mode", type: "Select", value: "alpha",
                    options: [{ label: "Alpha", value: "alpha" }, { label: "Beta", value: "beta" }] },
            tags: { label: "Tags", type: "CheckboxGroup", value: ["one"],
                    options: [{ label: "One", value: "one" }, { label: "Two", value: "two" }] }
        };
    }
    async popularNovels(page) {
        const res = await (0, fetch_1.fetchViaWebview)(this.site + "rendered?page=" + page, {
            waitForSelector: ".ready", timeoutMs: 8000, settleMs: 50,
        });
        if (!res.ok || !res.html) throw new Error("webview failed: " + JSON.stringify(res));
        const $ = (0, cheerio_1.load)(res.html);
        const marker = storage_1.storage.get("marker");
        const suffix = marker
            ? " [" + storage_1.storage.get("greeting") + "|" + storage_1.storage.get("mode") + "|" +
              (storage_1.storage.get("tags") || []).join("+") + "]"
            : "";
        const novels = [];
        $(".novel").each((i, el) => {
            const a = $(el).find("a.title");
            novels.push({ name: a.text().trim() + suffix, path: a.attr("href"), cover: "" });
        });
        return novels;
    }
    async searchNovels() { return []; }
    async parseNovel(path) {
        const res = await (0, fetch_1.fetchApi)(this.site + "redirect?to=" + encodeURIComponent(path));
        if (!res.redirected) throw new Error("request was not redirected");
        if (res.url !== this.site + path) throw new Error("wrong final url: " + res.url);
        if (!res.ok) throw new Error("details " + res.status + ": " + (await res.text()));
        const html = await res.text();
        const $ = (0, cheerio_1.load)(html);
        return {
            path: path,
            name: $("h1").text().trim(),
            cover: "",
            author: $(".author").text().trim(),
            summary: $(".summary").text().trim(),
            genres: "",
            status: "Ongoing",
            totalPages: 1,
            chapters: $(".chapters li a").map((i, el) => ({ name: $(el).text().trim(), path: $(el).attr("href") })).get(),
        };
    }
    async parsePage() { return { chapters: [] }; }
    async parseChapter(chapterPath) {
        const res = await (0, fetch_1.fetchApi)(this.site + chapterPath);
        if (!res.ok) throw new Error("chapter " + res.status + ": " + (await res.text()));
        const body = await res.text();
        const $ = (0, cheerio_1.load)(body);
        $("#content .ads").remove();
        return $("#content").html();
    }
}
exports.default = new FixtureNovels();
""".replace("__SITE__", SITE)


def html_page(title, body):
    return f"<!doctype html><html><head><meta charset=\"utf-8\"><title>{title}</title></head><body>{body}</body></html>"


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        print("lnreader-fixture:", fmt % args, flush=True)

    def send_text(self, status, body, content_type="text/html; charset=utf-8", headers=()):
        data = body.encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        for name, value in headers:
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        parsed = urlsplit(self.path)
        path = parsed.path
        query = parse_qs(parsed.query)
        if path == "/plugins.min.json":
            index = [{
                "id": "fixture.novels", "name": "Fixture Novels", "site": SITE, "lang": "en",
                "version": "1.2.3", "url": f"{BASE}/plugin.js", "iconUrl": "",
            }]
            self.send_text(200, json.dumps(index, ensure_ascii=False), "application/json")
        elif path == "/plugin.js":
            self.send_text(200, PLUGIN, "application/javascript; charset=utf-8")
        elif path == "/site/rendered":
            page = int(query.get("page", ["1"])[0])
            body = (
                '<div class="ready">ready</div>'
                f'<div class="novel"><a class="title" href="novel/first">First Tale (WebView) p{page}</a></div>'
            )
            self.send_text(200, html_page("Rendered", body),
                           headers=[("Set-Cookie", "fixture_rendered=1; Path=/site; HttpOnly")])
        elif path == "/site/redirect":
            target = query.get("to", ["novel/first"])[0].lstrip("/")
            self.send_response(302)
            self.send_header("Location", SITE + target)
            self.send_header("Content-Length", "0")
            self.end_headers()
        elif path == "/site/novel/first":
            cookie = self.headers.get("Cookie", "")
            if "fixture_rendered=1" not in cookie:
                self.send_text(403, "missing the web view cookie", "text/plain; charset=utf-8")
                return
            body = (
                "<h1>First Tale</h1><span class=\"author\">Ann Author</span>"
                "<p class=\"summary\">A fixture novel reached through a redirect.</p>"
                "<ul class=\"chapters\">"
                '<li><a href="novel/first/1">Chapter One</a></li>'
                '<li><a href="novel/first/2">Chapter Two</a></li>'
                "</ul>"
            )
            self.send_text(200, html_page("First Tale", body))
        elif path == "/site/novel/first/1":
            body = (
                '<div id="content"><p>It was a dark night.</p>'
                '<div class="ads">BUY</div><p>The end.</p></div>'
            )
            self.send_text(200, html_page("Chapter One", body))
        elif path == "/__alive":
            self.send_text(200, "ok", "text/plain; charset=utf-8")
        else:
            self.send_text(404, "not found", "text/plain; charset=utf-8")


def main():
    server = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    print(f"LNReader fixture: {BASE}/plugins.min.json", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
