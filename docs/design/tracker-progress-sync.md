# Two-way tracking progress

## Contract

- Only an explicit work binding and a signed-in account with verified read/write support can sync. Search-only links remain available without login. Do not create a remote library entry silently.
- Local reading/watching can advance the linked tracker. Progress from the tracker can update local completion and, when a chapter or episode can be identified safely, offer to continue at the mapped position. Never manufacture page offsets, playback seconds, or completed chapters with unknown numbering.
- Keep the precise per-source resume cursor separate from imported completion. Normal Resume retains the existing behavior. Do not write imported data as a new reading event, fabricate timestamps, or trigger tracker uploads for other sites from that event.
- On first sync with differing values, show both counts and require a choice. After a shared baseline is known, automatically advance an unchanged side only if the other side advanced alone. Concurrent changes, deliberate resets, account switches, missing records, and unverifiable numbering are not automatic writes.
- Keep the baseline per local work, provider, authenticated account, remote item and media/mapping scope. Move it only after agreement is verified. Never reuse a previous account's baseline, recreate a deleted tracker entry automatically, or queue unbounded offline writes.
- For a work bound to multiple sites, local activity may sync to each opted-in site separately. Imported progress is not a broadcast to other providers. Competing remote updates require review instead of choosing the biggest count.
- Modify progress only. Preserve status, score, notes, and other provider fields. Honor per-provider media types, chapter/volume semantics, count-vs-episode-list APIs, rate limits, and unavailable methods. Provider capability is a per-direction/per-media contract, not a blanket Supports Progress flag.
- Keep the automatic sync setting separate from automatic binding suggestions. Provide immediate manual sync and show local vs remote counts, the last outcome, paused/offline state, and unsupported direction in work details. A tracker-side pull can happen on opening a bound work or an explicitly requested refresh; background behavior varies with OS.

## Delivery order

1. Establish the shared reconciliation policy and fixtures. Keep unknown, zero and missing remote entries distinct.
2. Add shared coordination and per-binding state, with origin-aware writes and offline retry. The adapter must validate current account/binding and compare remote state immediately before writing; only promise strong compare-and-set when the provider actually supports it. Keep the existing scrobblers opt-in paths from double-pushing the same event.
3. Integrate Android/TV, iOS and desktop (Windows, macOS, Linux). Reuse Android scrobbler and iOS account adapters where semantics match. Desktop needs verified account entry points and secure credential handling. Roll out one verified provider/media path end-to-end before expanding coverage.
4. Test both directions per platform, including reload/rebind/sign-out, concurrent changes, rejected/ambiguous chapter mapping, repeat retries and coexistence with LAN/Drive without feedback loops. Validate supported provider paths without using a maintainer's real account records as fixtures.

## Current source footholds

- Android: Scrobbler, ScrobblerRepository, and existing provider-specific implementations handle account progress updates. The similarly named SourceTrackerSyncManager is for source-level tracking and is not the tracker-account sync engine.
- iOS: IosTrackingAccounts.syncProgress reads the remote entry as an advance guard and writes local progress to the tracker; it does not apply the tracker progress to the reader. TrackingAccountApi.entry/advance can be reused.
- Desktop: existing tracking-binding/library synchronization is not an authenticated tracker progress adapter. Confirm account UX and provider coverage rather than treating binding replication as two-way progress.

## AniList pilot

The first shared coordinator couples the existing account HTTP client to a local progress-store
contract. The stricter AniList read uses the authenticated Viewer and a concrete media-list entry,
with its progress and update time. It treats null as unknown, verifies the existing entry again
before advancing, and only sends the progress field. AniList does not provide an atomic
compare-and-set here; querying before the write reduces but cannot eliminate the race. Local imports
must go through an atomic compare-and-write without emitting a new reading event. Persisted local
adapters, explicit first-conflict UI, and scheduling are still separate integration work.

The pilot now uses Room v94 for imported completion and reconciliation baselines, kept outside
reading history, reading statistics and Drive/LAN payloads. The stored state is scoped to the
manual binding, authenticated account, remote work, binding date and branch numbering. The pilot
accepts only manga/novel chapters in an explicitly selected branch whose stored order is a
contiguous integer sequence from 1. Unknown numbering, unavailable details, split-book history,
deleted history and stale positions fail closed. A separate video scope supports a manually
bound, finished AniList TV/TV Short anime with a known total of at least two episodes. The
selected local branch must have exactly that total, numbered 1 through N in stored order.
The user confirms it is the same season before every advance. Airing anime, movies, missing
episode totals, season-offset numbering, mismatched counts, and unverified mappings are not
synchronized. The imported count is not a playback event and does not change resume seconds.

### Client pilot behavior

The foreground comparison ships as a default-off experiment on Android/TV, iOS and desktop.
Enable the separate two-way progress switch in settings to show the manual comparison in a
compatible work's tracking panel. Disabling the switch hides the control and rejects new
comparison and confirmation requests without clearing previously imported completion. The
setting does not enable background two-way sync or change existing binding and one-way
report preferences. Progress already sent to a tracker cannot be recalled by disabling it.

