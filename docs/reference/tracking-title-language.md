# Tracker work title display

A device-local preference in tracker settings controls displayed **work titles**, not matching, source-language filters, account preferences, character names or chapter names. The default is unchanged: use that provider's usual title. Other choices are system language, English, native/original, Japanese romaji and Chinese. Explicit user title overrides take precedence. Source metadata remains unchanged unless tracker metadata is already selected.

The display resolver accepts only a labelled translation or an explicit title role. A missing or ambiguous value falls back to the very same provider default, not an arbitrary alias. Chinese honours the app locale's written form where available; other scripts are not transliterated by Kototoro. Some list endpoints return less metadata than a detail endpoint.

| Site | Data available from the adapter's API | Deliberate limitation |
|---|---|---|
| [AniList](https://docs.anilist.co/reference/object/mediatitle) | userPreferred (existing default), english, native, romaji | Does not change the account's title preference. |
| [MyAnimeList](https://myanimelist.net/apiconfig/references/api/v2) | alternative_titles.en and .ja | Japanese is a language, not proof the work was originally Japanese. Synonyms have no language. |
| [Kitsu](https://kitsu.io/api/edge/anime/1) | canonicalTitle and locale-keyed titles, including en, en_jp (romaji), ja_jp | Legacy en_cn / en_kr represent transliterations, not English or Japanese romaji. |
| [Bangumi](https://bangumi.github.io/api/) | name (original), name_cn (Chinese) | Sparse HTML list entries with unlabelled aliases keep their default. |
| [Shikimori](https://shikimori.one/api/doc/1.0/animes/show) | russian and the labelled english / japanese arrays where returned | List endpoints may have fewer fields; synonyms do not supply languages. |
| [SIMKL](https://api.simkl.org/guides/anime) | en_title / title_en, title_romaji and explicit original alt titles | [Trending](https://api.simkl.org/api-reference/trending) may omit romaji. Numeric alt-title language IDs are not interpreted as ISO codes. |
| [MangaBaka](https://mangabaka.org/pages/announcements/15-titles-v2) | titles by BCP 47 tag; primary titles before official/native alternatives. Original language and ja-Latn select native and romaji respectively | [Older payloads](https://mangabaka.org/developers/guides/first-request) with native_title are supported; ko-Latn / zh-Latn are not Japanese romaji. |
| [MangaUpdates](https://mangaupdates.apidocumentation.com/) | Title plus associated titles, without verified language labels | Intentionally default-only. |
| [TMDB](https://developer.themoviedb.org/docs/languages) | Movie/TV original titles, original language and [translations](https://developer.themoviedb.org/reference/movie-translations). List/search pages can return localized titles on request | At most one additional request per opted-in **page**, not per card. Work type and ID must match; the default page's ordering and description are retained. Failure falls back to the default page. |
| Douban (shared public catalogue) | original_title / origin_title where returned | Does not assume the main title or an unlabelled alias is Chinese. No account API added. |

A read-only check of actual responses found `ja` and `ja-Latn` both tagged `native` for MangaBaka's *Frieren* (series 1995). They map to original and romaji respectively. The Kitsu, Shikimori and AniList entries for *Cowboy Bebop* also exposed their documented labelled fields. These are catalogue checks, not authenticated account tests.

The Android account list keeps any labelled names separately from its existing remote title, progress and binding. Existing pre-upgrade previews fall back to their canonical label until the normal account refresh returns those names. No fetch-on-every-row was introduced for translation.

Language selection does not rename library works, change the title a tracker-only details page searches reading sources with, modify a remote account, change a binding ID or change title-matching/duplicate-detection inputs. Reads of old caches and migrated databases remain valid; they initially show the original title. Refresh the tracker data to populate labelled names. Reopen an existing list/detail or refresh if the client materialized a snapshot before a preference change. Desktop stores the preference and applies it to the candidate title in its tracker binding dialog only; its other tracker surfaces still show the provider default, and it does not request localized TMDB pages. This preference does not add new provider services to a client.
