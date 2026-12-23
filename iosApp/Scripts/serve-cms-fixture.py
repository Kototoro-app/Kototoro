#!/usr/bin/env python3
"""Local Apple CMS (MacCMS v10 JSON) fixture for the iOS video XCTest.

Generates two short HLS episodes and a cover with ffmpeg under ignored iosApp/build/cms-fixture, then serves the
CMS API on 127.0.0.1:8765 until interrupted. The simulator shares the host network, so the app imports
http://127.0.0.1:8765/api.php/provide/vod/ like any other site. Nothing is downloaded or written outside build/.
"""
import datetime
import http.server
import json
import pathlib
import shutil
import subprocess
import sys
import urllib.parse
import zlib

PORT = 8765
ROOT = pathlib.Path(__file__).resolve().parents[1] / "build" / "cms-fixture"
BASE = f"http://127.0.0.1:{PORT}"


def generate():
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        sys.exit("ffmpeg is required to generate the HLS fixture")
    for episode, tone, duration in (("ep1", 440, 12), ("ep2", 660, 12), ("track-video", 440, 60)):
        target = ROOT / "media" / episode
        if (target / "index.m3u8").exists():
            continue
        target.mkdir(parents=True, exist_ok=True)
        subprocess.run([
            ffmpeg, "-loglevel", "error", "-y",
            "-f", "lavfi", "-i", f"testsrc2=size=640x360:rate=25:duration={duration}",
            "-f", "lavfi", "-i", f"sine=frequency={tone}:duration={duration}",
            "-c:v", "libx264", "-pix_fmt", "yuv420p", "-profile:v", "main", "-c:a", "aac", "-shortest",
            "-hls_time", "4", "-hls_playlist_type", "vod",
            "-hls_segment_filename", str(target / "seg%02d.ts"), str(target / "index.m3u8"),
        ], check=True)
    # A separate master playlist exercises media selection without changing the download fixture.
    tracks = ROOT / "media" / "tracks"
    tracks.mkdir(parents=True, exist_ok=True)
    (tracks / "captions.vtt").write_text("WEBVTT\n\n00:00:00.000 --> 00:01:00.000\nFixture subtitles\n")
    (tracks / "captions.m3u8").write_text(
        "#EXTM3U\n#EXT-X-TARGETDURATION:60\n#EXT-X-PLAYLIST-TYPE:VOD\n"
        "#EXTINF:60.0,\ncaptions.vtt\n#EXT-X-ENDLIST\n"
    )
    languages = ("en", "fr", "de", "es", "it", "ja", "ko", "pt")
    renditions = [
        f'#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="{lang}",LANGUAGE="{lang}",'
        'DEFAULT=NO,AUTOSELECT=YES,URI="captions.m3u8"' for lang in languages
    ]
    (tracks / "index.m3u8").write_text("\n".join([
        "#EXTM3U", *renditions,
        '#EXT-X-STREAM-INF:BANDWIDTH=850000,SUBTITLES="subs"',
        "../track-video/index.m3u8", "",
    ]))
    cover = ROOT / "cover.jpg"
    if not cover.exists():
        subprocess.run([ffmpeg, "-loglevel", "error", "-y", "-f", "lavfi", "-i", "testsrc=size=300x450",
                        "-frames:v", "1", str(cover)], check=True)
    # Distinct site identities over the same deterministic API, for source usage and ordering tests.
    (ROOT / "usage-sites.json").write_text(json.dumps(usage_sites(), ensure_ascii=False), encoding="utf-8")


def usage_sites(tag="", wide_grid=False):
    return {"sites": [
        {"key": f"ios_usage_a_{tag}", "name": f"使用排序{tag}甲", "type": 1, "api": f"{BASE}/api.php/provide/vod/"},
        {"key": f"ios_usage_b_{tag}", "name": f"使用排序{tag}乙", "type": 1,
         "api": f"{BASE}{'/change-grid' if wide_grid else ''}/api.php/provide/vod/"},
    ]}


def vod(vod_id, name, type_id, type_name, with_play):
    item = {"vod_id": vod_id, "vod_name": name, "type_id": type_id, "type_name": type_name,
            "vod_pic": "/cover.jpg", "vod_remarks": "全2集", "vod_content": f"<p>{name} 的<b>简介</b></p>"}
    if with_play:
        item["vod_play_from"] = "高清$$$备用"
        item["vod_play_url"] = (
            f"第1集${BASE}/media/ep1/index.m3u8#第2集${BASE}/media/ep2/index.m3u8"
            f"$$$第1集${BASE}/media/tracks/index.m3u8"
        )
    return item