The manual action belongs inside the existing tracking-details sheet, not the old metadata save
action. Show it only on opted-in clients for a supported tracker, a signed-in account, and a
compatible manual work binding (see the provider table).
Display the recorded local completion separately from the precise resume position. On first
mismatch or concurrent advancement, offer only an explicitly confirmed forward move, with both
counts visible; cancelling keeps both untouched. A regression/reset is reported without applying it.
The confirmation snapshot includes the exact binding and both observed sides; it expires on change
rather than persisting as a queued write. Desktop always previews a change before writes and
can confirm an exact AniList URL as a local binding. Its account entry point stores its AniList
token separately by profile in Windows Credential Manager, macOS Keychain or Linux Secret Service;
credentials are not included in backups.

### Android reader reports and foreground sync

The old Android reader path sent an absolute chapter count without checking AniList. That
could overwrite a remote count of 12 with 8 when the user resumed an earlier local chapter.
Chapter-derived AniList reports now go through the same process-local lock as foreground sync,
after the history transaction releases Room. They may advance only the exact existing list
entry for the captured token and verified account. The remote count and revision are read
again before the progress-only write, and the local binding is rechecked. Lower, equal, and
unknown counts are not uploaded. The cached count can skip duplicate work but cannot authorize
a write. Explicit numeric progress edits remain separate, and other providers are unchanged.

This does not make the remote operation atomic across devices or add background two-way
sync. Reader reports retain the existing chapter-number calculation. The new foreground
sync still applies its stricter mapping rules and leaves the precise resume position alone.

## Second provider: MyAnimeList

The shared reconciliation layer now distinguishes the signed-in site from the media type.
MAL uses its own baseline/import scope, even if its account ID and catalog ID numerically
match AniList. The mobile tracking sheets and desktop comparison use the same path.
Desktop accepts an existing MAL bearer token and a manually confirmed catalog URL; the token
is stored in a separate per-profile OS credential slot. Desktop does not offer MAL OAuth yet.

| Site | Verified pilot mapping | Comparison | Upload |
| --- | --- | --- | --- |
| AniList | Continuous manga/novel chapters; finished TV/TV Short with equal episode counts | Both directions | Existing behavior; episode advances always need approval |
| MyAnimeList | Continuous manga/novel chapters with matching remote kind; finished TV with equal episode counts | Both directions | Every change needs approval; writes only the count |
| Kitsu | Manga/novel chapters; finished TV with equal episode counts | Both directions | Active list entry, verified cap, below completion; confirmation required |
| Shikimori | Manga/novel chapters; finished TV with equal episode counts | Both directions | Active entry with positive progress, verified cap, below completion; confirmation required |
| Bangumi | Already-aired TV seasons with exact regular-episode numbering and equal episode counts | Both directions | Only newly completed episode IDs of active collections; no final-episode or skipped-state overwrite |
| SIMKL | Watch events and different AniDB/TVDB numbering need explicit mapping | Not enabled | Not enabled |
| MangaBaka, MangaUpdates | Separate provider adapters and account-write review needed | Not enabled | Not enabled |
| TMDB, Douban | No verified account progress API for this feature | Not enabled | Not enabled |

[MAL's API reference](https://myanimelist.net/apiconfig/references/api/v2) documents distinct
episode fields for reading and writing. Only an existing entry may be proposed: compare the
account from @me, the exact work and type, the integer progress, and updated_at immediately
before sending. This reduces, but does not eliminate, concurrent write risk: the endpoint
can create an entry if another client deletes it during the last read/write window.
A missing/mismatched/stale entry is never intentionally created or retried.
Android's pre-existing MAL scrobbles also use the forward-only guard, without changing the
legacy episode-number policy for airing shows or the explicit numeric edit action.

## Kitsu and Shikimori

The comparison verifies the authenticated account, matches a single existing row by owner and
catalog ID/type, and requires a progress revision. A final reread before PATCH detects stale
state; these APIs do not provide an atomic compare-and-swap. GET-only public checks verified the
catalog formats; automated mutation tests use synthetic rows, not real user accounts.

[Kitsu's library model](https://github.com/hummingbird-me/kitsu-server/blob/master/app/models/library_entry.rb)
can change status at completion or when updating a non-current entry.
[Shikimori's user-rate model](https://github.com/shikimori/shikimori/blob/master/app/models/user_rate.rb)
can change status, complete volumes or change rewatch counts. The new foreground comparison
does not propose such uploads; a valid remote count can still be imported. Providers can emit
normal activity or sync to their own connected services (Kitsu linked MAL), beyond the app's control.
Existing Android reader scrobbles now reject equal or lower progress using the same account,
entry and stale-state checks. These already-enabled reader reports keep their legacy update
semantics; explicit numeric edits remain separate.

Desktop Kitsu accepts an interactive account sign-in and stores session tokens, not the password.
Desktop Shikimori requires an existing access token with the user_rates scope. Each site uses a
separate OS credential slot and confirms the exact catalog work before linking.

## Bangumi TV episode synchronization

Uses the [official episode collection API](https://github.com/bangumi/server/blob/master/openapi/v0.yaml).
The authorized subject collection must already exist and match the verified account and exact
subject. The normal episode IDs, positions, air dates, episode states and per-episode revisions
are verified, not inferred from the collection aggregate. A gapped watch history contributes
only its contiguous watched prefix to local progress and does not authorize any upload. A
dropped episode is not overwritten. We neither update the whole subject's status nor use
"complete all" or "remove unwatched"; last-episode writes are held to avoid implicit completion.
After the scoped episode PATCH succeeds, reread the per-episode records to verify it took effect.
The local resume cursor and history are not changed by imports. Desktop uses a user-provided
Bangumi personal token; Android and iOS reuse their existing account authorization.
