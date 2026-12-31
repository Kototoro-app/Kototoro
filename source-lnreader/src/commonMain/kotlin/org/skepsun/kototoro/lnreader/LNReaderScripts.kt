package org.skepsun.kototoro.lnreader

/**
 * The JavaScript environment LNReader plugins expect, shared by every engine: the same polyfills, `require` modules,
 * cheerio front end and fetch wrapper Android's `LNReaderEngine`/`LNReaderFetchBridge` inject, copied verbatim.
 * Differences from Android: the native fetch is promise-based on every engine (`__nativeFetch` below, settled by the
 * host) and `fetchProto` uses it instead of a blocking call.
 */
@Suppress("LargeClass")
internal object LNReaderScripts {

    fun consoleScript(): String = """
			var console = {
				log: function(...args) { __nativeConsole('log', ...args); },
				warn: function(...args) { __nativeConsole('warn', ...args); },
				error: function(...args) { __nativeConsole('error', ...args); },
				info: function(...args) { __nativeConsole('info', ...args); },
				debug: function(...args) { __nativeConsole('debug', ...args); }
			};
			if (!String.prototype.replaceAll) {
				String.prototype.replaceAll = function(str, newStr) {
					if (Object.prototype.toString.call(str).toLowerCase() === '[object regexp]') {
						return this.replace(str, newStr);
					}
					var escapeRegex = function(s) {
					    return s.replace(/[.*+?^${'$'}()|[\]\\]/g, '\\$&');
					};
					return this.replace(new RegExp(escapeRegex(str), 'g'), newStr);
				};
			}
			if (!Array.prototype.flat) {
				Array.prototype.flat = function(depth) {
					var result = [];
					var maxDepth = depth === undefined ? 1 : Number(depth);
					function flatten(items, currentDepth) {
						for (var i = 0; i < items.length; i++) {
							var item = items[i];
							if (Array.isArray(item) && currentDepth < maxDepth) {
								flatten(item, currentDepth + 1);
							} else {
								result.push(item);
							}
						}
					}
					flatten(this, 0);
					return result;
				};
			}
			if (!Array.prototype.flatMap) {
				Array.prototype.flatMap = function(callback, thisArg) {
					if (typeof callback !== 'function') throw new TypeError('flatMap callback is not a function');
					var mapped = [];
					for (var i = 0; i < this.length; i++) {
						if (i in this) mapped.push(callback.call(thisArg, this[i], i, this));
					}
					return mapped.flat(1);
				};
			}
    """.trimIndent()

    fun polyfillScript(): String = """
			if (typeof globalThis.atob === 'undefined') {
				globalThis.atob = function(str) {
					const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
					let output = '';
					str = String(str).replace(/\s/g, '');
					if (str.length % 4 === 1) throw new Error('Invalid base64 string');
					for (let i = 0; i < str.length;) {
						const enc1 = chars.indexOf(str.charAt(i++));
						const enc2 = chars.indexOf(str.charAt(i++));
						const char3 = str.charAt(i++);
						const char4 = str.charAt(i++);
						const enc3 = char3 ? chars.indexOf(char3) : 64;
						const enc4 = char4 ? chars.indexOf(char4) : 64;
						if (enc1 < 0 || enc2 < 0 || enc3 < 0 || enc4 < 0) {
							throw new Error('Invalid base64 string');
						}
						const chr1 = (enc1 << 2) | (enc2 >> 4);
						const chr2 = ((enc2 & 15) << 4) | (enc3 >> 2);
						const chr3 = ((enc3 & 3) << 6) | enc4;
						output += String.fromCharCode(chr1);
						if (enc3 !== 64 && enc3 !== -1) output += String.fromCharCode(chr2);
						if (enc4 !== 64 && enc4 !== -1) output += String.fromCharCode(chr3);
					}
					return output;
				};
			}
			
			if (typeof globalThis.btoa === 'undefined') {
				globalThis.btoa = function(str) {
					const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
					let output = '';
					str = String(str);
					for (let i = 0; i < str.length;) {
						const chr1 = str.charCodeAt(i++);
						const chr2 = str.charCodeAt(i++);
						const chr3 = str.charCodeAt(i++);
						const enc1 = chr1 >> 2;
						const enc2 = ((chr1 & 3) << 4) | (chr2 >> 4);
						let enc3 = ((chr2 & 15) << 2) | (chr3 >> 6);
						let enc4 = chr3 & 63;
						if (isNaN(chr2)) { enc3 = enc4 = 64; } else if (isNaN(chr3)) { enc4 = 64; }
						output += chars.charAt(enc1) + chars.charAt(enc2) + chars.charAt(enc3) + chars.charAt(enc4);
					}
					return output;
				};
			}
			
			if (typeof globalThis.TextEncoder === 'undefined') {
				globalThis.TextEncoder = function() {
					this.encode = function(str) {
						const utf8 = unescape(encodeURIComponent(str));
						const result = new Uint8Array(utf8.length);
						for (let i = 0; i < utf8.length; i++) result[i] = utf8.charCodeAt(i);
						return result;
					};
				};
			}
			
			if (typeof globalThis.TextDecoder === 'undefined') {
				globalThis.TextDecoder = function() {
					this.decode = function(buffer) {
						const bytes = new Uint8Array(buffer);
						let str = '';
						for (let i = 0; i < bytes.length; i++) str += String.fromCharCode(bytes[i]);
						return decodeURIComponent(escape(str));
					};
				};
			}
			
			if (typeof globalThis.Uint8Array === 'undefined') {
				globalThis.Uint8Array = function(length) {
					const arr = new Array(length);
					for (let i = 0; i < length; i++) arr[i] = 0;
					arr.buffer = new ArrayBuffer(length);
					arr.byteLength = length;
					return arr;
				};
			}
			
			if (typeof globalThis.ArrayBuffer === 'undefined') {
				globalThis.ArrayBuffer = function(length) { this.byteLength = length || 0; };
			}
			
			globalThis.Blob = function(parts, options) {
				this.parts = parts || [];
				this.options = options || {};
				this.size = this.parts.reduce(function(acc, part) { return acc + (part.length || 0); }, 0);
				this.type = this.options.type || '';
			};
			
			globalThis.FormData = function() {
				this.data = {};
				this.append = function(key, value) { if (!this.data[key]) this.data[key] = []; this.data[key].push(value); };
				this.get = function(key) { return this.data[key] ? this.data[key][0] : null; };
				this.getAll = function(key) { return this.data[key] || []; };
				this.has = function(key) { return key in this.data; };
				this.delete = function(key) { delete this.data[key]; };
				this.set = function(key, value) { this.data[key] = [value]; };
				this.entries = function() {
					const entries = [];
					for (const key in this.data) { for (const value of this.data[key]) entries.push([key, value]); }
					return entries;
				};
			};

			// Comprehensive Date polyfill for QuickJS.
			// QuickJS throws "Date value is NaN" from both the constructor (new Date("invalid"))
			// AND from prototype methods (date.toISOString()). We must patch both.
			(function() {
				var _RealDate = Date;
				
				// 1. Wrap constructor to catch throws on invalid date strings
				function SafeDate() {
					var d;
					try {
						if (arguments.length === 0) d = new _RealDate();
						else if (arguments.length === 1) {
							var arg = arguments[0];
							if (typeof arg === 'string') {
								// Try numeric timestamp first
								var num = Number(arg);
								if (!isNaN(num)) {
									d = new _RealDate(num);
								} else {
									// Try ISO-like format: replace common separators
									try { d = new _RealDate(arg); }
									catch(e2) { d = new _RealDate(0); }
								}
							} else {
								d = new _RealDate(arg);
							}
						}
						else if (arguments.length === 2) d = new _RealDate(arguments[0], arguments[1]);
						else if (arguments.length === 3) d = new _RealDate(arguments[0], arguments[1], arguments[2]);
						else d = new _RealDate(arguments[0], arguments[1], arguments[2], arguments[3], arguments[4], arguments[5], arguments[6]);
					} catch(e) {
						d = new _RealDate(0);
					}
					return d;
				}
				SafeDate.now = function() { return _RealDate.now(); };
				SafeDate.parse = function(s) { try { return _RealDate.parse(s); } catch(e) { return NaN; } };
				SafeDate.UTC = function() { try { return _RealDate.UTC.apply(_RealDate, arguments); } catch(e) { return NaN; } };
				SafeDate.prototype = _RealDate.prototype;
				globalThis.Date = SafeDate;
				
				// 2. Patch prototype methods to catch NaN-related throws
				var strMethods = ['toString', 'toISOString', 'toUTCString', 'toDateString',
					'toTimeString', 'toLocaleDateString', 'toLocaleTimeString', 'toLocaleString', 'toJSON',
					'toGMTString'];
				strMethods.forEach(function(method) {
					var orig = _RealDate.prototype[method];
					if (orig) {
						_RealDate.prototype[method] = function() {
							try { return orig.apply(this, arguments); }
							catch(e) { return ''; }
						};
					}
				});
				var numMethods = ['getTime', 'valueOf', 'getFullYear', 'getMonth', 'getDate',
					'getHours', 'getMinutes', 'getSeconds', 'getMilliseconds',
					'getUTCFullYear', 'getUTCMonth', 'getUTCDate', 'getUTCHours',
					'getUTCMinutes', 'getUTCSeconds', 'getUTCMilliseconds',
					'getTimezoneOffset', 'getDay', 'getUTCDay'];
				numMethods.forEach(function(method) {
					var orig = _RealDate.prototype[method];
					if (orig) {
						_RealDate.prototype[method] = function() {
							try { return orig.apply(this, arguments); }
							catch(e) { return NaN; }
						};
					}
				});
			})();

			globalThis.window = globalThis;
			globalThis.location = {
				href: 'about:blank', protocol: 'about:', host: 'blank', hostname: 'blank',
				port: '', pathname: '/blank', search: '', hash: '', origin: 'about:blank',
				toString: function() { return this.href; }
			};
			globalThis.document = {
				location: globalThis.location, URL: 'about:blank', domain: 'blank', referrer: '',
				title: '', cookie: '', documentURI: 'about:blank', baseURI: 'about:blank'
			};
    """.trimIndent()

