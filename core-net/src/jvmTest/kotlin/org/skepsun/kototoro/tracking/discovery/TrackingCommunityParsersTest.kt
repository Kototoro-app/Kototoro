package org.skepsun.kototoro.tracking.discovery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackingCommunityParsersTest {

    @Test
    fun bangumiParsersKeepMultilineTextAndStopAtTheClosingTag() {
        val html = """
            <div id="entry_list">
              <div class="item">
                <h2 class="title">
                  <a href="/blog/123">Review</a></h2>
                <a href="/user/7">Author</a>
                <div class="content">first
                second</div><div>outside</div>
              </div>
            </div>
            <div id="comment_box"><div data-item-user="7"><a class="l">Author</a>
              <p class="comment">first
              second</p><p>outside</p></div></div>
            <div id="footer"></div>
        """.trimIndent()
        val texts = listOf(
            parseBangumiBlogPage(html, "VIDEO").posts.single().content,
            parseBangumiReviews(html).single().excerpt,
            parseBangumiComments(html).single().content,
        )
        for (text in texts) {
            assertEquals("first second", text.trim().replace(Regex("""\s+"""), " "))
        }
    }

    @Test
    fun parseBangumiCommentsAndReviewsExtractsEntries() {
        val html = """
            <div id="comment_box">
              <div class="item" data-item-user="alice">
                <a class="avatar" href="/user/alice"><span class="avatarNeue" style="background-image:url('//lain.bgm.tv/pic/user/s/000/01/123.jpg')"></span></a>
                <div class="text">
                  <a href="/user/alice" class="l">Alice</a>
                  <span class="starlight stars8"></span>
                  <small class="grey">@ 2026-12-01 12:34</small>
                  <p class="comment">非常好看的一部作品</p>
                </div>
              </div>
            </div>
            <div id="entry_list">
              <div class="item clearit">
                <h2 class="title"><a href="/blog/98765">深度解析与读后感</a></h2>
                <div class="tools"><a href="/user/bob">Bob</a></div>
                <div class="content">这是一篇很长的评测内容。</div>
              </div>
            </div>
            <div id="footer"></div>
        """.trimIndent()

        val comments = parseBangumiComments(html)
        assertEquals(1, comments.size)
        assertEquals("Alice", comments[0].author)
        assertEquals("非常好看的一部作品", comments[0].content)
        assertEquals(8f, comments[0].rating)
        assertEquals("https://lain.bgm.tv/pic/user/s/000/01/123.jpg", comments[0].avatarUrl)

        val reviews = parseBangumiReviews(html)
        assertEquals(1, reviews.size)
        assertEquals("98765", reviews[0].id)
        assertEquals("深度解析与读后感", reviews[0].title)
        assertEquals("Bob", reviews[0].author)
        assertEquals("https://bgm.tv/blog/98765", reviews[0].url)
    }

    @Test
    fun fullReviewPreservesFormattingAndRefusesTruncation() {
        val markdown = "# Heading\n\n> Quote\n\n| First | Second |"
        assertEquals(
            TrackingArticleBody(markdown, TrackingArticleFormat.MARKDOWN),
            completeTrackingArticleBody(markdown, TrackingArticleFormat.MARKDOWN),
        )
        assertEquals(null, completeTrackingArticleBody(" ", TrackingArticleFormat.PLAIN))
        assertEquals(null, completeTrackingArticleBody("a".repeat(64_001), TrackingArticleFormat.MARKDOWN))
        assertEquals("Before ••• middle •••", hideAniListReviewSpoilers("Before ~!reveal!~ middle ~!unclosed"))
    }

    @Test
    fun shikimoriCanonicalTopicKeepsOriginalBodyAndUrl() {
        val topic = Json.parseToJsonElement(
            """
            {
              "id": 123,
              "type": "Topics::EntryTopics::ReviewTopic",
              "linked_type": "Review",
              "linked_id": 12345,
              "url": "https://shikimori.io/animes/19-monster/reviews/12345",
              "body": "First paragraph.\n\n[b]Second paragraph.[/b]",
              "html_body": "<article>Website decorations</article>"
            }
            """.trimIndent(),
        ).jsonObject
        assertTrue(isShikimoriReviewTopic(topic))
        val body = shikimoriArticleBody(topic)
        assertEquals(TrackingArticleFormat.SHIKIMORI_BBCODE, body?.format)
        assertEquals("First paragraph.\n\n[b]Second paragraph.[/b]", body?.text)
        assertEquals("First paragraph.\n\n**Second paragraph.**", shikimoriArticleMarkdown(body!!.text))
        assertEquals("https://shikimori.io/animes/19-monster/reviews/12345", shikimoriTopicUrl(topic))
        val generated = Json.parseToJsonElement(
            """{"id":123,"type":"Topics::NewsTopic","body":"","html_body":"<article>Generated card</article>"}""",
        ).jsonObject
        assertEquals(null, shikimoriArticleBody(generated))
        assertEquals("https://shikimori.io/forum/123", shikimoriTopicUrl(generated))
        assertEquals(false, isShikimoriReviewTopic(generated))
    }

    @Test
    fun shikimoriNativeFormattingMasksNestedSpoilersAndDoesNotLoadMedia() {
        val raw = "[h3]Heading[/h3][quote]Quoted[/quote][list][*][i]Item[/i][/list]" +
            "[anime=19]Monster[/anime] [url=javascript:example]Bad link[/url]" +
            "[img]https://example.com/image.png[/img]" +
            "[spoiler=label]Hidden ||Nested|| still hidden[spoiler]Deeper[/spoiler][/spoiler]" +
            " shown ||also hidden|| [spoiler]Unclosed"
        val markdown = shikimoriArticleMarkdown(raw)
        val preview = hideAniListReviewSpoilers(markdown)
        assertTrue(markdown.contains("### Heading"))
        assertTrue(markdown.contains("> Quoted"))
        assertTrue(markdown.contains("- *Item*"))
        assertTrue(markdown.contains("[Monster](https://shikimori.io/animes/19)"))
        assertTrue(preview.contains("Bad link"))
        assertTrue(preview.contains("shown"))
        assertTrue(shikimoriArticleMarkdown("Before [img]unfinished text").contains("unfinished text"))
        for (notVisible in listOf("javascript:", "example.com", "Hidden", "Nested", "Deeper", "also hidden", "Unclosed")) {
            assertEquals(false, preview.contains(notVisible), notVisible)
        }
    }

    @Test
    fun mangaUpdatesDiscussionKeepsFullBodyAndNestedAuthorWithoutGuessingOriginalUrl() {
        val text = "[b]Detailed review[/b] " + "a long passage ".repeat(30) + "[spoiler]ending[/spoiler]"
        val json = Json.parseToJsonElement(
            """
            {"results":[
              {"record":{"id":11, "subject":"A title","content":"$text",
                "author":{"name":"Display","user_info":{"username":"Handle",
                  "url":"https://www.mangaupdates.com/member/identity",
                  "avatar":{"url":"https://cdn.mangaupdates.com/avatar/example.png"}}},
                "time_added":{"as_rfc3339":"2023-05-08T08:55:34-07:00"}}},
              {"record":{"id":12,"content":"Short comment","author":{"name":"Guest"}}},
              {"record":{"id":13,"content":"Legacy author shape","author":{"username":"Old"}}}
            ]}
            """.trimIndent(),
        ).jsonObject
        val comments = parseMangaUpdatesComments(json)
        assertEquals(listOf("Handle", "Guest", "Old"), comments.map { it.author })
        val first = comments.first()
        assertEquals("A title", first.title)
        assertEquals("2023-05-08", first.postedAt)
        assertEquals("https://cdn.mangaupdates.com/avatar/example.png", first.avatarUrl)
        assertEquals("https://www.mangaupdates.com/member/identity", first.userUrl)
        assertEquals(null, first.url)
        assertEquals(null, first.replyTargetId)
        assertEquals(TrackingArticleBody(text.trim(), TrackingArticleFormat.MANGAUPDATES_BBCODE), first.body)
        assertTrue(first.content.contains("Detailed review"))
        assertEquals(false, first.content.contains("ending"))
    }

    @Test
    fun jikanAndKitsuKeepProviderSpoilerFlagsAndUnrenderedBodies() {
        val jikan = Json.parseToJsonElement(
            """[{"mal_id":123,"review":"I know the ending","is_spoiler":true,"user":{"username":"A"}}]""",
        ).jsonArray
        val kitsu = Json.parseToJsonElement(
            """{"data":[{"id":"42","attributes":{"content":"**Secret**","spoiler":true,"contentFormatted":"<p>Secret</p>"}}]}""",
        ).jsonObject
        val jikanReview = parseJikanReviews(jikan).single()
        val kitsuReview = parseKitsuReviews(kitsu).single()
        assertTrue(jikanReview.isSpoiler)
        assertTrue(kitsuReview.isSpoiler)
        assertEquals(TrackingArticleBody("I know the ending", TrackingArticleFormat.PLAIN), jikanReview.body)
        assertEquals(TrackingArticleBody("**Secret**", TrackingArticleFormat.MARKDOWN), kitsuReview.body)
    }

    @Test
    fun parseKitsuReviewsAndReactionsExtractsAuthors() {
        val reviewsJson = Json.parseToJsonElement(
            """
            {
              "data": [
                {
                  "id": "42",
                  "type": "reviews",
                  "attributes": { "content": "Great pacing\nLoved the art.", "createdAt": "2026-12-01T10:00:00Z", "rating": 18 },
                  "relationships": { "user": { "data": { "type": "users", "id": "u1" } } }
                }
              ],
              "included": [
                { "id": "u1", "type": "users", "attributes": { "name": "KitsuUser", "avatar": { "medium": "https://example.com/a.png" } } }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val reviews = parseKitsuReviews(reviewsJson)
        assertEquals(1, reviews.size)
        assertEquals("KitsuUser", reviews[0].author)
        assertEquals(9f, reviews[0].rating)
        assertTrue(reviews[0].excerpt.contains("Great pacing"))
        assertEquals(TrackingArticleBody("Great pacing\nLoved the art.", TrackingArticleFormat.MARKDOWN), reviews[0].body)

        val reactionsJson = Json.parseToJsonElement(
            """
            {
              "data": [
                {
                  "id": "99",
                  "type": "mediaReactions",
                  "attributes": { "reaction": "Peak fiction!", "createdAt": "2026-12-02T10:00:00Z" },
                  "relationships": { "user": { "data": { "type": "users", "id": "u1" } } }
                }
              ],
              "included": [
                { "id": "u1", "type": "users", "attributes": { "name": "KitsuUser" } }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val comments = parseKitsuReactions(reactionsJson)
        assertEquals(1, comments.size)
        assertEquals("Peak fiction!", comments[0].content)
        assertEquals("KitsuUser", comments[0].author)
    }

    @Test
    fun parseBangumiBlogPageExtractsEntryList() {
        val html = """
            <div id="columnA" class="column column-main"><div id="entry_list" class="entry-list ">
              <div class="item clearit" data-item-user="276758">
                <a href="/blog/383986" title="可嗑" class="avatar"><img src="//lain.bgm.tv/pic/user/s/000/27/67/276758.jpg" /></a>
                <div class="entry">
                  <h2 class="title"><a href="/blog/383986" class="l">可嗑</a></h2>
                  <div class="content"><a href="/blog/383986">这一对好像没成但又好像还能蒸。</a></div>
                  <div class="tools"><a href="/user/276758">UserA</a></div>
                </div>
              </div>
            </div></div><div id="footer"></div>
        """.trimIndent()

        val page = parseBangumiBlogPage(html, "VIDEO")
        assertEquals(1, page.posts.size)
        assertEquals("可嗑", page.posts[0].title)
        assertEquals("UserA", page.posts[0].author)
        assertEquals("https://bgm.tv/blog/383986", page.posts[0].url)
        assertTrue(page.posts[0].content.contains("这一对好像没成"))
    }
}