CATALOG = [(101, "测试动画", 2, "动画"), (102, "测试电影", 1, "电影")]
PAGE_TWO_MODE = "off"
# The browse-return suggestions test: several sites per run, each a full list of works only that run has, under a
# category of their own so the test can blacklist what the other fixtures (动画/电影) offer. Only the last run asked
# for answers; sites left over from earlier runs list nothing, so they cannot crowd this run's works out.
BROWSE_RETURN_SITES = 3
BROWSE_RETURN_WORKS = 20
BROWSE_RETURN_TYPE = (9, "回位样本")
BROWSE_RETURN_RUN = None


def browse_return_sites(run):
    return {"sites": [
        {"key": f"browse_return_{run}_{site}", "name": f"回位来源{run}-{site}", "type": 1,
         "api": f"{BASE}/browse-return/{run}/{site}/api.php/provide/vod/"} for site in range(1, BROWSE_RETURN_SITES + 1)
    ]}


def browse_return_catalog(run, site):
    """Works with titles and IDs unique to the run, so nothing an earlier run opened counts as already known."""
    if run != BROWSE_RETURN_RUN or not 1 <= site <= BROWSE_RETURN_SITES:
        return []
    base = (zlib.crc32(run.encode()) % 900_000 + 100_000) * 1000 + site * 100
    type_id, type_name = BROWSE_RETURN_TYPE
    return [(base + i, f"回位{run} {site}-{i:02d}", type_id, type_name) for i in range(1, BROWSE_RETURN_WORKS + 1)]
CALENDAR_REQUESTS = 0