    fun getPluginErrorLibrary(): String = """
(function() {
	var PluginError = {
		Captcha: 'Captcha error, please open in webview',
		Cloudflare: 'Cloudflare is blocking requests. Try again later.',
		RateLimited: 'Too many requests (429). Please try again later.',
		NotFound: 'Content not found (404), it may have been removed from this source.',
		NovelNotFound: 'Novel not found (404), it may have been removed from this source.',
		ChapterNotFound: 'Chapter not found (404), it may have been removed from this source.',
		AuthRequired: 'Authentication required. Please log in via WebView.',
		EmptyContent: 'No readable content was found.',
		InvalidResponse: 'Invalid response from source.',
		NetworkError: 'Could not reach site, please try to open in webview.'
	};
	var STATUS_TO_CODE = {
		401: PluginError.AuthRequired, 403: PluginError.Cloudflare, 404: PluginError.NotFound,
		429: PluginError.RateLimited, 503: PluginError.Cloudflare
	};
	var CHALLENGE_TITLES = ['bot verification', 'you are being redirected...', 'un instant...', 'one moment...',
		'just a moment...', 'redirecting...', 'attention required! | cloudflare'];
	function hostBase(url) {
		var m = String(url || '').match(/^https?:\/\/([^/?#]+)/i);
		var host = (m ? m[1] : '').toLowerCase().replace(/^www\./, '');
		if (!host) return '';
		var parts = host.split('.');
		if (parts.length > 1) parts.pop();
		return parts.join('.');
	}
	function createPluginError(code, options) {
		var error = new Error((options && options.message) || code);
		error.name = 'PluginError';
		error.code = code;
		if (options && options.status !== undefined) error.status = options.status;
		if (options && options.url) error.url = options.url;
		return error;
	}
	function httpError(status, message, url) {
		var code = STATUS_TO_CODE[status] || PluginError.NetworkError;
		var fallback = code === PluginError.NetworkError && status
			? 'Could not reach site (' + status + '), please try to open in webview.' : code;
		return createPluginError(code, { status: status, message: message || fallback, url: url });
	}
	function checkResponse(response, options) {
		if (response.ok || (options && options.search && response.status === 404)) return response;
		if (response.status === 404 && options && options.notFoundCode) {
			throw createPluginError(options.notFoundCode, {
				status: response.status, message: options.message, url: response.url || undefined
			});
		}
		throw httpError(response.status, options && options.message, response.url || undefined);
	}
	function isChallengeHtml(html, requestUrl, responseUrl) {
		if (requestUrl && responseUrl) {
			var a = hostBase(requestUrl), b = hostBase(responseUrl);
			if (a && b && a !== b) return true;
		}
		var t = String(html || '').match(/<title[^>]*>([^<]*)<\/title>/i);
		var title = t ? t[1].trim().toLowerCase() : '';
		if (!title) return false;
		return CHALLENGE_TITLES.indexOf(title) !== -1 || /\bcloudflare\b/i.test(title);
	}
	function assertNoChallenge(html, requestUrl, responseUrl, message) {
		if (isChallengeHtml(html, requestUrl, responseUrl)) {
			throw createPluginError(PluginError.Captcha, { status: 403, message: message, url: responseUrl || requestUrl });
		}
	}
	function isPluginError(error) {
		if (!(error instanceof Error)) return false;
		var code = error.code;
		return typeof code === 'string' && Object.keys(PluginError).some(function(k) { return PluginError[k] === code; });
	}
	return { PluginError: PluginError, createPluginError: createPluginError, httpError: httpError,
		checkResponse: checkResponse, isChallengeHtml: isChallengeHtml, assertNoChallenge: assertNoChallenge,
		isPluginError: isPluginError };
})()
    """.trimIndent()

