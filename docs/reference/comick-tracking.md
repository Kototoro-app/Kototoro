# ComicK tracking integration

ComicK is a native public OAuth client. Android, iOS and desktop account authorization uses state validation and S256 PKCE; no client secret is bundled. The mobile callback is `org.skepsun.kototoro:/oauth/comick`. Desktop automatic return uses the separately registered `http://127.0.0.1:30337/oauth/comick`, a loopback-only listener. A native callback paste fallback is available if the browser exposes the complete callback. The user must grant `library:write` before optional account changes; read-only accounts retain local bindings independently.

## Capabilities

- Public manga and anime title search; public manga popularity and seven-day trend lists, with no invented anime charts or pagination. iOS Browse also exposes MangaBaka's actual manga and novel trends, popularity and scores. The displayed site's supported media kinds determine which tabs and sections appear.
- Account library viewing, local title binding, explicit account attachment and manual progress/status/rating updates where allowed. ComicK uses last-read chapter/episode numbers, never its next-episode Continue pointer. Unknown, nonnumeric and fractional progress remains raw; imported fractional scores are not rounded or resubmitted on an unrelated status change.
- Existing integer-based automatic tracking and bidirectional reconciliation are disabled for ComicK until lossless chapter mapping is available. No automatic account writes or unfollow operation is added. Explicit writes check granted scope and fresh remote state; ComicK's API does not offer a conditional version or CAS, so this does not eliminate server-side races.
- Signed-in detail lookup uses the official HID endpoint. Anonymous search and recommendation cards use the real response snapshots; a standalone cold HID-only anonymous detail request is not assumed available.

## Identity and storage

The observed production HIDs and existing Mihon tracker use eight URL-safe characters. Kototoro's current numeric catalog key is a reversible sentinel encoding for 1–10 URL-safe characters; it is only an internal compatibility key, never transmitted. Raw HID is preserved in metadata, account rows, backup and portable binding records. The official schema permits identifiers up to 64 characters, so longer identifiers are rejected explicitly rather than truncated or hashed; in lists such titles are skipped so the remaining entries stay available. Supporting the entire documented range requires a durable string identity migration and remains a follow-up. Database migration 95→96 adds nullable raw columns, preserving pre-existing records. No raw token is stored in a public binding or backup.

## Validation

Read-only catalog calls returned live manga and anime search results and the ComicK manga `/top` rankings. Six anonymous MangaBaka v2 ranking requests (three sorts each for comics and novels) also returned successful pages. These are public metadata checks, not a real-account OAuth or device integration test. Added shared, Android, iOS and desktop regression fixtures. CI and Room schema export must be verified before merge; the cloud checkout cannot download Gradle through its Java network path and has no Android SDK or Xcode. The real account consent, token rotation and read/write behavior still need testing with a user-authorized account.

Official references: [OAuth](https://comick.dev/docs/oauth), [native registration](https://comick.dev/docs/register-app), [library API](https://comick.dev/docs/library), [tracker integration](https://comick.dev/docs/mihon).