class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, directory=str(ROOT), **kwargs)

    def do_GET(self):
        global PAGE_TWO_MODE, CALENDAR_REQUESTS, BROWSE_RETURN_RUN
        url = urllib.parse.urlsplit(self.path)
        if url.path == "/health":
            return self.reply({"ok": True, "calendarRequests": CALENDAR_REQUESTS})
        if url.path == "/tracking/calendar":
            CALENDAR_REQUESTS += 1
            return self.reply([{"weekday": {"id": day}, "items": [
                self.tracking_work(day * 100 + i, 2, f"周{day}放送 {i}") for i in range(1, 13)
            ]} for day in range(1, 8)])
        if url.path == "/tracking/v0/subjects":
            # Bangumi's month listing of single volumes (new releases): six volumes dated today, one page.
            query = urllib.parse.parse_qs(url.query)
            novel = query.get("cat", [""])[0] == "1002"
            offset = int(query.get("offset", ["0"])[0])
            base_id, title = (4900, "新刊小说") if novel else (3900, "新刊漫画")
            today = datetime.date.today().isoformat()
            volumes = [dict(self.tracking_work(base_id + i, 1, f"{title} {i}"), date=today) for i in range(1, 7)]
            return self.reply({"data": volumes[offset:], "total": len(volumes), "limit": 50, "offset": offset})
        if url.path.startswith("/tracking/v0/subjects/") and url.path.endswith("/subjects"):
            # A volume's related subjects; the fixture's volumes belong to no series.
            return self.reply([])
        if url.path.startswith("/tracking/v0/subjects/"):
            item_id = int(url.path.rsplit("/", 1)[-1])
            return self.reply(self.tracking_work(item_id, 2, f"放送作品 {item_id}"))
        if url.path == "/usage-sites.json":
            params = urllib.parse.parse_qs(url.query)
            return self.reply(usage_sites(params.get("run", [""])[0], params.get("grid") == ["1"]))
        browse_return = url.path.strip("/").split("/")
        if browse_return[0] == "browse-return" and len(browse_return) == 3 and browse_return[2] == "sites.json":
            BROWSE_RETURN_RUN = browse_return[1]
            return self.reply(browse_return_sites(BROWSE_RETURN_RUN))
        if (browse_return[0] == "browse-return" and len(browse_return) == 6 and browse_return[2].isdigit()
                and browse_return[3:] == ["api.php", "provide", "vod"]):
            return self.cms_list(url, browse_return_catalog(browse_return[1], int(browse_return[2])),
                                 [BROWSE_RETURN_TYPE])
        if url.path == "/recommendation-sites.json":
            return self.reply({"sites": [
                {"key": f"recommendation_{i}", "name": f"推荐压力来源 {i}", "type": 1,
                 "api": f"{BASE}/recommendations/{i}/api.php/provide/vod/"} for i in range(256)
            ]})
        if url.path == "/fail-page-2":
            PAGE_TWO_MODE = "fail"
            return self.reply({"ok": True})
        if url.path == "/recover-page-2":
            PAGE_TWO_MODE = "ok"
            return self.reply({"ok": True})
        if (url.path.rstrip("/") in ("/api.php/provide/vod", "/related/api.php/provide/vod", "/binding/api.php/provide/vod",
                                     "/change-grid/api.php/provide/vod")
                or url.path.startswith("/recommendations/") and url.path.rstrip("/").endswith("/api.php/provide/vod")):
            query = urllib.parse.parse_qs(url.query)
            ids = query.get("ids", query.get("id", []))
            words = query.get("wd", [])
            category = query.get("t", [])
            catalog = ([(i, f"测试动画 {i}", 2, "动画") for i in range(101, 121)]
                       if url.path.startswith("/recommendations/") else CATALOG)
            if url.path.startswith("/change-grid/"):
                catalog = [(200 + i, f"测试动画 {i}", 2, "动画") for i in range(1, 9)]
            items = [vod(i, n, t, tn, bool(ids)) for i, n, t, tn in catalog
                     if (not ids or str(i) in ids) and
                     (not words or url.path.startswith("/related/") or words[0] in n) and
                     (not category or str(t) == category[0])]
            if url.path.startswith("/related/"):
                # A shared series remark also matches the runtime's local search filter.
                for item in items:
                    item["vod_remarks"] = "测试动画系列推荐"
            page = int(query.get("pg", ["1"])[0])
            if page == 2 and PAGE_TWO_MODE == "fail":
                self.send_response(503)
                self.end_headers()
                return
            if page == 2 and PAGE_TWO_MODE == "ok":
                PAGE_TWO_MODE = "off"
                items = [vod(103, "第二页动画", 2, "动画", False)]
            elif page > 1:
                items = []
            return self.reply({"code": 1, "msg": "数据列表", "page": page, "pagecount": 1, "total": len(items),
                               "class": [{"type_id": 1, "type_name": "电影"}, {"type_id": 2, "type_name": "动画"}],
                               "list": items})
        return super().do_GET()

    def cms_list(self, url, catalog, classes):
        """One page of a MacCMS list, detail (ids) or search (wd) answer over [catalog]; later pages are empty."""
        query = urllib.parse.parse_qs(url.query)
        ids = query.get("ids", query.get("id", []))
        ids = {part for value in ids for part in value.split(",")}
        words = query.get("wd", [])
        category = query.get("t", [])
        page = int(query.get("pg", ["1"])[0])
        items = [] if page > 1 else [vod(i, n, t, tn, bool(ids)) for i, n, t, tn in catalog
                                     if (not ids or str(i) in ids) and (not words or words[0] in n) and
                                     (not category or str(t) == category[0])]
        return self.reply({"code": 1, "msg": "数据列表", "page": page, "pagecount": 1, "total": len(items),
                           "class": [{"type_id": t, "type_name": n} for t, n in classes], "list": items})

    def do_POST(self):
        if self.path.startswith("/tracking/v0/search/subjects"):
            request = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))))
            filters = request.get("filter", {})
            kind = filters.get("type", [1])[0]
            title = "推荐动画" if kind == 2 else "推荐小说" if "小说" in filters.get("tag", []) else "推荐漫画"
            base_id = 2900 if kind == 2 else 1900 if "小说" in filters.get("tag", []) else 900
            return self.reply({"data": [self.tracking_work(base_id + i, kind, f"{title} {i}") for i in range(1, 13)]})
        self.send_error(404)

    @staticmethod
    def tracking_work(item_id, kind, title):
        return {"id": item_id, "type": kind, "name": title, "name_cn": title,
                "summary": "这是本地推荐测试资料，讲述主角与同伴踏上旅程、相互扶持并探索未知世界的故事。" * 10,
                "images": {"medium": f"{BASE}/cover.jpg", "large": f"{BASE}/cover.jpg"},
                # A week ago, so works stay inside the sites' "recent" windows (new releases: the last 30 days)
                # whatever day the fixture runs; a fixed date fell out of them.
                "rating": {"score": 8.5}, "date": (datetime.date.today() - datetime.timedelta(days=7)).isoformat(),
                "eps": 12,
                "tags": [{"name": "冒险"}, {"name": "奇幻"}], "infobox": [{"key": "导演", "value": "测试导演"}]}

    def reply(self, payload):
        body = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    ROOT.mkdir(parents=True, exist_ok=True)
    generate()
    server = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    print(f"Serving Apple CMS fixture on {BASE}/api.php/provide/vod/", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
