package org.skepsun.kototoro.lnreader

/** The engine under test: QuickJS on the JVM (Android's engine), JavaScriptCore on iOS. */
expect fun createTestEngine(): LNReaderJsEngine

/** Runs [block] to completion on real dispatchers (plugin fetches finish on other threads). */
expect fun runBlockingTest(block: suspend () -> Unit)

const val FIXTURE_SITE = "https://novels.example/"

/**
 * A plugin in the shape the LNReader repository ships (CommonJS output of TypeScript): cheerio, `@libs/fetch`,
 * `@libs/storage`, filter inputs, a POST search, a chapter list paged through `parsePage`, and image headers.
 */
val FIXTURE_PLUGIN = """
"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
var cheerio_1 = require("cheerio");
var fetch_1 = require("@libs/fetch");
var storage_1 = require("@libs/storage");
var filterInputs_1 = require("@libs/filterInputs");
var novelStatus_1 = require("@libs/novelStatus");
class FixturePlugin {
    constructor() {
        this.id = "fixture.novels";
        this.name = "Fixture Novels";
        this.icon = "src/en/fixture/icon.png";
        this.site = "$FIXTURE_SITE";
        this.version = "1.2.3";
        this.imageRequestInit = { headers: { referrer: "$FIXTURE_SITE" } };
        this.filters = {
            genre: {
                label: "Genre",
                type: filterInputs_1.FilterTypes.Picker,
                value: "",
                options: [{ label: "All", value: "" }, { label: "Fantasy", value: "fantasy" }],
            },
        };
    }
    async popularNovels(page, { filters }) {
        var visits = (storage_1.storage.get("visits") || 0) + 1;
        storage_1.storage.set("visits", visits);
        const body = await (0, fetch_1.fetchApi)(this.site + "novels?page=" + page + "&genre=" + filters.genre.value)
            .then(r => r.text());
        const ${'$'} = (0, cheerio_1.load)(body);
        const novels = [];
        ${'$'}(".novel").each((i, el) => {
            const a = ${'$'}(el).find("a.title");
            novels.push({ name: a.text().trim(), path: a.attr("href"), cover: ${'$'}(el).find("img").attr("src") });
        });
        return novels;
    }
    async searchNovels(term, page) {
        const params = new URLSearchParams();
        params.append("q", term);
        params.append("page", String(page));
        const res = await (0, fetch_1.fetchApi)(this.site + "search", { method: "POST", body: params });
        const data = await res.json();
        return data.results.map(r => ({ name: r.title, path: "novel/" + r.slug, cover: r.image }));
    }
    async parseNovel(path) {
        const html = await (0, fetch_1.fetchText)(this.site + path);
        const ${'$'} = (0, cheerio_1.load)(html);
        const novel = {
            path: path,
            name: ${'$'}("h1").text().trim(),
            cover: ${'$'}(".cover img").attr("src"),
            author: ${'$'}(".author").text().trim(),
            summary: ${'$'}(".summary").text().trim(),
            genres: ${'$'}(".genres a").map((i, el) => ${'$'}(el).text()).get().join(","),
            status: novelStatus_1.NovelStatus.Ongoing,
            totalPages: parseInt(${'$'}(".chapters").attr("data-pages") || "1", 10),
            chapters: [],
        };
        if (novel.totalPages <= 1) {
            novel.chapters = ${'$'}(".chapters li a").map((i, el) => ({ name: ${'$'}(el).text(), path: ${'$'}(el).attr("href") })).get();
        }
        return novel;
    }
    async parsePage(novelPath, page) {
        const html = await (0, fetch_1.fetchText)(this.site + novelPath + "?page=" + page);
        const ${'$'} = (0, cheerio_1.load)(html);
        const chapters = ${'$'}(".chapters li a").map((i, el) => ({ name: ${'$'}(el).text(), path: ${'$'}(el).attr("href") })).get();
        return { chapters: chapters };
    }
    async parseChapter(chapterPath) {
        const body = await (0, fetch_1.fetchApi)(this.site + chapterPath).then(r => r.text());
        const ${'$'} = (0, cheerio_1.load)(body);
        ${'$'}("#content .ads").remove();
        return ${'$'}("#content").html();
    }
    resolveUrl(path, isNovel) {
        return this.site + path;
    }
}
exports.default = new FixturePlugin();
""".trimIndent()

class FakeHttp(private val pages: Map<String, String>) : LNReaderHttp {
    val requests = mutableListOf<LNReaderHttpRequest>()

    override suspend fun execute(request: LNReaderHttpRequest): LNReaderHttpResponse {
        requests += request
        val body = pages[request.url]
        val contentType = if (request.url.endsWith("/search")) "application/json" else "text/html; charset=utf-8"
        return LNReaderHttpResponse(
            status = if (body == null) 404 else 200,
            statusText = if (body == null) "Not Found" else "OK",
            finalUrl = request.url,
            headers = listOf("Content-Type" to contentType),
            body = (body ?: "missing").encodeToByteArray(),
        )
    }

    override fun decode(bytes: ByteArray, charset: String): String? = null
}

val FIXTURE_PAGES = mapOf(
    "${FIXTURE_SITE}novels?page=1&genre=" to """
        <div class="novel"><a class="title" href="novel/first">First Tale</a><img src="https://img.example/1.jpg"></div>
        <div class="novel"><a class="title" href="novel/second">Second Tale</a><img src="https://img.example/2.jpg"></div>
    """.trimIndent(),
    "${FIXTURE_SITE}novels?page=2&genre=fantasy" to """
        <div class="novel"><a class="title" href="novel/dragon">Dragon Road</a><img src="https://img.example/3.jpg"></div>
    """.trimIndent(),
    "${FIXTURE_SITE}search" to """{"results":[{"title":"Found Tale","slug":"found","image":"https://img.example/f.jpg"}]}""",
    "${FIXTURE_SITE}novel/first" to """
        <h1> First Tale </h1><div class="cover"><img src="https://img.example/1-large.jpg"></div>
        <span class="author">Ann Author</span><p class="summary">A summary.</p>
        <div class="genres"><a>Fantasy</a><a>Drama</a></div>
        <ul class="chapters"><li><a href="novel/first/1">Chapter One</a></li><li><a href="novel/first/2">Chapter Two</a></li></ul>
    """.trimIndent(),
    "${FIXTURE_SITE}novel/second" to """
        <h1>Second Tale</h1><ul class="chapters" data-pages="2"></ul>
    """.trimIndent(),
    "${FIXTURE_SITE}novel/second?page=1" to """<ul class="chapters"><li><a href="novel/second/1">S1</a></li></ul>""",
    "${FIXTURE_SITE}novel/second?page=2" to """<ul class="chapters"><li><a href="novel/second/2">S2</a></li></ul>""",
    "${FIXTURE_SITE}novel/first/1" to """
        <div id="content"><p>It was a dark night.</p><div class="ads">BUY</div><p>The end.</p></div>
    """.trimIndent(),
)
