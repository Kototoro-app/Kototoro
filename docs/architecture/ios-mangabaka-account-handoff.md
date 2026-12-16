# iOS MangaBaka account support follow-up

iOS has MangaBaka public lookup and device-local links (service ID 8). The shared account protocol is testable with mock responses, but iOS intentionally does not list MangaBaka on “My accounts” or issue account requests. Android already offers account connection and library/progress updates; neither platform's live authenticated flow is implied by these tests.

## Before enabling

- Obtain a registered **public Native** client ID and its exact iOS redirect. Use the system browser authentication session, PKCE S256, cryptographically random state and verifier. Never reuse Android's redirect without verifying the registered configuration, add a client secret, or offer a PAT workaround in the app. The published API uses `x-api-key` for PATs and reserves that path for scripts acting as their owner.
- Consume an expiring pending state once, verify exact redirect/state/issuer, and exchange only after those checks. Store the identified `TrackingSession` through the iOS account Keychain, not defaults, app configuration or logs. Implement the provider-specific `MangaBakaRotationStore` as a single Keychain record. Durably mark rotation pending before calling the provider, replace the marker with the rotated session before retrying, and require reconnect if the process finds a pending marker. This differs from the current generic tracking refresh path (in-memory update before Swift saves). The ordering is covered by a fake store; native Keychain integration is not yet implemented. Handle provider revocation on explicit disconnect and expose a reconnect path without retrying `invalid_grant`.
- Keep local binding independent from account connection. Opt-in progress writes only a chapter after confirming matching series/user identity and current remote progress. Work still needed before claiming parity: connect the adapter to the live iOS session lifecycle, wire the fixture-tested paginated library and explicit state/rating/note edits to the actual controls, and decide how to create first entries, verify account/refresh/opt-in flows on device. Account writes must remain separate from public community posting; this adapter doesn't claim comment support.
- MangaBaka-original data is CC BY-NC-SA 4.0; upstream source terms still apply. Review both tiers and attribution (including original data sources) before distribution.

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
| MangaBaka | Book search, detail and device-local link; no charts in this implementation | None exposed on iOS until the documented gates are met | Public aggregate score is not a personal rating; no comments/posting wired |

Consult `PublicTrackingSite`, `TrackingSupplementApi`, `TrackingCommunityApi` and `TrackingAccountApi` for the definitive registered adapters. A missing operation is not proof that a provider has no suitable API; inspect its documented contract before adding it.
