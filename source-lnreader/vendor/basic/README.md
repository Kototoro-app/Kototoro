# LNReader offline JavaScript packages

The plugin host exposes the same exports as LNReader's plugin manager
([upstream revision 28b48a4b](https://github.com/LNReader/lnreader/blob/28b48a4bbb3331dc8fe23676c3adc846fc6bc1f6/src/plugins/pluginManager.ts)):

- htmlparser2 12.0.0: `{ Parser }`
- Dayjs 1.11.21: the unmodified Dayjs function
- urlencode 2.0.0: `{ encode, decode }` (all upstream charset tables retained)

These are the real upstream packages. The esbuild browser bundle includes their
transitive pure-JS dependencies, including a lexical Buffer implementation for
urlencode; it does not supply a Node runtime, a global Buffer or any host
capability. No extra Dayjs extension plugins are installed.

Rebuild only when deliberately updating the pinned dependencies:

```sh
cd source-lnreader/vendor/basic
npm ci --ignore-scripts --no-audit --no-fund
npm run build
npm run check
```

Use Node 22 and npm 10; the checked-in lockfile pins the bundler and all resolved
packages (including integrity values). `npm run check` verifies the generated
Kotlin source and upstream license notices byte-for-byte. The script embeds the
full transitive notices in the distributable payload as well. Normal Gradle,
Android and iOS builds do not use Node/npm, regenerate or download JavaScript.
The generated Kotlin script assembles chunks below JVM constant-pool limits
when loading an LNReader plugin, not as app assets. Avoid hand-editing it.