    fun moduleStubs(): String = """
			globalThis.__cheerioIdCounter = 0;
			globalThis.__cheerioQueue = [];
			globalThis.__cheerioResults = {};
			
			globalThis.cheerio = ${getNativeCheerioBridge()};
			globalThis.htmlparser2 = ${getHtmlParser2Library()};
			
			// publicUrl via the plugin's own resolveUrl(path, isNovel), when it declares one.
			globalThis.__lnPublicUrl = function(plugin, path, isNovel) {
				try {
					if (plugin && typeof plugin.resolveUrl === 'function' && path) {
						var r = plugin.resolveUrl(String(path), isNovel);
						if (typeof r === 'string' && r) return r;
					}
				} catch (e) {}
				return undefined;
			};
			globalThis.__lnWithPublicUrl = function(plugin, items) {
				if (!Array.isArray(items)) return items;
				return items.map(function(item) {
					if (!item || typeof item !== 'object') return item;
					var u = globalThis.__lnPublicUrl(plugin, item.path, true);
					return u ? Object.assign({}, item, { publicUrl: u }) : item;
				});
			};
			// The plugin's declared imageRequestInit.headers as a flat string map ('referrer' is treated as Referer).
			globalThis.__lnImageHeaders = function(plugin) {
				var out = {};
				try {
					var h = plugin && plugin.imageRequestInit && plugin.imageRequestInit.headers;
					if (h && typeof h.forEach === 'function' && typeof h.get === 'function') {
						h.forEach(function(v, k) { out[String(k)] = String(v); });
					} else if (h && typeof h === 'object') {
						Object.keys(h).forEach(function(k) { if (h[k] != null) out[k] = String(h[k]); });
					}
				} catch (e) {}
				return out;
			};
			globalThis.__libs_novelStatus = ${getNovelStatusLibrary()};
			globalThis.__libs_filterInputs = ${getFilterInputsLibrary()};
			globalThis.__libs_dayjs = ${getDayjsLibrary()};
			globalThis.__libs_aes = ${getAesLibrary()};
			globalThis.__libs_pluginError = ${getPluginErrorLibrary()};
			globalThis.__libs_storage = (function() {
				function read(key, raw) {
					var s = __lnStorageGet(String(key));
					if (!s) return undefined;
					var item;
					try { item = JSON.parse(s); } catch (e) { return undefined; }
					if (item.expires && Date.now() > item.expires) {
						__lnStorageDelete(String(key));
						return undefined;
					}
					return raw ? item : item.value;
				}
				var storage = {
					set: function(key, value, expires) {
						var item = {
							created: new Date().toISOString(),
							value: value,
							expires: expires instanceof Date ? expires.getTime() : expires
						};
						__lnStorageSet(String(key), JSON.stringify(item));
					},
					get: read,
					delete: function(key) { __lnStorageDelete(String(key)); },
					getAllKeys: function() { return JSON.parse(__lnStorageKeys() || '[]'); },
					clearAll: function() { this.getAllKeys().forEach(function(k) { __lnStorageDelete(k); }); }
				};
				// WebView-captured storage has no equivalent here; same "nothing captured" answer LNReader gives.
				var web = { get: function() { return undefined; } };
				return { storage: storage, localStorage: web, sessionStorage: web };
			})();
			
			// LNReader's @libs/fetch applies request defaults to absent/plain-record headers.
			// An explicit Headers instance is authoritative; the platform supplies its configured User-Agent.
			// The transport owns connection management and content encoding, and this is not a browser fetch.
			function lnLibraryFetchInit(options) {
				var init = Object.assign({}, options || {});
				var provided = init.headers;
				if (typeof globalThis.Headers === 'function' && provided instanceof globalThis.Headers) return init;
				var headers = Object.assign({}, provided || {});
				var keys = Object.keys(headers).map(function(key) { return key.toLowerCase(); });
				var defaults = { 'Accept': '*/*', 'Accept-Language': '*', 'Cache-Control': 'max-age=0' };
				Object.keys(defaults).forEach(function(key) {
					if (keys.indexOf(key.toLowerCase()) === -1) headers[key] = defaults[key];
				});
				init.headers = headers;
				return init;
			}

			// Module stubs for LNReader plugin imports
			if (typeof globalThis.require === 'undefined') {
				globalThis.require = function(name) {
					console.log('REQUIRE:', name);
					if (name === '@libs/fetch') return {
						fetchApi: function(url, options) { return globalThis.fetch(url, lnLibraryFetchInit(options)); },
						// Mirrors LNReader: '' on any failure / non-2xx, optional charset for legacy sites.
						fetchText: function(url, options, encoding) {
							var init = lnLibraryFetchInit(options);
							if (encoding) init.__responseCharset = encoding;
							return globalThis.fetch(url, init).then(function(res) {
								return res.ok ? res.text() : '';
							}).catch(function() { return ''; });
						},
						fetchProto: function(protoInit, url, options) { return globalThis.fetchProto(protoInit, url, lnLibraryFetchInit(options)); },
						// The page rendered in a hidden web view, where the platform has one; otherwise absent, so plugins
						// take the fallback they keep for apps without it (`typeof fetchViaWebview !== 'function'`).
						fetchViaWebview: typeof globalThis.__lnWebviewFetch === 'function' ? globalThis.__lnWebviewFetch : undefined,
						fetchFile: function(url) { return globalThis.fetch(url).then(function(res) { return res.text(); }); }
					};
					if (name === '@libs/novelStatus') return globalThis.__libs_novelStatus;
					if (name === '@libs/filterInputs') return globalThis.__libs_filterInputs;
					if (name === '@libs/aes') return globalThis.__libs_aes;
					
					if (name === '@libs/storage') return globalThis.__libs_storage;
					if (name === '@libs/defaultCover') return {
						defaultCover: 'https://github.com/lnreader/lnreader-plugins/blob/master/public/static/coverNotAvailable.webp?raw=true'
					};
					if (name === '@libs/isAbsoluteUrl' || name === '@libs/isUrlAbsolute') return {
						isUrlAbsolute: function(url) {
							if (url) {
								if (url.indexOf('//') === 0) return true;
								if (url.indexOf('://') === -1) return false;
								if (url.indexOf('.') === -1) return false;
								if (url.indexOf('/') === -1) return false;
								if (url.indexOf(':') > url.indexOf('/')) return false;
								if (url.indexOf('://') < url.indexOf('.')) return true;
							}
							return false;
						}
					};
					if (name === 'urlencode') return {
						encode: function(str) { return encodeURIComponent(String(str)); },
						decode: function(str) { try { return decodeURIComponent(String(str)); } catch (e) { return String(str); } }
					};
					if (name === '@libs/utils') return {
						utf8ToBytes: function(str) { return new TextEncoder().encode(String(str)); },
						bytesToUtf8: function(bytes) { return new TextDecoder().decode(bytes); }
					};
					if (name === '@libs/pluginError') return globalThis.__libs_pluginError;

					if (name === 'htmlparser2') return globalThis.htmlparser2;
					if (name === 'cheerio') return globalThis.cheerio;
					if (name === 'dayjs') return globalThis.__libs_dayjs;
					
					// Return a dummy proxy that absorbs any property access without throwing
					return new Proxy(function() {}, {
						get: function(target, prop) {
							if (prop === Symbol.toPrimitive) return () => '';
							if (prop === 'then') return undefined; // Prevent infinite promise resolving loops 
							if (prop === 'toJSON') return undefined; // Prevent infinite recursion during JSON.stringify
							console.log('PROXY GET:', name, prop ? String(prop) : 'unknown');
							return new Proxy(function() {}, this);
						},
						apply: function(target, thisArg, argumentsList) {
							console.log('PROXY CALL:', name);
							return new Proxy(function() {}, this);
						},
						construct: function(target, args) {
							console.log('PROXY CONSTRUCT:', name);
							return new Proxy(function() {}, this);
						}
					});
				};
			}
			// CommonJS module support
			if (typeof globalThis.exports === 'undefined') {
				globalThis.exports = {};
			}
			if (typeof globalThis.module === 'undefined') {
				globalThis.module = { exports: globalThis.exports };
			}
			// Timers polyfill
			if (typeof globalThis.setTimeout === 'undefined') {
				globalThis.setTimeout = function(fn) { fn(); return 1; };
				globalThis.clearTimeout = function() {};
				globalThis.setInterval = function(fn) { fn(); return 1; };
				globalThis.clearInterval = function() {};
			}
    """.trimIndent()

