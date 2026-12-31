#!/usr/bin/env bash
# Rebuild the paired upstream packages in scratch, run their suites, compare retained bytes.
set -euo pipefail
vendor="$(cd "$(dirname "$0")" && pwd)"
scratch="$(mktemp -d)"
trap 'rm -rf -- "$scratch"' EXIT
test "$(node -v)" = v24.23.0 || { echo 'Use Node 24.23.0 for this pinned reproduction.' >&2; exit 1; }
git clone --filter=blob:none --no-checkout "${CHEERIO_SELECT_SOURCE_REPO:-https://github.com/cheeriojs/cheerio-select.git}" "$scratch/cheerio-select"
git -C "$scratch/cheerio-select" checkout --detach 0797ae7e8cf5f38df8b913e46346401ae0d38e53
(
    cd "$scratch/cheerio-select"
    npm ci --ignore-scripts --no-audit --no-fund
    npm run build
    npm run test:vi
    npm pack --ignore-scripts --pack-destination "$scratch"
)
cmp "$scratch/cheerio-select-2.1.0.tgz" "$vendor/upstream/cheerio-select-0797ae7e.tgz"
git clone --filter=blob:none --no-checkout "${CHEERIO_SOURCE_REPO:-https://github.com/cheeriojs/cheerio.git}" "$scratch/cheerio"
git -C "$scratch/cheerio" checkout --detach 2d172af5b0976b4f6bb1da88245bcde04f620bf6
(
    cd "$scratch/cheerio"
    npm ci --ignore-scripts --no-audit --no-fund
    npm install --save-exact --ignore-scripts --no-audit --no-fund ../cheerio-select-2.1.0.tgz
    npm run build
    npm run test:vi
    npm audit --omit=dev
    # Keep pristine upstream package.json; compiled output is from the verified pair.
    git show HEAD:package.json > package.json
    npm pack --ignore-scripts --pack-destination "$scratch"
)
cmp "$scratch/cheerio-1.2.0.tgz" "$vendor/upstream/cheerio-2d172af5.tgz"
echo 'Upstream packages reproduced exactly.'
