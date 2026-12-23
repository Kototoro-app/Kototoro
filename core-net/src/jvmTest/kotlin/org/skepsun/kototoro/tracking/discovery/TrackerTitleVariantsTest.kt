package org.skepsun.kototoro.tracking.discovery

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TrackerTitleVariantsTest {
    @Test fun matchingKeepsCanonicalTitleFirstRegardlessOfVariants() {
        val item = TrackingMetadata(
            service = 2, remoteId = 1, title = "Shingeki no Kyojin",
            alternateTitles = listOf("進撃の巨人", "Attack on Titan", "Shingeki no Kyojin"),
            titleVariants = mapOf("en" to "Attack on Titan"), url = "", mediaKind = "VIDEO",
        )
        assertEquals("Attack on Titan", item.titleVariants["en"])
        assertEquals(listOf("Shingeki no Kyojin", "進撃の巨人"), item.matchingTitles.take(2))
        assertEquals(item.copy(titleVariants = emptyMap()).matchingTitles, item.matchingTitles)
    }

    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun variants(site: Int, s: String) = trackerTitleVariants(site, json(s))

    @Test fun allCatalogsUseExplicitLanguageOrRoleOnly() {
        assertEquals(mapOf("ru" to "R", "en" to "E", "ja" to "J"), variants(1,
            """{"name":"Unlabelled","russian":"R","english":["E"],"japanese":["J"]}"""))
        assertEquals(mapOf("en" to "E","native" to "N","romaji" to "R"), variants(2,
            """{"title":{"english":"E","native":"N","romaji":"R","userPreferred":"P"}}"""))
        assertEquals(mapOf("en" to "E","ja" to "J"), variants(3,
            """{"alternative_titles":{"en":"E","ja":"J","synonyms":["This looks English"]}}"""))
        assertEquals(mapOf("romaji" to "R","ja-jp" to "J","en-us" to "E"),variants(4,
            """{"attributes":{"titles":{"en_jp":"R","ja_jp":"J","en_us":"E"}}}"""))
        assertEquals(mapOf("native" to "N","zh" to "C"),variants(5,"""{"name":"N","name_cn":"C"}"""))
        assertTrue(variants(6,"""{"title":"D","associated":[{"title":"日本語"}]}""").isEmpty())
        assertEquals(mapOf("en" to "E","native" to "N","romaji" to "R"),variants(7,
            """{"en_title":"E","title_romaji":"R","alt_titles":[{"lang":12,"name":"Unlabelled"},{"type":"original","name":"N"}]}"""))
        assertEquals("Search English",variants(7,"""{"title_en":"Search English"}""")["en"])
        val mb=variants(8,"""{"original_language":"ko","titles":[{"language":"ko-Latn","title":"K romanized"},
            {"language":"ko","title":"Primary","is_primary":true},{"language":"ko","title":"Other"},
            {"language":"zh-Hant","title":"繁體"},{"language":"ja-Latn","title":"Romaji"}]}""")
        assertEquals("Primary",mb["native"]); assertEquals("Romaji",mb["romaji"]); assertEquals("繁體",mb["zh-hant"])
        assertNull(variants(8,"""{"original_language":"ja","titles":[{"language":"ja-Latn","title":"R"}]}""")["native"])
        assertEquals("主原題", variants(8, """{"titles":[
            {"language":"ja-Latn","traits":["native"],"is_primary":true,"title":"Romaji"},
            {"language":"ja","traits":["native"],"title":"旧題"},
            {"language":"ja","traits":["native"],"is_primary":true,"title":"主原題"}]}""")["native"])
        assertNull(variants(7, """{"alt_titles":[{"type":"original","name":"One"},{"type":"original","name":"Two"}]}""")["native"])
        assertEquals(mapOf("native" to "K","ko" to "K","en-us" to "E"),variants(9,
            """{"original_language":"ko","original_name":"K","translations":{"translations":[
            {"iso_639_1":"en","iso_3166_1":"US","data":{"name":"E"}}]}}"""))
        assertEquals(mapOf("native" to "N"),variants(10,"""{"original_title":"N","aka":["English?"]}"""))
    }

    @Test fun publicSearchPreservesCanonicalTitleIdentityAndAliases() = runTest {
        HttpClient(MockEngine {
            respond("""{"data":{"Page":{"pageInfo":{"hasNextPage":false},"media":[{"id":123,"type":"ANIME","format":"TV",
                "title":{"userPreferred":"Default","native":"原作","english":"English","romaji":"Romaji"}}]}}}""")
        }).use { client ->
            val item = PublicTrackingApi(client).searchPage(PublicTrackingSite.ANILIST, "sample", "VIDEO").items.single()
            assertEquals("Default",item.title); assertEquals(123L,item.remoteId)
            assertEquals(listOf("原作","English"),item.alternateTitles)
            assertEquals(mapOf("en" to "English","native" to "原作","romaji" to "Romaji"),item.titleVariants)
        }
    }

    @Test fun tmdbPageKeepsBaseIdentityAndOverviewAndNeverRequestsEachPoster() = runTest {
        val base=json("""{"results":[{"id":1,"media_type":"movie","title":"默认","overview":"简介","original_language":"ja","original_title":"原作"},
                         {"id":1,"media_type":"tv","name":"原剧"},{"id":2,"media_type":"movie","title":"未翻译","original_title":"原名","original_language":"ja"}]}""")
        val en=json("""{"results":[{"id":1,"media_type":"tv","name":"Show"},{"id":2,"media_type":"movie","title":"原名"},
            {"id":1,"media_type":"movie","title":"Movie","overview":"Do not replace"}]}""")
        val calls=mutableListOf<String>()
        val result=tmdbTitlePage("zh-CN","en-US"){ calls+=it;if(it=="zh-CN")base else en }.arr("results")
        assertEquals(listOf("zh-CN","en-US"),calls)
        assertEquals("简介",result[0].jsonObject.str("overview"));assertEquals("默认",result[0].jsonObject.str("title"))
        assertEquals("Movie",trackerTitleVariants(9,result[0].jsonObject)["en-us"])
        assertEquals("Show",trackerTitleVariants(9,result[1].jsonObject)["en-us"])
        assertNull(trackerTitleVariants(9,result[2].jsonObject)["en-us"])
        assertEquals(base,tmdbTitlePage("zh-CN","en-US"){if (it=="en-US") error("rate limited") else base})
        var count=0;assertEquals(base,tmdbTitlePage("zh-CN",null){count++;base});assertEquals(1,count)
        var cancelled=false
        try {tmdbTitlePage("zh-CN","en-US"){if (it=="en-US")throw CancellationException() else base}}
        catch (_: CancellationException){cancelled=true};assertTrue(cancelled)
    }
}
