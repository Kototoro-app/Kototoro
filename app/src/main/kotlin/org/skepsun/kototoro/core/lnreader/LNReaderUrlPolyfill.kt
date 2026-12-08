package org.skepsun.kototoro.core.lnreader

/**
 * `URL` and `URLSearchParams` for the LNReader QuickJS context, which has neither.
 *
 * Covers what plugins use from the WHATWG URL standard; IDNA hosts and credentials are not handled.
 * `URL.searchParams` is a live [URLSearchParams]: changes on either side are visible on the other.
 */
internal val LNREADER_URL_POLYFILL: String = """
(function() {
	function wellFormed(s) {
		return String(s).replace(/[\uD800-\uDBFF][\uDC00-\uDFFF]|[\uD800-\uDFFF]/g, function(m) {
			return m.length === 2 ? m : '�';
		});
	}

	// application/x-www-form-urlencoded
	function formEncode(s) {
		return encodeURIComponent(wellFormed(s)).replace(/[!'()~]/g, function(c) {
			return '%' + c.charCodeAt(0).toString(16).toUpperCase();
		}).replace(/%20/g, '+');
	}
	function formDecode(s) {
		return s.replace(/\+/g, ' ').replace(/(%[0-9a-fA-F]{2})+/g, function(run) {
			try { return decodeURIComponent(run); } catch (e) { return run; }
		});
	}
	function parseQueryString(query) {
		var list = [];
		query.split('&').forEach(function(pair) {
			if (!pair) return;
			var eq = pair.indexOf('=');
			var name = eq < 0 ? pair : pair.substring(0, eq);
			var value = eq < 0 ? '' : pair.substring(eq + 1);
			list.push([formDecode(name), formDecode(value)]);
		});
		return list;
	}

	class URLSearchParams {
		constructor(init) {
			var list = [];
			if (init === undefined || init === null) {
				// empty
			} else if (typeof init === 'object' && typeof init[Symbol.iterator] === 'function') {
				for (var pair of init) list.push([wellFormed(pair[0]), wellFormed(pair[1])]);
			} else if (typeof init === 'object') {
				Object.keys(init).forEach(function(key) { list.push([wellFormed(key), wellFormed(init[key])]); });
			} else {
				list = parseQueryString(String(init).replace(/^\?/, ''));
			}
			Object.defineProperty(this, '_list', { value: list, writable: true });
			Object.defineProperty(this, '_onChange', { value: null, writable: true });
		}
		_changed() { if (this._onChange) this._onChange(); }
		get size() { return this._list.length; }
		append(name, value) {
			this._list.push([wellFormed(name), wellFormed(value)]);
			this._changed();
		}
		delete(name, value) {
			name = wellFormed(name);
			this._list = this._list.filter(function(p) {
				return p[0] !== name || (value !== undefined && p[1] !== wellFormed(value));
			});
			this._changed();
		}
		get(name) {
			name = wellFormed(name);
			var found = this._list.find(function(p) { return p[0] === name; });
			return found ? found[1] : null;
		}
		getAll(name) {
			name = wellFormed(name);
			return this._list.filter(function(p) { return p[0] === name; }).map(function(p) { return p[1]; });
		}
		has(name, value) {
			name = wellFormed(name);
			return this._list.some(function(p) {
				return p[0] === name && (value === undefined || p[1] === wellFormed(value));
			});
		}
		set(name, value) {
			name = wellFormed(name);
			var replaced = false;
			var next = [];
			this._list.forEach(function(p) {
				if (p[0] !== name) next.push(p);
				else if (!replaced) {
					next.push([name, wellFormed(value)]);
					replaced = true;
				}
			});
			if (!replaced) next.push([name, wellFormed(value)]);
			this._list = next;
			this._changed();
		}
		sort() {
			this._list.sort(function(a, b) { return a[0] < b[0] ? -1 : (a[0] > b[0] ? 1 : 0); });
			this._changed();
		}
		forEach(callback, thisArg) {
			for (var i = 0; i < this._list.length; i++) {
				callback.call(thisArg, this._list[i][1], this._list[i][0], this);
			}
		}
		entries() { return this._list.map(function(p) { return [p[0], p[1]]; })[Symbol.iterator](); }
		keys() { return this._list.map(function(p) { return p[0]; })[Symbol.iterator](); }
		values() { return this._list.map(function(p) { return p[1]; })[Symbol.iterator](); }
		[Symbol.iterator]() { return this.entries(); }
		toString() {
			return this._list.map(function(p) { return formEncode(p[0]) + '=' + formEncode(p[1]); }).join('&');
		}
	}

	// Percent-encodes what the URL standard does not allow in a component; existing escapes are kept.
	function encodePart(value, unsafe) {
		return wellFormed(value).replace(unsafe, function(c) {
			// encodeURIComponent leaves the apostrophe alone, which a query must not.
			return c === "'" ? '%27' : encodeURIComponent(c);
		});
	}
	var PATH_UNSAFE = /[^\x21-\x7E]+|["#<>?`{}]/g;
	var QUERY_UNSAFE = /[^\x21-\x7E]+|["#<>']/g;
	var HASH_UNSAFE = /[^\x21-\x7E]+|["<>`]/g;

	function removeDotSegments(path) {
		var segments = path.split('/').slice(1);
		var out = [];
		segments.forEach(function(segment, index) {
			var dots = segment.replace(/%2e/gi, '.');
			if (dots === '..' || dots === '.') {
				if (dots === '..') out.pop();
				if (index === segments.length - 1) out.push('');
			} else {
				out.push(segment);
			}
		});
		return '/' + out.join('/');
	}

	// Parses an absolute URL into its components; query and fragment are null when absent.
	function parseAbsolute(input) {
		var scheme = input.match(/^([a-zA-Z][a-zA-Z0-9+.\-]*):/);
		if (!scheme) throw new TypeError('Invalid URL: ' + input);
		var protocol = scheme[1].toLowerCase() + ':';
		var rest = input.substring(scheme[0].length);
		var fragment = null;
		var query = null;
		var hashAt = rest.indexOf('#');
		if (hashAt >= 0) {
			fragment = encodePart(rest.substring(hashAt + 1), HASH_UNSAFE);
			rest = rest.substring(0, hashAt);
		}
		var queryAt = rest.indexOf('?');
		if (queryAt >= 0) {
			query = encodePart(rest.substring(queryAt + 1), QUERY_UNSAFE);
			rest = rest.substring(0, queryAt);
		}
		var special = protocol === 'http:' || protocol === 'https:';
		if (!special && rest.indexOf('//') !== 0) {
			return { protocol: protocol, hostname: null, port: '', path: rest, query: query, fragment: fragment };
		}
		var authority = rest.replace(/^\/*/, '');
		var slash = authority.indexOf('/');
		var path = slash < 0 ? '' : authority.substring(slash);
		if (slash >= 0) authority = authority.substring(0, slash);
		var hostMatch = authority.match(/^(\[[^\]]*\]|[^:]*)(?::([0-9]*))?${'$'}/);
		if (!hostMatch || (special && !hostMatch[1]) || /[\x00-\x20<>"]/.test(hostMatch[1])) {
			throw new TypeError('Invalid URL: ' + input);
		}
		return {
			protocol: protocol,
			hostname: hostMatch[1].toLowerCase(),
			port: normalizePort(protocol, hostMatch[2] || ''),
			path: path || special ? removeDotSegments(encodePart(path || '/', PATH_UNSAFE)) : '',
			query: query,
			fragment: fragment
		};
	}

	function normalizePort(protocol, port) {
		if (port === '') return '';
		var number = String(Number(port));
		if ((protocol === 'http:' && number === '80') || (protocol === 'https:' && number === '443')) return '';
		return number;
	}

	function hostOf(parts) {
		return parts.hostname === null ? '' : parts.hostname + (parts.port ? ':' + parts.port : '');
	}

	function serialize(parts) {
		return parts.protocol + (parts.hostname === null ? '' : '//' + hostOf(parts)) + parts.path +
			(parts.query === null ? '' : '?' + parts.query) +
			(parts.fragment === null ? '' : '#' + parts.fragment);
	}

	function resolve(url, base) {
		var input = String(url).replace(/^[\x00-\x20]+|[\x00-\x20]+${'$'}/g, '').replace(/[\t\n\r]/g, '');
		if (base === undefined || base === null || base === '' || /^[a-zA-Z][a-zA-Z0-9+.\-]*:/.test(input)) {
			return parseAbsolute(input);
		}
		var from = parseAbsolute(String(base).trim());
		if (input.charAt(0) === '#') {
			from.fragment = encodePart(input.substring(1), HASH_UNSAFE);
			return from;
		}
		if (from.hostname === null) throw new TypeError('Invalid URL: ' + input);
		if (input.indexOf('//') === 0) return parseAbsolute(from.protocol + input);
		var origin = from.protocol + '//' + hostOf(from);
		if (input.charAt(0) === '/') return parseAbsolute(origin + input);
		if (input === '') {
			from.fragment = null;
			return from;
		}
		if (input.charAt(0) === '?') return parseAbsolute(origin + from.path + input);
		var directory = from.path.substring(0, from.path.lastIndexOf('/') + 1) || '/';
		return parseAbsolute(origin + directory + input);
	}

	class URL {
		constructor(url, base) {
			if (url === null || url === undefined) throw new TypeError('Invalid URL');
			Object.defineProperty(this, '_parts', { value: resolve(url, base), writable: true });
			var params = new URLSearchParams(this._parts.query || '');
			var self = this;
			params._onChange = function() { self._parts.query = params.toString() || null; };
			Object.defineProperty(this, '_params', { value: params });
		}
		_reloadParams() { this._params._list = parseQueryString(this._parts.query || ''); }

		get href() { return serialize(this._parts); }
		set href(value) {
			this._parts = parseAbsolute(String(value).trim());
			this._reloadParams();
		}
		get origin() {
			var p = this._parts;
			return p.protocol === 'http:' || p.protocol === 'https:' ? p.protocol + '//' + hostOf(p) : 'null';
		}
		get protocol() { return this._parts.protocol; }
		set protocol(value) {
			var protocol = String(value).replace(/:.*${'$'}/, '').toLowerCase() + ':';
			if (!/^https?:${'$'}/.test(protocol) || this._parts.hostname === null) return;
			this._parts.protocol = protocol;
			this._parts.port = normalizePort(protocol, this._parts.port);
		}
		get host() { return hostOf(this._parts); }
		set host(value) {
			var match = String(value).match(/^(\[[^\]]*\]|[^:\/?#]+)(?::([0-9]*))?/);
			if (!match || this._parts.hostname === null) return;
			this._parts.hostname = match[1].toLowerCase();
			if (match[2] !== undefined) this._parts.port = normalizePort(this._parts.protocol, match[2]);
		}
		get hostname() { return this._parts.hostname || ''; }
		set hostname(value) {
			var match = String(value).match(/^(\[[^\]]*\]|[^:\/?#]+)${'$'}/);
			if (match && this._parts.hostname !== null) this._parts.hostname = match[1].toLowerCase();
		}
		get port() { return this._parts.port; }
		set port(value) {
			var digits = String(value).match(/^[0-9]*/)[0];
			if (this._parts.hostname !== null) this._parts.port = normalizePort(this._parts.protocol, digits);
		}
		get pathname() { return this._parts.path; }
		set pathname(value) {
			if (this._parts.hostname === null) return;
			var path = encodePart(String(value), PATH_UNSAFE);
			this._parts.path = removeDotSegments(path.charAt(0) === '/' ? path : '/' + path);
		}
		get search() { return this._parts.query ? '?' + this._parts.query : ''; }
		set search(value) {
			var query = String(value).replace(/^\?/, '');
			this._parts.query = query ? encodePart(query, QUERY_UNSAFE) : null;
			this._reloadParams();
		}
		get searchParams() { return this._params; }
		get hash() { return this._parts.fragment ? '#' + this._parts.fragment : ''; }
		set hash(value) {
			var fragment = String(value).replace(/^#/, '');
			this._parts.fragment = fragment ? encodePart(fragment, HASH_UNSAFE) : null;
		}
		toString() { return this.href; }
		toJSON() { return this.href; }
	}

	globalThis.URL = URL;
	globalThis.URLSearchParams = URLSearchParams;
})();
""".trimIndent()
