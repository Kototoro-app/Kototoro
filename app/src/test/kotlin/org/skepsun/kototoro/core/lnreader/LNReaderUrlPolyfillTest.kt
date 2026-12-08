package org.skepsun.kototoro.core.lnreader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * quickjs-kt only ships Android natives here, so the polyfill is run with node (skipped without it).
 * Node's own `URL`/`URLSearchParams` are kept aside as the reference implementation.
 */
class LNReaderUrlPolyfillTest {

	@TempDir
	lateinit var directory: File

	@Test
	fun `searchParams changes are reflected in the url`() = runJs(
		"""
		const url = new URL('works/1?a=1&a=2&b=x#chapter', 'https://example.org/');
		const params = url.searchParams;
		check(url.searchParams === params, 'stable instance');
		params.set('view_adult', 'true');
		equal(url.href, 'https://example.org/works/1?a=1&a=2&b=x&view_adult=true#chapter');
		equal(url.toString(), url.href);
		equal(String(url), url.href);
		equal(JSON.stringify(url), JSON.stringify(url.href));
		equal(url.search, '?a=1&a=2&b=x&view_adult=true');
		equal(url.hash, '#chapter');
		params.append('a', '3');
		equal(params.getAll('a'), ['1', '2', '3']);
		equal(params.get('a'), '1');
		equal(params.get('missing'), null);
		params.set('a', '9');
		equal(url.search, '?a=9&b=x&view_adult=true');
		check(params.has('b') && !params.has('missing'), 'has');
		params.delete('b');
		equal([...params], [['a', '9'], ['view_adult', 'true']]);
		equal([...params.keys()], ['a', 'view_adult']);
		equal([...params.values()], ['9', 'true']);
		const seen = [];
		params.forEach((value, key) => seen.push(key + ':' + value));
		for (const [key, value] of params.entries()) seen.push(key + '=' + value);
		equal(seen, ['a:9', 'view_adult:true', 'a=9', 'view_adult=true']);
		equal(params.toString(), 'a=9&view_adult=true');
		params.delete('a');
		params.delete('view_adult');
		equal(url.href, 'https://example.org/works/1#chapter');
		equal(url.search, '');
		""",
	)

	@Test
	fun `assigning search and href updates searchParams`() = runJs(
		"""
		const url = new URL('https://example.org/p?a=1#h');
		const params = url.searchParams;
		url.search = '?q=two words&q=3';
		equal(params.getAll('q'), ['two words', '3']);
		equal(params.has('a'), false);
		equal(url.href, 'https://example.org/p?q=two%20words&q=3#h');
		url.href = 'https://other.example/x?z=1';
		check(url.searchParams === params, 'stable instance');
		equal([...params], [['z', '1']]);
		equal(url.host, 'other.example');
		url.search = '';
		equal([...params], []);
		equal(url.href, 'https://other.example/x');
		params.set('k', 'v');
		url.pathname = 'y z';
		url.hash = 'top';
		equal(url.href, 'https://other.example/y%20z?k=v#top');
		""",
	)

	@Test
	fun `encoding and relative resolution match the standard`() = runJs(
		"""
		const base = 'https://Example.org:443/a/b/c?old=1#frag';
		const inputs = [
			'', 'd', './d', '../d', '../../../d', 'd/..', 'd/.', '/root/./x/../y', '?n=1', '#n',
			'//cdn.example.org/i.png', 'http://plain.example:8080/p?q#h', 'works/1/chapters/2',
			' spaced path?x=a b&y=%20+中文#片 段 ', "q?'<>\"=1", '#a?b', 'p#a?b', 'mailto:a@b.c',
		];
		for (const input of inputs) {
			const actual = new URL(input, base);
			const expected = new NativeURL(input, base);
			for (const key of ['href', 'protocol', 'host', 'hostname', 'port', 'pathname', 'search', 'hash', 'origin']) {
				equal(actual[key], expected[key], JSON.stringify(input) + ' ' + key);
			}
			equal([...actual.searchParams], [...expected.searchParams], JSON.stringify(input));
			actual.searchParams.set('view_adult', 'true');
			expected.searchParams.set('view_adult', 'true');
			equal(actual.href, expected.href, JSON.stringify(input) + ' after set');
		}
		equal(new URL(new URL('x', base), base).href, 'https://example.org/a/b/x');
		equal(new URL('y', new URL('https://example.org')).href, 'https://example.org/y');
		for (const invalid of ['relative/only', '', 'https://']) {
			let thrown = false;
			try { new URL(invalid); } catch (e) { thrown = true; }
			check(thrown, 'should reject ' + invalid);
		}
		""",
	)

	@Test
	fun `URLSearchParams parses and serializes like the standard`() = runJs(
		"""
		const inits = [
			undefined, '', '?a=1&a=2', 'a=b=c&d&=e&&f=', 'q=a+b%2B%20c', 'bad=%zz%', 'u=%E4%B8%AD',
			{ 'work_search[query]': "a b&c=d!'()*~-._", page: 2 }, [['x', '1'], ['x', '2']],
			{ emoji: '😀', lone: '\uD800', cjk: '中文' },
		];
		for (const init of inits) {
			const actual = new URLSearchParams(init);
			const expected = new NativeURLSearchParams(init);
			equal([...actual], [...expected], String(JSON.stringify(init)));
			equal(actual.toString(), expected.toString(), String(JSON.stringify(init)));
			equal(actual.size, expected.size);
		}
		const copy = new URLSearchParams(new URLSearchParams('b=2&a=1&b=0'));
		check(copy.has('b', '0') && !copy.has('b', '1'), 'has value');
		copy.delete('b', '2');
		copy.sort();
		equal(copy.toString(), 'a=1&b=0');
		""",
	)

	private fun runJs(body: String) {
		assumeTrue(isNodeAvailable(), "node is not installed")
		val prelude = """
			const assert = require('node:assert');
			const NativeURL = URL;
			const NativeURLSearchParams = URLSearchParams;
		""".trimIndent()
		val helpers = """
			if (URL === NativeURL) throw new Error('polyfill not installed');
			function equal(actual, expected, message) { assert.deepStrictEqual(actual, expected, message); }
			function check(value, message) { assert.ok(value, message); }
		""".trimIndent()
		val script = File(directory, "polyfill-test.js")
		script.writeText(listOf(prelude, LNREADER_URL_POLYFILL, helpers, body.trimIndent()).joinToString("\n"))
		val output = File(directory, "output.txt")
		val process = ProcessBuilder("node", script.absolutePath)
			.redirectErrorStream(true)
			.redirectOutput(output)
			.start()
		check(process.waitFor(30, TimeUnit.SECONDS)) { "node timed out" }
		assertEquals(0, process.exitValue(), output.readText())
	}

	private fun isNodeAvailable(): Boolean = runCatching {
		ProcessBuilder("node", "--version").start().waitFor() == 0
	}.getOrDefault(false)
}