    fun getNativeCheerioBridge(): String = """
			{
				load: function(html) {
					const docIdStr = globalThis.__nativeCheerio('parse', html);
					const docId = parseInt(docIdStr);
					
					// Bumped on every DOM write so that older selections stop answering from their query-time text.
					let domVersion = 0;

					// The single-node selection handed to each/map/filter callbacks.
					function wrapNode(item) {
						const wrapper = createSelection(parseInt(item.id), {
							items: [item], text: item.text, html: item.html, attrs: item.attrs || {}
						});
						wrapper.nodeType = item.type === 'text' ? 3 : (item.type === 'comment' ? 8 : 1);
						return wrapper;
					}

					function createSelection(parentId, result) {
						const createdVersion = domVersion;
						function markMutated() {
							result._mutated = true;
							domVersion++;
						}
						function parseQuery(targetId, selector) {
							const resultStr = globalThis.__nativeCheerio('query', targetId, selector || '');
							let r = {items:[]};
							try { r = JSON.parse(resultStr); } catch (e) {}
							return r;
						}
						function selectionFromItems(items) {
							items = items || [];
							return createSelection(parentId, {
								items: items,
								text: items.map(function(item) { return item.text || ''; }).join(' '),
								html: items.map(function(item) { return item.html || ''; }).join(''),
								attrs: items[0] ? (items[0].attrs || {}) : {}
							});
						}

						const sel = {
							_parentId: parentId,
							_result: result,
							text: function(val) {
								if (val !== undefined) {
									if (result.items) {
										result.items.forEach(function(item) {
											globalThis.__nativeCheerio('mutate', item.id, 'setText', String(val));
										});
									}
									result.text = String(val);
									markMutated();
									return this;
								}
								if (result._mutated || createdVersion !== domVersion) {
									return (result.items || []).map(function(item) {
										// Text and comment nodes from contents() have no element to query.
										if (item.type && item.type !== 'tag') return item.data || '';
										return globalThis.__nativeCheerio('query', item.id, '__text__') || '';
									}).join('');
								}
								if (result.text !== undefined) return result.text;
								if (result.items && result.items.length > 0) {
									return result.items.map(function(item) { return item.text || ''; }).join('');
								}
								return '';
							},
							attr: function(name, val) {
								if (val !== undefined) {
									if (result.items) {
										result.items.forEach(function(item) {
											globalThis.__nativeCheerio('mutate', item.id, 'setAttr', name, String(val));
										});
									}
									if (result.attrs) result.attrs[name] = String(val);
									return this;
								}
								return (result.attrs && result.attrs[name]) || '';
							},
							removeAttr: function(name) {
								if (result.items) {
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'removeAttr', String(name));
									});
								}
								if (result.attrs) delete result.attrs[name];
								return this;
							},
							val: function(v) {
								if (v !== undefined) {
									return this.attr('value', v);
								}
								return this.attr('value');
							},
							html: function(val) {
								if (val !== undefined) {
									if (result.items) {
										result.items.forEach(function(item) {
											globalThis.__nativeCheerio('mutate', item.id, 'setHtml', String(val));
										});
									}
									result.html = String(val);
									markMutated();
									return this;
								}
								if (result.html !== undefined) return result.html;
								if (result.items && result.items.length > 0) {
									return result.items.map(function(item) { return item.html || ''; }).join('');
								}
								return '';
							},
							replaceWith: function(content) {
								if (result.items) {
									markMutated();
									const valStr = typeof content === 'function' ? '' : String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'replaceWith', valStr);
									});
								}
								return this;
							},
							before: function(content) {
								if (result.items) {
									markMutated();
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'before', valStr);
									});
								}
								return this;
							},
							after: function(content) {
								if (result.items) {
									markMutated();
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'after', valStr);
									});
								}
								return this;
							},
							append: function(content) {
								if (result.items) {
									markMutated();
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'append', valStr);
									});
								}
								return this;
							},
							prepend: function(content) {
								if (result.items) {
									markMutated();
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'prepend', valStr);
									});
								}
								return this;
							},
							empty: function() {
								if (result.items) {
									markMutated();
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'empty', '');
									});
								}
								return this;
							},
							wrap: function(content) {
								if (result.items) {
									markMutated();
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'wrap', valStr);
									});
								}
								return this;
							},
							unwrap: function() {
								if (result.items) {
									markMutated();
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'unwrap', '');
									});
								}
								return this;
							},
							addClass: function(cls) {
								if (result.items) {
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'addClass', String(cls));
									});
								}
								return this;
							},
							removeClass: function(cls) {
								if (result.items) {
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'removeClass', String(cls));
									});
								}
								return this;
							},
							toggleClass: function(cls) {
								if (result.items) {
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'toggleClass', String(cls));
									});
								}
								return this;
							},
							find: function(subSelector) {
								if (result.items && result.items.length > 0) {
									let items = [];
									result.items.forEach(function(item) {
										const r = parseQuery(parseInt(item.id), subSelector || '');
										if (r.items) items = items.concat(r.items);
									});
									return selectionFromItems(items);
								}
								return createSelection(parentId, parseQuery(parentId, subSelector || ''));
							},
							is: function(sel) {
								if (!result.items || result.items.length === 0) return false;
								for (let i = 0; i < result.items.length; i++) {
									const flag = globalThis.__nativeCheerio('query', result.items[i].id, '__is__:' + sel);
									if (flag === 'true') return true;
								}
								return false;
							},
							hasClass: function(name) {
								const classes = (this.attr('class') || '').split(/\s+/);
								return classes.indexOf(name) >= 0;
							},
							has: function(selector) {
								if (!result.items) return createSelection(parentId, {items:[]});
								const filtered = result.items.filter(function(item) {
									const r = parseQuery(parseInt(item.id), selector || '');
									return r.items && r.items.length > 0;
								});
								return selectionFromItems(filtered);
							},
							add: function(other) {
								let otherItems = [];
								if (typeof other === 'string') {
									const r = parseQuery(docId, other);
									otherItems = r.items || [];
								} else if (other && other._result && other._result.items) {
									otherItems = other._result.items;
								} else if (other && other.items) {
									otherItems = other.items;
								}
								const currentItems = (result.items || []).slice();
								const existingIds = new Set(currentItems.map(function(it) { return it.id; }));
								otherItems.forEach(function(it) {
									if (!existingIds.has(it.id)) {
										currentItems.push(it);
									}
								});
								return selectionFromItems(currentItems);
							},
							prop: function(name) {
								if (name === 'tagName' || name === 'nodeName') {
									const item = result.items && result.items[0];
									return item && item.tagName ? String(item.tagName).toUpperCase() : undefined;
								}
								return this.attr(name);
							},
							data: function(name) {
								if (!name) return {};
								return this.attr('data-' + name);
							},
							parent: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__parent__:' + subSel) : '__parent__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							parents: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__parents__:' + subSel) : '__parents__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							next: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__next__:' + subSel) : '__next__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							nextAll: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__nextAll__:' + subSel) : '__nextAll__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							nextUntil: function(stopSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								return createSelection(docId, parseQuery(result.items[0].id, '__nextUntil__:' + (stopSel || '')));
							},
							prevUntil: function(stopSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								return createSelection(docId, parseQuery(result.items[0].id, '__prevUntil__:' + (stopSel || '')));
							},
							toString: function() {
								if (!result.items) return '';
								return result.items.map(function(item) {
									return globalThis.__nativeCheerio('outerHtml', item.id) || '';
								}).join('');
							},
							prev: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__prev__:' + subSel) : '__prev__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							prevAll: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__prevAll__:' + subSel) : '__prevAll__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							siblings: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__siblings__:' + subSel) : '__siblings__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							closest: function(sel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								return createSelection(docId, parseQuery(result.items[0].id, '__closest__:' + (sel || '')));
							},
							children: function(subSel) {
								if (!result.items || result.items.length === 0) return createSelection(parentId, {items:[]});
								const q = subSel ? ('__children__:' + subSel) : '__children__';
								return createSelection(docId, parseQuery(result.items[0].id, q));
							},
							contents: function() {
								let items = [];
								(result.items || []).forEach(function(item) {
									const nodes = JSON.parse(globalThis.__nativeCheerio('contents', item.id));
									items = items.concat(nodes.items || []);
								});
								return selectionFromItems(items);
							},
							remove: function(subSel) {
								if (result.items) {
									markMutated();
									result.items.forEach(function(item) {
										if (!subSel || globalThis.__nativeCheerio('query', item.id, '__is__:' + subSel) === 'true') {
											globalThis.__nativeCheerio('mutate', item.id, 'remove', '');
										}
									});
								}
								return this;
							},
							slice: function(start, end) {
								if (!result.items) return createSelection(parentId, {items:[]});
								return selectionFromItems(result.items.slice(start, end));
							},
							not: function(selector) {
								if (!result.items) return createSelection(parentId, {items:[]});
								if (typeof selector !== 'string') return this;
								const items = result.items.filter(function(item) {
									const flag = globalThis.__nativeCheerio('query', item.id, '__is__:' + selector);
									return flag !== 'true';
								});
								return selectionFromItems(items);
							},
							first: function() {
								if (!result.items || result.items.length === 0) return this;
								return selectionFromItems([result.items[0]]);
							},
							last: function() {
								if (!result.items || result.items.length === 0) return this;
								const lastIdx = result.items.length - 1;
								return selectionFromItems([result.items[lastIdx]]);
							},
							eq: function(index) {
								if (!result.items) return createSelection(parentId, {items:[]});
								let idx = index || 0;
								if (idx < 0) idx = result.items.length + idx;
								if (!result.items[idx]) return createSelection(parentId, {items:[]});
								return selectionFromItems([result.items[idx]]);
							},
							each: function(callback) {
								if (result.items) {
									result.items.forEach(function(item, index) {
										const itemObj = wrapNode(item);
										callback.call(itemObj, index, itemObj);
									});
								}
								return this;
							},
							filter: function(callback) {
								if (!result.items) return createSelection(parentId, {items:[]});
								if (typeof callback === 'function') {
									const results = [];
									result.items.forEach(function(item, index) {
										const itemObj = wrapNode(item);
										if (callback.call(itemObj, index, itemObj)) {
											results.push(item);
										}
									});
									return selectionFromItems(results);
								} else if (typeof callback === 'string') {
									const sel = callback;
									const results = result.items.filter(function(item) {
										return globalThis.__nativeCheerio('query', item.id, '__is__:' + sel) === 'true';
									});
									return selectionFromItems(results);
								}
								return this;
							},
							map: function(callback) {
								const results = [];
								if (result.items) {
									result.items.forEach(function(item, index) {
										const itemObj = wrapNode(item);
										const value = callback.call(itemObj, index, itemObj);
										if (value !== null && value !== undefined) {
											results.push(value);
										}
									});
								}
								return { get: function() { return results; }, toArray: function() { return results; } };
							},
							get: function(index) {
								if (!result.items) return null;
								if (index === undefined) return result.items;
								let idx = index;
								if (idx < 0) idx = result.items.length + idx;
								return result.items[idx] || null;
							},
							toArray: function() {
								return result.items || [];
							},
							clone: function() {
								return selectionFromItems(result.items ? result.items.slice() : []);
							},
							length: (result.items ? result.items.length : 0)
						};

						if (result.items) {
							for (let i = 0; i < result.items.length; i++) {
								sel[i] = result.items[i];
							}
						}

						if (typeof Proxy !== 'undefined') {
							return new Proxy(sel, {
								get: function(target, prop, receiver) {
									if (prop in target) {
										return target[prop];
									}
									if (typeof prop === 'symbol' || prop === 'inspect' || prop === 'valueOf' || prop === 'toString') {
										return target[prop];
									}
									if (prop === 'then' || prop === 'toJSON') {
										return undefined;
									}
									if (typeof prop === 'string' && /^\d+$/.test(prop)) {
										return undefined;
									}
									return function() {
										return receiver;
									};
								}
							});
						}

						return sel;
					}
					
					var ${'$'} = function(selector) {
						if (typeof selector === 'object' && selector !== null) {
							if (selector._parentId !== undefined) {
								return selector;
							}
							if (selector.id !== undefined) {
								return createSelection(docId, {
									items: [selector],
									text: selector.text || '',
									html: selector.html || '',
									attrs: selector.attrs || {}
								});
							}
							if (Array.isArray(selector)) {
								return createSelection(docId, {
									items: selector,
									text: selector.map(function(s) { return s.text || ''; }).join(' '),
									html: selector.map(function(s) { return s.html || ''; }).join(''),
									attrs: selector[0] ? (selector[0].attrs || {}) : {}
								});
							}
						}
						if (typeof selector === 'string') {
							const trimmed = selector.trim();
							if (trimmed.startsWith('<') && trimmed.endsWith('>')) {
								const fragDocIdStr = globalThis.__nativeCheerio('parse', trimmed);
								const fragDocId = parseInt(fragDocIdStr);
								const fragResStr = globalThis.__nativeCheerio('query', fragDocId, '*');
								let fragRes = {items:[]};
								try { fragRes = JSON.parse(fragResStr); } catch (e) {}
								return createSelection(fragDocId, fragRes);
							}
						}
						const resultStr = globalThis.__nativeCheerio('query', docId, selector || '');
						let result = {items:[]};
						try {
							result = JSON.parse(resultStr);
						} catch (e) {}
						
						return createSelection(docId, result);
					};
					${'$'}.text = function() {
						return globalThis.__nativeCheerio('query', docId, '__root_text__') || '';
					};
					${'$'}.html = function(node) {
						if (node && node.id !== undefined) {
							return globalThis.__nativeCheerio('outerHtml', node.id) || '';
						}
						if (Array.isArray(node)) {
							return node.map(function(item) { return ${'$'}.html(item); }).join('');
						}
						if (node && node._result) return ${'$'}.html(node._result.items || []);
						return globalThis.__nativeCheerio('query', docId, '__root_html__') || '';
					};
					${'$'}.root = function() {
						return createSelection(docId, {
							items: [{ id: String(docId), text: ${'$'}.text(), html: ${'$'}.html(), attrs: {}, tagName: 'root' }],
							text: ${'$'}.text(),
							html: ${'$'}.html(),
							attrs: {}
						});
					};
					return ${'$'};
				}
			}
    """.trimIndent()

