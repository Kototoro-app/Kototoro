// Developer-only reference oracle. CI never needs Node or npm: the recorded outputs are assertions in the common tests.
const fs = require('node:fs');
const path = require('node:path');
const { createRequire } = require('node:module');

if (!process.argv[2]) {
    throw new Error('Usage: node upstream-reference.cjs <directory containing the pinned node_modules>');
}
const upstreamRequire = createRequire(path.resolve(process.argv[2], 'package.json'));
const test = fs.readFileSync(path.join(__dirname, '..', 'src', 'commonTest', 'kotlin', 'org', 'skepsun',
    'kototoro', 'lnreader', 'LNReaderUpstreamContractTest.kt'), 'utf8');
const fixtures = [...test.matchAll(/val ([A-Z_]+) = """([\s\S]*?)"""/g)];
if (fixtures.length === 0) throw new Error('No reference fixtures found');
for (const [, name, script] of fixtures) {
    const result = Function('require', script)(upstreamRequire);
    console.log(name + ': ' + result);
}
