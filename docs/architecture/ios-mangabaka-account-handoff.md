# iOS MangaBaka account support follow-up

iOS uses the maintainer-supplied registered **public Native** client with exact `kototoro://mangabaka-auth` callback. Android's registration and implementation are unchanged. The iOS account flow uses the system browser and requires an exact callback destination, issuer, one matching state, and a short-lived in-memory flow with PKCE S256. The Android PAT route is not added to iOS.

- The device-only tracking Keychain slot stores only verified account sessions. For MangaBaka rotation, it is changed to a durable pending marker before exchanging, and the new session is stored before retrying. Pending forces a fresh browser sign-in, including after restart. Other providers keep their existing refresh behavior.
- Explicit account connection does not pair all local titles. Independent local links survive disconnect; MangaBaka account rows are removed before disconnect and across account switching so stale progress cannot sync to a replacement account. Disconnect revokes the known refresh token before clearing Keychain; a failed revoke is reported.
- Collection browsing uses provider pagination and separate manga/novel types. Explicit account link can create the user's remote entry if missing, preserving one already present. Automatic sync only patches chapter on an existing, identity-verified entry, after checking remote progress; status, notes, and ratings are not part of that patch.
- Public community posting and personal scoring are separate. MangaBaka public aggregates are not user ratings, and this integration does not invent a comment posting API.
- No credentials or real account mutations were used to verify the integration. The supplied public client can be checked at the provider sign-in page without logging in.
- MangaBaka-original data is CC BY-NC-SA 4.0; upstream source terms still apply. Review both tiers and attribution before distribution.

Official references: [OAuth](https://mangabaka.org/developers/guides/sign-in-with-oauth), [OAuth reference](https://mangabaka.org/developers/concepts/oauth-reference), [scopes and supported routes](https://mangabaka.org/developers/concepts/oauth-scopes), [licensing/attribution](https://mangabaka.org/developers/concepts/license-and-attribution).

## Existing iOS capabilities from the code (not live-account verification)

| Sites | Public catalog and local link | Account capabilities currently wired | Public community |
|---|---|---|---|
| AniList, Bangumi, Kitsu, Shikimori | Search, detail and native discovery | Account library, score and chapter/episode progress | Read rich supplements; posting is exposed, subject to endpoint/content support |
| MyAnimeList | Search, detail and native discovery | Account library, score and progress | Public reviews; no public posting route wired. Private list comments are not community comments |
| MangaUpdates | Book search, detail and native discovery | Account library, score and chapter progress | Work comments read; no posting route wired |
| SIMKL | Video search, detail and native discovery | Account list, score and watch progress | No work comments/reviews supplement or public posting route wired |
| TMDB | Video search, detail and native discovery | Account watchlist and scores, not episode/film progress | Public film/TV reviews and credits; no posting route wired |
| Douban | Search, detail and native discovery | No account or write capability | Public work comments/reviews and available detail metadata |
| MangaBaka | Book search, detail and device-local link; no charts in this implementation | OAuth account, personal library, explicit status/note/score and opt-in progress | Public aggregate score is not a personal rating; no comments/posting wired |

Consult `PublicTrackingSite`, `TrackingSupplementApi`, `TrackingCommunityApi` and `TrackingAccountApi` for the definitive registered adapters. A missing operation is not proof that a provider has no suitable API; inspect its documented contract before adding it.
