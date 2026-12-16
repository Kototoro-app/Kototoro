# iOS tracker article support

The work-details community reader opens text already returned by the tracker adapter. It does not
request websites for missing articles, store a new copy of provider content, load body images, or
interpret provider HTML, scripts, style, iframes, or embeds. It preserves a provider's original
web link when available. A preview or body above the 64,000-character budget is not called a
complete article. Comments and replies stay in their original section.

| Provider | Native text available | Limitation |
| --- | --- | --- |
| AniList | Full review and forum-thread Markdown, including opt-in spoiler reveal | [Review GraphQL data](https://anilist.gitbook.io/anilist-apiv2-docs/docs/reference/object/review); uses the existing GQL response, not HTML |
| TMDB | Full review content in native Markdown renderer | [Movie Reviews](https://developer.themoviedb.org/reference/movie-reviews), [TV Reviews](https://developer.themoviedb.org/reference/tv-series-reviews); existing configured client |
| MyAnimeList | Review body from the existing Jikan adapter; marked spoilers stay hidden in iOS | [Jikan v4 documentation](https://docs.api.jikan.moe/); not a MAL-official reviews API |
| Kitsu | Full review source rendered as Markdown; marked spoilers stay hidden; reactions are plain text | [Kitsu review model](https://github.com/hummingbird-me/kitsu-server/blob/master/app/models/review.rb) and [inline formatting pipeline](https://github.com/hummingbird-me/kitsu-server/blob/master/app/pipelines/inline_pipeline.rb); generated HTML is not used |
| Shikimori | Canonical author-written BBCode from topics; native basic formatting and spoiler reveal | [Official topics controller](https://github.com/shikimori/shikimori/blob/master/app/controllers/api/v1/topics_controller.rb) and [serialization](https://github.com/shikimori/shikimori/blob/master/app/serializers/topic_serializer.rb). Public typed review topics were observed to be linked to a Review, not directly to a work. Work-specific review discovery is not verified; do not add a scan of the global forum or treat generated HTML as a review body |
| MangaUpdates | Full discussion content from the existing public series comments/search endpoint; native BBCode subset | Live response contains subject, content, and nested author data, but no original per-comment web URL was provided; no link is guessed |
| Bangumi | Work-page short comments and review previews; native public blog reader on demand | The [public OpenAPI](https://bangumi.github.io/api/) does not expose full review bodies. Fetch only the selected public blog page, render its article paragraphs and supported Bangumi CDN images, and retain the original link as fallback |
| Douban | Existing comments as plain text when long | Its existing adapter gets reviews as abstract plus link; link to the original |
| SIMKL | No article body currently available in the iOS adapter | No verified public work-specific review text contract used; catalog/scoring do not imply a review interface |
| MangaBaka | No review/comment resources in service's public contract | [Published OpenAPI](https://mangabaka.org/api.json); iOS catalog integration is a separate change |

Work details are the scope of this matrix. Browse community feeds, Nostr, and posting integrations are
separate flows and do not change.
