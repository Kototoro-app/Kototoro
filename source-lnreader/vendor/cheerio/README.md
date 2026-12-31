# LNReader offline full Cheerio

The LNReader plugin manager supplies `{ load }` from Cheerio. Kototoro
uses the full browser implementation (not slim and not a simulated
fallback). The used versions are **paired unreleased upstream source
commits**, not the same-number registry packages:

- Cheerio `2d172af5b0976b4f6bb1da88245bcde04f620bf6`
  ([upstream](https://github.com/cheeriojs/cheerio/commit/2d172af5b0976b4f6bb1da88245bcde04f620bf6)).
- cheerio-select `0797ae7e8cf5f38df8b913e46346401ae0d38e53`
  ([upstream](https://github.com/cheeriojs/cheerio-select/commit/0797ae7e8cf5f38df8b913e46346401ae0d38e53)).

The npm tarballs are the compiled outputs of those exact sources and are
retained offline with their original package metadata and licenses.
Cheerio and cheerio-select source tests passed 1085/1085 and 71/71.
The newer pair uses supported parse5 8.1.1, selector css-select 7.0.0,
css-what 8.1.0, domutils 4.1.2, htmlparser2 12.0.0, and compatible DOM
packages. The lock also retains entities 8.0.0 for htmlparser2 as in
the tested upstream lock. This is a within-range pin, not a major
override. npm audit --omit=dev reported zero findings when tested.

The browser bundle has no Node runtime, external imports, or additional
host capabilities. All 15 bundled packages' license files are included
in the script and THIRD_PARTY_NOTICES.txt. The generator checks both
upstream tarball SHA-256 values before reading the bundled dependencies.

## Rebuild

Use Node 24.23.0 and esbuild pinned by package-lock.json. Normal Gradle
Android/iOS builds do not use npm, download or regenerate any library.
For a byte-for-byte bundle check:

```sh
cd source-lnreader/vendor/cheerio
npm ci --ignore-scripts --no-audit --no-fund
npm run check
```

To intentionally update the embedded bundle, run npm run build, verify
the byte-for-byte check, lock changes and all notices. To reconstruct the
original checked-in upstream tarballs from source, run the separate
`verify-upstream.sh` (network/build-time only; checks and never silently
replaces the retained archives).

## Compatibility and resource policy

The full browser entry retains parse5 and matches the tested RC12
selector/traversal/HTML contract. Slim differs for implicit html/body,
tbody, malformed nesting, foster parenting, entity serialization, SVG.
Do not choose it automatically based on document size. The original native
bridge was outside guest heap accounting and can silently turn an
oversized JSON selection into an empty result. It is not an automatic
fallback for a real-Cheerio operation.

Full Cheerio's measured guest allocations: 1/2 MiB ordinary catalogue
~21/39 MB used; 4 MiB ordinary ~76 MB used / 91 MB malloc (96 MiB cap);
1 MiB node-dense short-row catalogue ~98 MB used / 115 MB malloc
(128 MiB cap). At 64 MiB both real full and real slim fail the large
cases. Linux JSC fresh process full 4 MiB catalogue ~197 MB RSS; 4 MiB
node-heavy ~521 MB RSS. These are Linux JVM and Linux JSC
measurements, not Android/iOS device limits. Do not globally raise the
heap or silently truncate content. Android uses explicit staged
operation admission; iOS does not enable a backend whose heap and CPU
cannot be hard-bounded via public JSC APIs. Device measurements and
iOS bounded interpreter validation are release-gating work.

### Staged Android enrollment

The per-source switch in Source Settings is off by default. Its marker
lives in Android's no-backup directory, not plugin storage, sync, or
backup settings. Legacy contexts use the current compatibility backend;
an enrolled context always uses the real full parser, never switches
back on any failure. Backend-specific chapter HTML, filter and image
header cache keys avoid reusing another mode's values.

Admission tries the operation's preferred 64 MiB (declarations), 96 MiB
(list/reading), or 128 MiB (details/catalogue) down to 64 MiB when the
device snapshot permits. It requires available system memory above the
OS threshold to cover guest heap + 64/96 MiB staged host-copy allowance
+ 64 MiB margin, and Java heap headroom for that host allowance. It
rejects low-memory/low-RAM devices. These conservative thresholds are
candidate guardrails based on measured allocations and host copy
accounting, not a guarantee of process survival. One real context is
exclusive across LNReader operations; existing legacy contexts can run
concurrently when there is no staged context. The admission wait is
cancellable, bounded to 10 seconds, and reports an explicit busy or
memory error instead of switching parser.

For real mode the per-response decompressed ingress limit is 2 MiB at
64 MiB engine budget and 4 MiB at 96/128 MiB. Host reads at most one
detection byte over the cap before failing, including unknown-length
and transparent-gzip responses. Completion accounting covers at most
two outstanding fetches until JS takes them, not merely active network
calls. Per-operation cumulative ingress is capped at the selected
guest tier; requests are capped at 1024 (covers up to 500 two-request
chapter pages) and encoded envelope chars at 3x the per-response
byte limit. An oversized result JSON is rejected inside the guest before transfer.
An oversized response/host resource limit is latched and
fails the operation even if the plugin catches the asynchronous error;
there is no silent truncation. Real Cheerio load failures indicating
engine OOM/stack exhaustion are also latched. The QuickJS engine has
1 MiB stack and 25-second per-evaluation deadline, in addition to
existing plugin-call deadlines. Arbitrary third-party JS may choose to
catch its own JS errors; the host does not rewrite the full library's
selector methods or add a simulated fallback. Guest heap caps cannot
bound all native or other app allocations.

The reservation covers the entire operation including paged catalogues;
on exit, admitted fetch jobs are cancelled and joined, then quickjs-kt
1.0.15 interrupts and waits on its native JS lock before close. A
reservation is released only when native teardown is confirmed (else
fails closed until restart). Android device performance/low-memory
and production iOS bounded engine validation remain separate before
enabling by default.

To recreate the upstream tarballs without re-fetching already verified
source clones, set CHEERIO_SOURCE_REPO and CHEERIO_SELECT_SOURCE_REPO
to local clones containing the exact commits before verify-upstream.sh.