    fun getHtmlParser2Library(): String = """
			(function() {
				const voidElements = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'param', 'source', 'track', 'wbr']);
				const namedEntities = {
					amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: '\u00a0', ensp: '\u2002', emsp: '\u2003',
					thinsp: '\u2009', shy: '\u00ad', ndash: '\u2013', mdash: '\u2014', lsquo: '\u2018', rsquo: '\u2019',
					sbquo: '\u201a', ldquo: '\u201c', rdquo: '\u201d', bdquo: '\u201e', hellip: '\u2026', middot: '\u00b7',
					bull: '\u2022', laquo: '\u00ab', raquo: '\u00bb', copy: '\u00a9', reg: '\u00ae', trade: '\u2122',
					deg: '\u00b0', times: '\u00d7', eacute: '\u00e9'
				};
				function decodeEntities(value) {
					return value.replace(/&(#[xX][0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);/g, function(entity, body) {
						if (body.charAt(0) !== '#') {
							return Object.prototype.hasOwnProperty.call(namedEntities, body) ? namedEntities[body] : entity;
						}
						const isHex = body.charAt(1) === 'x' || body.charAt(1) === 'X';
						const code = parseInt(body.substring(isHex ? 2 : 1), isHex ? 16 : 10);
						return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : entity;
					});
				}
				return {
					Parser: function(handlers, options) {
						const self = this;
						// Comments and declarations come first so their content is never reported as text.
						const tokenRegex = /<!--[\s\S]*?(?:-->|(?![\s\S]))|<[!?][^>]*>|<(\/?)([a-zA-Z][\w:-]*)((?:[^>=]|=\s*"[^"]*"|=\s*'[^']*'|=(?!\s*["']))*)>/g;
						let buffer = '';
						let position = 0;
						let rawTag = null;
						let paused = false;
						let ended = false;
						let finished = false;

						this.handlers = handlers || {};
						this.options = options || {};
						this.isVoidElement = function(tagName) { return voidElements.has(tagName.toLowerCase()); };

						function emitText(text, decode) {
							if (text && self.handlers.ontext) self.handlers.ontext(decode ? decodeEntities(text) : text);
						}

						function emitTag(isClosing, tagName, attrsStr) {
							if (isClosing) {
								if (self.handlers.onclosetag) self.handlers.onclosetag(tagName);
								return;
							}
							const attrs = {};
							const attrRegex = /([^\s"'=<>\/]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+)))?/g;
							let attr;
							while ((attr = attrRegex.exec(attrsStr)) !== null) {
								attrs[attr[1].toLowerCase()] = decodeEntities(attr[2] || attr[3] || attr[4] || '');
							}
							const isSelfClosing = attrsStr.trim().endsWith('/');
							if ((tagName === 'script' || tagName === 'style') && !isSelfClosing) rawTag = tagName;
							if (self.handlers.onopentag) self.handlers.onopentag(tagName, attrs);
							if ((voidElements.has(tagName) || isSelfClosing) && self.handlers.onclosetag) {
								self.handlers.onclosetag(tagName);
							}
						}

						// Every callback may call pause(), so the flag is checked again before each token.
						function parse() {
							while (!paused && position < buffer.length) {
								if (rawTag) {
									const closing = new RegExp('</' + rawTag, 'ig');
									closing.lastIndex = position;
									const found = closing.exec(buffer);
									const text = buffer.substring(position, found ? found.index : buffer.length);
									position = found ? found.index : buffer.length;
									rawTag = null;
									emitText(text, false);
									continue;
								}
								tokenRegex.lastIndex = position;
								const match = tokenRegex.exec(buffer);
								const textEnd = match ? match.index : buffer.length;
								if (textEnd > position) {
									const text = buffer.substring(position, textEnd);
									position = textEnd;
									emitText(text, true);
									continue;
								}
								position = tokenRegex.lastIndex;
								if (match[2]) emitTag(match[1] === '/', match[2].toLowerCase(), match[3]);
							}
						}

						function finish() {
							if (!ended || paused || finished) return;
							finished = true;
							if (self.handlers.onend) self.handlers.onend();
						}

						this.write = function(html) {
							buffer = buffer.substring(position) + html;
							position = 0;
							parse();
						};
						this.pause = function() {
							paused = true;
						};
						this.resume = function() {
							if (!paused) return;
							paused = false;
							parse();
							finish();
						};
						this.end = function(html) {
							if (html) self.write(html);
							ended = true;
							finish();
						};
					}
				};
			})()
    """.trimIndent()

