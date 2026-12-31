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
1 MiB densely nested/short-row catalogue ~98 MB used / 115 MB malloc
(128 MiB cap). At 64 MiB both real full and real slim fail the large
cases. Linux JSC fresh process full 4 MiB catalogue ~197 MB RSS; 4 MiB
node-heavy ~521 MB RSS. These are Windows/Linux JVM and Linux JSC
measurements, not Android/iOS device limits. Do not globally raise the
heap or silently truncate content. Android uses explicit staged
operation admission; iOS does not enable a backend whose heap and CPU
cannot be hard-bounded via public JSC APIs. Device measurements and
iOS bounded interpreter validation are release-gating work.
