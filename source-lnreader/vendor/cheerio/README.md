# LNReader offline Cheerio

The upstream LNReader plugin manager exports `{ load }` from Cheerio
[at revision 28b48a4b](https://github.com/LNReader/lnreader/blob/28b48a4bbb3331dc8fe23676c3adc846fc6bc1f6/src/plugins/pluginManager.ts).
This bundle uses the same Cheerio 1.0.0-rc.12 dependency, not a DOM approximation.
The pinned browser bundle has no Node runtime, external imports, or additional
host capabilities.

Rebuild only when deliberately updating the pinned dependencies:

```sh
cd source-lnreader/vendor/cheerio
npm ci --ignore-scripts --no-audit --no-fund
npm run build
npm run check
```

Use Node 22/npm 10. The lockfile pins the bundler and all resolved packages with
integrity values. The generated Kotlin source embeds all transitive licenses.
The boolbase npm tarball omits its ISC notice; this directory retains the
official repository copy from commit e06fa8f0cad4aed4bab270def71ee288ac811ff0
with SHA-256 verification in the generator. The packaged license and generated
Kotlin script are verified byte-for-byte by npm run check. Ordinary Gradle
Android/iOS builds do not use npm or download JavaScript.

The script is assembled only when an LNReader context loads, keeping each
constant below JVM constant-pool limits. QuickJS retains the existing host
heap/stack budgets; JavaScriptCore has no public equivalent heap limit. Large
document memory use differs from the former native DOM and should be measured
on target devices. No truncation, semantic limit, or simulated fallback is
implemented in the library.

## Experimental / not ready to ship

The exact upstream version currently resolves affected transitive packages:
parse5 (GHSA-wp8c-jm64-5g84), domutils (GHSA-42h4-gpjh-8xhf and related
stack/CPU advisories), and css-what (GHSA-4x64-245j-54h4,
GHSA-2xp8-p559-r942, GHSA-9j36-46c5-8qff). Resolve these before release;
do not treat the guest heap cap as a mitigation for CPU denial of service.

On Linux QuickJS with the Android production 64MiB heap and 1MiB stack caps,
a 1.043M-char synthetic 7000-row catalogue takes about 2s and 19.6MB guest
heap; 2.086M chars/14000 rows takes about 3s and 38MB. A 4.172M-char
28000-row catalogue fails with a clean guest OOM. The old native bridge
handles all three, with native allocations outside guest heap accounting.
This performance/size regression requires an operation-specific resource
policy or efficient real-library strategy. Do not silently fall back to
the old bridge or globally raise heap caps.

A separate local probe of current Cheerio 1.2.0's browser export did not
produce a safe drop-in upgrade. Replacing css-select with 7.0.0 loses
exports used by cheerio-select 2.1.0; esbuild fails to link. Keeping css-select
5 and forcing the patched domutils 4.1.2, css-what 8.1.0, parse5 8.1.1,
parse5-htmlparser2-tree-adapter 8.0.2 and corresponding DOM packages
produced a browser bundle with zero npm audit findings, but failed the
first actual selector fixture (TypeError: adapter.isTag is not a function).
Do not override incompatible major versions just to obtain a green audit.
Prefer upstream-supported dependency modernization or narrowly reviewed
upstream security backports followed by upstream and LNReader contract tests.