    fun getNovelStatusLibrary(): String = """
			(function() {
				return {
					NovelStatus: {
						Unknown: 0,
						Ongoing: 1,
						Completed: 2,
						Licensed: 3,
						PublishingFinished: 4,
						Cancelled: 5,
						OnHiatus: 6
					}
				};
			})()
    """.trimIndent()

    fun getFilterInputsLibrary(): String = """
			(function() {
				return {
					FilterTypes: {
						Picker: 'Picker',
						Text: 'Text',
						TextInput: 'Text',
						Switch: 'Switch',
						Checkbox: 'Checkbox',
						CheckboxGroup: 'Checkbox',
						ExcludableCheckbox: 'ExcludableCheckbox',
						ExcludableCheckboxGroup: 'XCheckbox',
						TriState: 'TriState',
						Sort: 'Sort',
						Title: 'Title'
					}
				};
			})()
    """.trimIndent()

    fun getAesLibrary(): String = """
			(function() {
				function bytesToBase64(bytes) {
					var binary = '';
					for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
					return btoa(binary);
				}
				function base64ToBytes(base64) {
					var binary = atob(base64 || '');
					var bytes = new Uint8Array(binary.length);
					for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i) & 255;
					return bytes;
				}
				return {
					gcm: function(key, iv) {
						return {
							decrypt: function(data) {
								var result = __nativeAesGcmDecrypt(
									bytesToBase64(key || new Uint8Array(0)),
									bytesToBase64(iv || new Uint8Array(0)),
									bytesToBase64(data || new Uint8Array(0))
								);
								if (!result) throw new Error('AES-GCM decrypt failed');
								return base64ToBytes(result);
							}
						};
					}
				};
			})()
    """.trimIndent()

    fun getDayjsLibrary(): String = """
			(function() {
				function createDay(value) {
					var date = value === undefined || value === null || value === '' ? new Date() : new Date(value);
					var valid = !isNaN(date.getTime());
					function api() {}
					api.subtract = function(amount, unit) {
						if (!valid) return api;
						amount = Number(amount || 0);
						unit = String(unit || '').toLowerCase();
						if (unit.indexOf('second') === 0) date = new Date(date.getTime() - amount * 1000);
						else if (unit.indexOf('minute') === 0) date = new Date(date.getTime() - amount * 60 * 1000);
						else if (unit.indexOf('hour') === 0) date = new Date(date.getTime() - amount * 60 * 60 * 1000);
						else if (unit.indexOf('day') === 0) date = new Date(date.getTime() - amount * 24 * 60 * 60 * 1000);
						else if (unit.indexOf('week') === 0) date = new Date(date.getTime() - amount * 7 * 24 * 60 * 60 * 1000);
						else if (unit.indexOf('month') === 0) date.setMonth(date.getMonth() - amount);
						else if (unit.indexOf('year') === 0) date.setFullYear(date.getFullYear() - amount);
						return api;
					};
					api.format = function(pattern) {
						if (!valid) return 'Invalid Date';
						var yyyy = String(date.getFullYear());
						var mm = String(date.getMonth() + 1).padStart(2, '0');
						var dd = String(date.getDate()).padStart(2, '0');
						if (pattern === 'LL') return yyyy + '-' + mm + '-' + dd;
						return yyyy + '-' + mm + '-' + dd;
					};
					api.toDate = function() { return date; };
					api.valueOf = function() { return valid ? date.getTime() : NaN; };
					return api;
				}
				createDay.default = createDay;
				createDay.__esModule = true;
				return createDay;
			})()
    """.trimIndent()

    fun fetchScript(): String = """
			class Headers {
				constructor(init) {
					this.map = {};
					if (init) {
						if (typeof init.forEach === 'function') {
							init.forEach((value, key) => this.append(key, value));
						} else {
							for (const key in init) {
								this.append(key, init[key]);
							}
						}
					}
				}
				append(key, value) {
					const k = key.toLowerCase();
					if (this.map[k]) {
						this.map[k] += ', ' + value;
					} else {
						this.map[k] = value;
					}
				}
				set(key, value) {
					this.map[key.toLowerCase()] = value;
				}
				get(key) {
					return this.map[key.toLowerCase()] || null;
				}
				has(key) {
					return this.map.hasOwnProperty(key.toLowerCase());
				}
				delete(key) {
					delete this.map[key.toLowerCase()];
				}
				forEach(callback) {
					for (const key in this.map) {
						callback(this.map[key], key, this);
					}
				}
				toJSON() {
					return this.map;
				}
			}
			globalThis.Headers = Headers;
			
			globalThis.fetchApi = async function(url, init) {
				if (init && init.body && typeof init.body === 'object') {
					var b = init.body;
					var pairs = null;
					if (typeof b.entries === 'function' && b.data && typeof b.append === 'function') {
						// FormData polyfill: JSON.stringify would emit its internal {data:{...}} map.
						pairs = b.entries();
					} else if (typeof b.toString === 'function' && typeof b.append === 'function') {
						// URLSearchParams
						pairs = null;
						init = Object.assign({}, init, { body: b.toString() });
					}
					if (pairs) {
						var encoded = pairs.map(function(kv) {
							return encodeURIComponent(kv[0]) + '=' + encodeURIComponent(String(kv[1]));
						}).join('&');
						var h = Object.assign({}, init.headers && typeof init.headers.toJSON === 'function' ? init.headers.toJSON() : (init.headers || {}));
						var hasCt = Object.keys(h).some(function(k) { return k.toLowerCase() === 'content-type'; });
						if (!hasCt) h['Content-Type'] = 'application/x-www-form-urlencoded; charset=UTF-8';
						init = Object.assign({}, init, { body: encoded, headers: h });
					}
				}
				var initStr = init ? JSON.stringify(init) : "{}";
				var responseStr = await __nativeFetch(url, initStr);
				var response = responseStr ? JSON.parse(responseStr) : {};
				
				if (response.error) {
					return Promise.reject(new Error(response.error));
				}
				
				return Promise.resolve(globalThis.__makeResponse(response));
			};

			globalThis.__makeResponse = function(response) {
				var resObj = {
					ok: response.ok,
					status: response.status,
					statusText: response.statusText,
					url: response.url,
					redirected: !!response.redirected,
					headers: new Headers(response.headers || {}),
					bodyUsed: false
				};
				function bytes() {
					if (response.bodyBase64) {
						var bin = atob(response.bodyBase64);
						var arr = new Uint8Array(bin.length);
						for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i) & 255;
						return arr;
					}
					return new TextEncoder().encode(response.text || '');
				}
				resObj.text = function() { return Promise.resolve(response.text || ''); };
				resObj.json = function() {
					try {
						return Promise.resolve(JSON.parse(response.text || '{}'));
					} catch(e) {
						return Promise.reject(e);
					}
				};
				resObj.arrayBuffer = function() {
					var u8 = bytes();
					return Promise.resolve(u8.buffer.slice(u8.byteOffset, u8.byteOffset + u8.byteLength));
				};
				resObj.blob = function() {
					var u8 = bytes();
					return Promise.resolve({
						size: u8.length,
						type: (response.headers && (response.headers['content-type'] || response.headers['Content-Type'])) || '',
						arrayBuffer: function() { return Promise.resolve(u8.buffer.slice(u8.byteOffset, u8.byteOffset + u8.byteLength)); },
						text: function() { return Promise.resolve(response.text || ''); }
					});
				};
				resObj.clone = function() { return globalThis.__makeResponse(response); };
				return resObj;
			};

			globalThis.fetch = function(url, init) {
				return globalThis.fetchApi(url, init);
			};

			${getProtoFetchScript()}
    """.trimIndent()

    fun getProtoFetchScript(): String = """
			(function() {
				function bytesToBase64(bytes) {
					var binary = '';
					for (var i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
					return btoa(binary);
				}

				function base64ToBytes(base64) {
					var binary = atob(base64 || '');
					var bytes = new Uint8Array(binary.length);
					for (var i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i) & 255;
					return bytes;
				}

				function copyBytes(bytes, start, end) {
					start = Math.max(0, start || 0);
					end = Math.min(bytes.length, end === undefined ? bytes.length : end);
					var result = new Uint8Array(Math.max(0, end - start));
					for (var i = start; i < end; i++) result[i - start] = bytes[i];
					return result;
				}

				function parseProtoSchema(proto) {
					var messages = {};
					var cleaned = String(proto || '').replace(/\/\/.*$/gm, '');
					function stripNestedTypeBlocks(body) {
						var result = '';
						var pos = 0;
						var blockRegex = /\b(message|enum)\s+\w+\s*\{/g;
						var match;
						while ((match = blockRegex.exec(body)) !== null) {
							result += body.substring(pos, match.index);
							var depth = 1;
							var end = blockRegex.lastIndex;
							while (end < body.length && depth > 0) {
								var ch = body.charAt(end++);
								if (ch === '{') depth++;
								else if (ch === '}') depth--;
							}
							pos = end;
							blockRegex.lastIndex = end;
						}
						result += body.substring(pos);
						return result;
					}
					function collectMessages(source) {
						var messageRegex = /message\s+(\w+)\s*\{/g;
						var match;
						while ((match = messageRegex.exec(source)) !== null) {
							var name = match[1];
							var bodyStart = messageRegex.lastIndex;
							var depth = 1;
							var pos = bodyStart;
							while (pos < source.length && depth > 0) {
								var ch = source.charAt(pos++);
								if (ch === '{') depth++;
								else if (ch === '}') depth--;
							}
							var body = source.substring(bodyStart, pos - 1);
							parseMessage(name, body);
							collectMessages(body);
							messageRegex.lastIndex = pos;
						}
					}
					function parseMessage(name, body) {
						var fields = {};
						var ownBody = stripNestedTypeBlocks(body);
						var fieldRegex = /^\s*(optional|repeated)?\s*([.\w]+)\s+(\w+)\s*=\s*(\d+)/gm;
						var field;
						while ((field = fieldRegex.exec(ownBody)) !== null) {
							fields[Number(field[4])] = {
								rule: field[1] || '',
								type: field[2].split('.').pop(),
								name: field[3]
							};
						}
						messages[name] = fields;
					}
					collectMessages(cleaned);
					return messages;
				}

				function writeVarint(value, out) {
					var n = Number(value || 0);
					if (n < 0) n = 0xffffffff + n + 1;
					while (n > 127) {
						out.push((n & 127) | 128);
						n = Math.floor(n / 128);
					}
					out.push(n & 127);
				}

				function readVarint(bytes, state) {
					var shift = 0;
					var result = 0;
					while (state.pos < bytes.length) {
						var b = bytes[state.pos++];
						result += (b & 127) * Math.pow(2, shift);
						if ((b & 128) === 0) break;
						shift += 7;
					}
					return result;
				}

				function writeLengthDelimited(payload, out) {
					writeVarint(payload.length, out);
					for (var i = 0; i < payload.length; i++) out.push(payload[i]);
				}

				function utf8Encode(str) {
					var encoded = unescape(encodeURIComponent(String(str)));
					var bytes = [];
					for (var i = 0; i < encoded.length; i++) bytes.push(encoded.charCodeAt(i));
					return bytes;
				}

				function utf8Decode(bytes) {
					var str = '';
					for (var i = 0; i < bytes.length; i++) str += String.fromCharCode(bytes[i]);
					try {
						return decodeURIComponent(escape(str));
					} catch (e) {
						return str;
					}
				}

				function isMessageType(schema, type) {
					return !!schema[type];
				}

				function scalarWireType(type) {
					if (type === 'string' || type === 'bytes') return 2;
					if (type === 'sfixed32' || type === 'fixed32' || type === 'float') return 5;
					if (type === 'sfixed64' || type === 'fixed64' || type === 'double') return 1;
					return 0;
				}

				function encodeScalar(type, value, out) {
					if (type === 'string') {
						writeLengthDelimited(utf8Encode(value == null ? '' : value), out);
					} else if (type === 'bool') {
						writeVarint(value ? 1 : 0, out);
					} else if (type === 'sfixed32' || type === 'fixed32' || type === 'float') {
						var n = Number(value || 0);
						for (var i = 0; i < 4; i++) out.push((n >> (8 * i)) & 255);
					} else {
						writeVarint(value || 0, out);
					}
				}

				function encodeMessage(schema, typeName, data) {
					var fields = schema[typeName] || {};
					var out = [];
					Object.keys(fields).forEach(function(fieldNoStr) {
						var fieldNo = Number(fieldNoStr);
						var field = fields[fieldNo];
						var value = data ? data[field.name] : undefined;
						if (value === undefined || value === null) return;
						var values = field.rule === 'repeated' && Array.isArray(value) ? value : [value];
						values.forEach(function(item) {
							var wireType = isMessageType(schema, field.type) ? 2 : scalarWireType(field.type);
							writeVarint(fieldNo * 8 + wireType, out);
							if (isMessageType(schema, field.type)) {
								writeLengthDelimited(encodeMessage(schema, field.type, item || {}), out);
							} else {
								encodeScalar(field.type, item, out);
							}
						});
					});
					return out;
				}

				function readFixed32(bytes, state) {
					var value = 0;
					for (var i = 0; i < 4 && state.pos < bytes.length; i++) {
						value += bytes[state.pos++] << (8 * i);
					}
					return value;
				}

				function skipField(bytes, state, wireType) {
					if (wireType === 0) readVarint(bytes, state);
					else if (wireType === 1) state.pos += 8;
					else if (wireType === 2) {
						var len = readVarint(bytes, state);
						state.pos += len;
					}
					else if (wireType === 5) state.pos += 4;
					else state.pos = bytes.length;
				}

				function decodeScalar(type, wireType, bytes, state) {
					if (wireType === 2) {
						var len = readVarint(bytes, state);
						var end = state.pos + len;
						var slice = copyBytes(bytes, state.pos, end);
						state.pos = end;
						if (type === 'string') return utf8Decode(slice);
						return slice;
					}
					if (wireType === 5) return readFixed32(bytes, state);
					if (wireType === 1) {
						state.pos += 8;
						return 0;
					}
					var value = readVarint(bytes, state);
					if (type === 'bool') return value !== 0;
					return value;
				}

				function decodeMessage(schema, typeName, bytes) {
					var fields = schema[typeName] || {};
					var state = { pos: 0 };
					var obj = {};
					Object.keys(fields).forEach(function(fieldNo) {
						var field = fields[fieldNo];
						if (field.rule === 'repeated') obj[field.name] = [];
					});
					while (state.pos < bytes.length) {
						var tag = readVarint(bytes, state);
						var fieldNo = Math.floor(tag / 8);
						var wireType = tag & 7;
						var field = fields[fieldNo];
						if (!field) {
							skipField(bytes, state, wireType);
							continue;
						}
						var value;
						if (wireType === 2 && isMessageType(schema, field.type)) {
							var len = readVarint(bytes, state);
							var end = state.pos + len;
							value = decodeMessage(schema, field.type, copyBytes(bytes, state.pos, end));
							state.pos = end;
						} else {
							value = decodeScalar(field.type, wireType, bytes, state);
						}
						if (field.rule === 'repeated') {
							if (!obj[field.name]) obj[field.name] = [];
							obj[field.name].push(value);
						} else {
							obj[field.name] = value;
						}
					}
					return obj;
				}

				function makeGrpcWebFrame(payload) {
					var frame = new Uint8Array(payload.length + 5);
					frame[0] = 0;
					var len = payload.length;
					frame[1] = (len >>> 24) & 255;
					frame[2] = (len >>> 16) & 255;
					frame[3] = (len >>> 8) & 255;
					frame[4] = len & 255;
					for (var i = 0; i < payload.length; i++) frame[i + 5] = payload[i];
					return frame;
				}

				function unwrapGrpcWebFrame(payload) {
					if (!payload || payload.length < 5) return new Uint8Array(0);
					var len = payload[1] * 16777216 + payload[2] * 65536 + payload[3] * 256 + payload[4];
					return copyBytes(payload, 5, 5 + len);
				}

				globalThis.fetchProto = function(protoInit, url, init) {
					try {
						var schema = parseProtoSchema(protoInit.proto || '');
						var requestPayload = new Uint8Array(encodeMessage(
							schema,
							protoInit.requestType,
							protoInit.requestData || {}
						));
						var framedRequest = makeGrpcWebFrame(requestPayload);
						var initStr = init ? JSON.stringify(init) : "{}";
						// Asynchronous here (Android blocks its JS thread on this request instead).
						return __nativeFetch(url, initStr, bytesToBase64(framedRequest)).then(function(responseStr) {
							var response = responseStr ? JSON.parse(responseStr) : {};
							if (response.error) throw new Error(response.error);
							var responsePayload = unwrapGrpcWebFrame(base64ToBytes(response.bodyBase64 || ''));
							return decodeMessage(schema, protoInit.responseType, responsePayload);
						});
					} catch (e) {
						return Promise.reject(e);
					}
				};
			})();
    """.trimIndent()

}
