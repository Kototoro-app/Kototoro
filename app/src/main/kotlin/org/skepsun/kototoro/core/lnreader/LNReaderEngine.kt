package org.skepsun.kototoro.core.lnreader

import android.content.Context
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.FunctionBinding
import com.dokar.quickjs.binding.AsyncFunctionBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * QuickJS-based JavaScript engine for executing LNReader plugins.
 * Mirrors IReader's JSEngine — manages a QuickJS context with injected native bridges.
 *
 * Uses `com.dokar.quickjs` (dokar3/quickjs-kt) — same library already used by
 * JsContentRepository and TVBoxQuickJsSpiderRuntime in this project.
 */
class LNReaderEngine(
    private val context: Context? = null,
    private val fetchBridge: LNReaderFetchBridge
) {
    companion object {
        private const val TAG = "LNReaderEngine"
        private const val MAX_STACK_SIZE = 1L shl 20   // 1MB
        private const val MEMORY_LIMIT = 64L shl 20    // 64MB
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true }
    private val pluginStorage: LNReaderPluginStorage? = context?.let(::LNReaderPluginStorage)

    /**
     * Load a LNReader plugin and set up its execution environment.
     * Returns a configured QuickJs instance ready to call plugin methods.
     *
     * The caller should use the returned QuickJs in a coroutine scope via `qjs.use { ... }`.
     *
     * @param jsCode The compiled JS plugin bundle
     * @param pluginId Plugin identifier (used for global variable naming)
     */
    suspend fun createPluginContext(jsCode: String, pluginId: String): QuickJs {
        val qjs = QuickJs.create(jobDispatcher = Dispatchers.Default)
        qjs.maxStackSize = MAX_STACK_SIZE
        qjs.memoryLimit = MEMORY_LIMIT

        try {
            // 1. Register native fetch bridge
            registerFetchBridge(qjs)

            // 2. Register console polyfill
            registerConsole(qjs)

            // 3. Register global polyfills (URL, URLSearchParams, atob, btoa, etc.)
            registerGlobalPolyfills(qjs)

            // 4. Register synchronous cheerio bridge
            registerCheerioBridge(qjs)

            // 5. Register native crypto helpers
            registerCryptoBridge(qjs)

            // 5b. Persistent @libs/storage backing
            registerStorageBridge(qjs, pluginId)

            // 6. Setup module system for plugins
            setupModuleSystem(qjs)

            // 5. Load the plugin code
            qjs.evaluate<Any?>(jsCode, "<lnreader-plugin>")

            // 5. Store plugin instance in global scope
            val sanitizedId = pluginId.replace(Regex("[^a-zA-Z0-9_]"), "_")
            qjs.evaluate<Any?>(
                """
				(function() {
					var plugin = (typeof exports !== 'undefined' && exports.default) || 
					             (typeof exports !== 'undefined' && exports) ||
					             (typeof module !== 'undefined' && module.exports && module.exports.default) ||
					             (typeof module !== 'undefined' && module.exports);
					if (plugin && typeof plugin === 'function') {
						plugin = new plugin();
					}
					globalThis.__plugin_${sanitizedId} = plugin;
					var methods = [];
					for (var p = plugin; p && p !== Object.prototype; p = Object.getPrototypeOf(p)) {
						methods = methods.concat(Object.getOwnPropertyNames(p));
					}
					console.log('Plugin ' + '$pluginId' + ' exports: ' + methods.join(', '));
				})();
                """.trimIndent(),
                "<plugin-init>"
            )

            Log.d(TAG, "Plugin $pluginId loaded successfully")
            return qjs
        } catch (e: Exception) {
            qjs.close()
            Log.e(TAG, "Failed to load plugin $pluginId", e)
            throw LNReaderJSException("Failed to load plugin $pluginId: ${e.message}", e)
        }
    }

    /**
     * Register the native fetch function bridge.
     * JS code calls fetchApi(url, init) which delegates to OkHttp.
     */
    private suspend fun registerFetchBridge(qjs: QuickJs) {
        // Async binding keeps Promise.all requests concurrent instead of blocking the JS thread.
        qjs.defineBinding("__nativeFetch", AsyncFunctionBinding<String?> { args ->
            val url = args.getOrNull(0) as? String ?: return@AsyncFunctionBinding null
            val init = args.getOrNull(1) as? String
            withContext(Dispatchers.IO) { fetchBridge.fetch(url, init) }
        })
        qjs.defineBinding("__nativeFetchProto", FunctionBinding<String?> { args ->
            val url = args.getOrNull(0) as? String ?: return@FunctionBinding null
            val init = args.getOrNull(1) as? String
            val bodyBase64 = args.getOrNull(2) as? String ?: return@FunctionBinding null
            fetchBridge.fetchBinary(url, init, bodyBase64)
        })

        qjs.evaluate<Any?>(
            """
			var __fetchBridgeResults = {};
			var __fetchBridgeNextId = 0;
            """.trimIndent(),
            "<fetch-init>"
        )

        // Inject the Promise-based fetch API wrapper.
        val fetchScript = fetchBridge.toJavaScriptFunction()
        qjs.evaluate<Any?>(fetchScript, "<fetch-bridge>")
    }

    /**
     * Register console.log/warn/error polyfill.
     */
    private suspend fun registerConsole(qjs: QuickJs) {
        qjs.defineBinding("__nativeConsole", FunctionBinding<Any?> { args ->
            val level = args.getOrNull(0) as? String ?: "log"
            val msg = args.drop(1).joinToString(" ") { it.toString() }
            when (level) {
                "error" -> Log.e(TAG, "[JS] $msg")
                "warn" -> Log.w(TAG, "[JS] $msg")
                else -> Log.d(TAG, "[JS] $msg")
            }
        })

        qjs.evaluate<Any?>(
            """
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
            """.trimIndent(),
            "<console>"
        )
    }

    /**
     * Register global polyfills for missing QuickJs properties like URL, URLSearchParams, atob, btoa
     */
    private suspend fun registerGlobalPolyfills(qjs: QuickJs) {
        qjs.evaluate<Any?>(
            """
			// Setup URL API polyfill with comprehensive error handling
			globalThis.URL = function(url, base) {
				if (url === null || url === undefined) throw new Error('Invalid URL');
				if (typeof url === 'object' && url.href) url = url.href;
				url = String(url);
				let fullUrl = url;
				if (base && !url.match(/^[a-zA-Z]+:\/\//)) {
					base = String(base);
					if (url.startsWith('/')) {
						const baseMatch = base.match(/^(https?:\/\/[^\/]+)/);
						fullUrl = baseMatch ? baseMatch[1] + url : url;
					} else if (url.startsWith('?')) {
						const baseMatch = base.match(/^([^?#]+)/);
						fullUrl = baseMatch ? baseMatch[1] + url : url;
					} else if (url.startsWith('#')) {
						const baseMatch = base.match(/^([^#]+)/);
						fullUrl = baseMatch ? baseMatch[1] + url : url;
					} else {
						const match = base.match(/^(https?:\/\/[^\/]+)(.*)${'$'}/);
						if (match) {
							const origin = match[1];
							let path = match[2] || '/';
							if (path.indexOf('?') >= 0) path = path.substring(0, path.indexOf('?'));
							if (path.indexOf('#') >= 0) path = path.substring(0, path.indexOf('#'));
							path = path.substring(0, path.lastIndexOf('/') + 1);
							fullUrl = origin + path + url;
						} else {
							fullUrl = base.endsWith('/') ? base + url : base + '/' + url;
						}
					}
				}
				// Resolve dot segments (. and ..)
				let urlMatch = fullUrl.match(/^(https?:\/\/[^\/]+)(.*)${'$'}/);
				if (urlMatch) {
					let origin = urlMatch[1];
					let pathAndRest = urlMatch[2] || '/';
					let queryHash = '';
					let qIdx = pathAndRest.indexOf('?');
					let hIdx = pathAndRest.indexOf('#');
					let splitIdx = qIdx >= 0 ? qIdx : (hIdx >= 0 ? hIdx : -1);
					if (splitIdx >= 0) {
						queryHash = pathAndRest.substring(splitIdx);
						pathAndRest = pathAndRest.substring(0, splitIdx);
					}
					let segments = pathAndRest.split('/');
					let resolved = [];
					for (let seg of segments) {
						if (seg === '.') continue;
						if (seg === '..') {
							if (resolved.length > 0 && resolved[resolved.length - 1] !== '') {
								resolved.pop();
							}
						} else {
							resolved.push(seg);
						}
					}
					fullUrl = origin + resolved.join('/') + queryHash;
				}
				const match = fullUrl.match(/^(https?):\/\/([^/?#]+)(\/[^?#]*)?(\\?[^#]*)?(#.*)?${'$'}/);
				if (!match) throw new Error('Invalid URL: ' + fullUrl);
				
				const protocol = match[1] || 'http';
				const hostWithPort = match[2] || '';
				const pathname = match[3] || '/';
				const search = match[4] || '';
				const hash = match[5] || '';
				
				const hostParts = (hostWithPort || '').split(':');
				this.protocol = String(protocol) + ':';
				this.host = String(hostWithPort);
				this.hostname = String(hostParts[0] || '');
				this.port = String(hostParts[1] || '');
				this.pathname = String(pathname);
				this.search = String(search);
				this.hash = String(hash);
				this.href = String(fullUrl);
				this.origin = String(protocol) + '://' + String(hostWithPort);
				this.toString = function() { return this.href; };
				this.toJSON = function() { return this.href; };
			};
			
			// Setup URLSearchParams
			globalThis.URLSearchParams = function(init) {
				this.params = {};
				if (typeof init === 'string') {
					const query = init.startsWith('?') ? init.substring(1) : init;
					if (query) {
						query.split('&').forEach(function(pair) {
							const parts = pair.split('=');
							const key = decodeURIComponent(parts[0]);
							const value = parts[1] ? decodeURIComponent(parts[1]) : '';
							if (!this.params[key]) this.params[key] = [];
							this.params[key].push(value);
						}.bind(this));
					}
				} else if (init && typeof init === 'object') {
					for (const key in init) {
						if (init.hasOwnProperty(key)) this.params[key] = [String(init[key])];
					}
				}
				this.append = function(key, value) {
					if (!this.params[key]) this.params[key] = [];
					this.params[key].push(String(value));
				};
				this.delete = function(key) { delete this.params[key]; };
				this.get = function(key) { return this.params[key] ? this.params[key][0] : null; };
				this.getAll = function(key) { return this.params[key] || []; };
				this.has = function(key) { return key in this.params; };
				this.set = function(key, value) { this.params[key] = [String(value)]; };
				this.toString = function() {
					const parts = [];
					for (const key in this.params) {
						if (this.params.hasOwnProperty(key)) {
							this.params[key].forEach(function(value) {
								parts.push(encodeURIComponent(key) + '=' + encodeURIComponent(value));
							});
						}
					}
					return parts.join('&');
				};
				this.entries = function() {
					const entries = [];
					for (const key in this.params) {
						if (this.params.hasOwnProperty(key)) {
							this.params[key].forEach(function(value) { entries.push([key, value]); });
						}
					}
					return entries;
				};
				this.keys = function() { return Object.keys(this.params); };
				this.values = function() {
					const values = [];
					for (const key in this.params) {
						if (this.params.hasOwnProperty(key)) values.push(...this.params[key]);
					}
					return values;
				};
			};
			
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
            """.trimIndent(),
            "<polyfills>"
        )
    }

    /**
     * Port of LNReader's `@libs/pluginError` so plugins can classify blocked / missing responses.
     */
    private fun getPluginErrorLibrary(): String = """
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

    /**
     * Native side of `@libs/storage`: raw JSON items keyed per plugin, persisted in [LNReaderPluginStorage].
     * Expiry and (de)serialisation stay in JS, which is where LNReader implements them.
     */
    private fun registerStorageBridge(qjs: QuickJs, pluginId: String) {
        val store = pluginStorage
        qjs.defineBinding("__lnStorageGet", FunctionBinding<String?> { args ->
            val key = args.getOrNull(0) as? String ?: return@FunctionBinding null
            store?.getRaw(pluginId, key)
        })
        qjs.defineBinding("__lnStorageSet", FunctionBinding<String?> { args ->
            val key = args.getOrNull(0) as? String ?: return@FunctionBinding null
            val item = args.getOrNull(1) as? String ?: return@FunctionBinding null
            store?.setRaw(pluginId, key, item)
            null
        })
        qjs.defineBinding("__lnStorageDelete", FunctionBinding<String?> { args ->
            val key = args.getOrNull(0) as? String ?: return@FunctionBinding null
            store?.delete(pluginId, key)
            null
        })
        qjs.defineBinding("__lnStorageKeys", FunctionBinding<String?> { _ ->
            org.json.JSONArray(store?.keys(pluginId).orEmpty()).toString()
        })
    }

    /**
     * Setup module stubs for common LNReader require imports.
     */
    private suspend fun setupModuleSystem(qjs: QuickJs) {
        qjs.evaluate<Any?>(
            """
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
			
			// Module stubs for LNReader plugin imports
			if (typeof globalThis.require === 'undefined') {
				globalThis.require = function(name) {
					console.log('REQUIRE:', name);
					if (name === '@libs/fetch') return {
						fetchApi: function(url, options) { return globalThis.fetch(url, options); },
						// Mirrors LNReader: '' on any failure / non-2xx, optional charset for legacy sites.
						fetchText: function(url, options, encoding) {
							var init = Object.assign({}, options || {});
							if (encoding) init.__responseCharset = encoding;
							return globalThis.fetch(url, init).then(function(res) {
								return res.ok ? res.text() : '';
							}).catch(function() { return ''; });
						},
						fetchProto: function(protoInit, url, options) { return globalThis.fetchProto(protoInit, url, options); },
						fetchViaWebview: function() {
							return Promise.reject(new Error('fetchViaWebview is not supported in Kototoro. Open the source in the in-app browser instead.'));
						},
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
            """.trimIndent(),
            "<module-stubs>"
        )
    }

    /**
     * Register the native cheerio bridge.
     * Gives QuickJs access to Jsoup synchronously.
     */
    private fun registerCheerioBridge(qjs: QuickJs) {
        val parsedElements = mutableMapOf<Int, org.jsoup.nodes.Element>()
        val contentNodes = mutableMapOf<Int, org.jsoup.nodes.Node>()
        var cheerioIdCounter = 0

        fun parseNodes(htmlOrText: String): List<org.jsoup.nodes.Node> {
            if (htmlOrText.isEmpty()) return emptyList()
            return if (htmlOrText.contains("<") && htmlOrText.contains(">")) {
                Jsoup.parseBodyFragment(htmlOrText).body().childNodesCopy()
            } else {
                listOf(org.jsoup.nodes.TextNode(htmlOrText))
            }
        }

        qjs.defineBinding("__nativeCheerio", FunctionBinding<String> { args ->
            val type = args.getOrNull(0) as? String ?: return@FunctionBinding "{}"

            if (type == "outerHtml") {
                val id = args.getOrNull(1)?.toString()?.toIntOrNull()
                return@FunctionBinding (contentNodes[id] ?: parsedElements[id])?.outerHtml().orEmpty()
            } else if (type == "contents") {
                val id = args.getOrNull(1)?.toString()?.toIntOrNull()
                val items = org.json.JSONArray()
                for (node in parsedElements[id]?.childNodes().orEmpty()) {
                    val nodeId = cheerioIdCounter++
                    contentNodes[nodeId] = node
                    val element = node as? org.jsoup.nodes.Element
                    if (element != null) parsedElements[nodeId] = element
                    val attrs = org.json.JSONObject()
                    element?.attributes()?.forEach { attrs.put(it.key, it.value) }
                    val nodeType = when (node) {
                        is org.jsoup.nodes.TextNode -> "text"
                        is org.jsoup.nodes.Comment -> "comment"
                        is org.jsoup.nodes.DataNode -> "text"
                        else -> "tag"
                    }
                    val data = when (node) {
                        is org.jsoup.nodes.TextNode -> node.wholeText
                        is org.jsoup.nodes.Comment -> node.data
                        is org.jsoup.nodes.DataNode -> node.wholeData
                        else -> ""
                    }
                    items.put(
                        org.json.JSONObject().apply {
                            put("id", nodeId.toString())
                            put("type", nodeType)
                            put("data", data)
                            put("name", element?.normalName().orEmpty())
                            put("tagName", element?.tagName().orEmpty())
                            put("text", element?.text() ?: data)
                            put("html", element?.html().orEmpty())
                            put("attrs", attrs)
                            put("attribs", attrs)
                        },
                    )
                }
                return@FunctionBinding org.json.JSONObject().put("items", items).toString()
            } else if (type == "parse") {
                val html = args.getOrNull(1) as? String ?: ""
                val docId = cheerioIdCounter++
                try {
                    parsedElements[docId] = Jsoup.parse(html)
                    return@FunctionBinding docId.toString()
                } catch (e: Exception) {
                    Log.e(TAG, "Cheerio parse error: ${e.message}")
                    return@FunctionBinding "-1"
                }
            } else if (type == "mutate") {
                val targetIdStr = args.getOrNull(1)?.toString() ?: "-1"
                val targetId = targetIdStr.toIntOrNull() ?: -1
                val action = args.getOrNull(2) as? String ?: ""
                val value = args.getOrNull(3) as? String ?: ""
                val extra = args.getOrNull(4) as? String

                val element = parsedElements[targetId] ?: return@FunctionBinding "false"

                try {
                    when (action) {
                        "replaceWith" -> {
                            if (element.parent() == null) return@FunctionBinding "false"
                            val nodes = parseNodes(value)
                            if (nodes.isEmpty()) {
                                element.remove()
                            } else {
                                for (node in nodes) {
                                    element.before(node)
                                }
                                element.remove()
                            }
                        }
                        "before" -> {
                            if (element.parent() == null) return@FunctionBinding "false"
                            val nodes = parseNodes(value)
                            for (node in nodes) {
                                element.before(node)
                            }
                        }
                        "after" -> {
                            if (element.parent() == null) return@FunctionBinding "false"
                            val nodes = parseNodes(value)
                            for (node in nodes.asReversed()) {
                                element.after(node)
                            }
                        }
                        "append" -> {
                            val nodes = parseNodes(value)
                            for (node in nodes) {
                                element.appendChild(node)
                            }
                        }
                        "prepend" -> {
                            val nodes = parseNodes(value)
                            for (node in nodes.asReversed()) {
                                element.prependChild(node)
                            }
                        }
                        "empty" -> {
                            element.empty()
                        }
                        "remove" -> {
                            element.remove()
                        }
                        "removeAttr" -> {
                            element.removeAttr(value)
                        }
                        "addClass" -> {
                            element.addClass(value)
                        }
                        "removeClass" -> {
                            element.removeClass(value)
                        }
                        "toggleClass" -> {
                            element.toggleClass(value)
                        }
                        "wrap" -> {
                            if (value.isNotEmpty()) {
                                element.wrap(value)
                            }
                        }
                        "unwrap" -> {
                            element.unwrap()
                        }
                        "setText" -> {
                            element.text(value)
                        }
                        "setHtml" -> {
                            element.html(value)
                        }
                        "setAttr" -> {
                            element.attr(value, extra ?: "")
                        }
                        else -> return@FunctionBinding "false"
                    }
                    return@FunctionBinding "true"
                } catch (e: Exception) {
                    Log.e(TAG, "Cheerio mutate error: ${e.message}")
                    return@FunctionBinding "false"
                }
            } else if (type == "query") {
                val parentIdStr = args.getOrNull(1)?.toString() ?: "-1"
                val parentId = parentIdStr.toIntOrNull() ?: -1
                val selector = args.getOrNull(2) as? String ?: ""

                val parent = parsedElements[parentId] ?: return@FunctionBinding "{}"

                try {
                    if (selector.startsWith("__is__:")) {
                        val sel = selector.substringAfter("__is__:")
                        return@FunctionBinding if (parent.`is`(sel)) "true" else "false"
                    }
                    if (selector == "__root_text__" || selector == "__text__") {
                        val wt = parent.wholeText()
                        return@FunctionBinding if (wt.contains("\n")) wt else parent.text()
                    }
                    if (selector == "__root_html__" || selector == "__html__") {
                        return@FunctionBinding parent.html()
                    }
                    if (selector == "__remove__") {
                        parent.remove()
                        return@FunctionBinding "true"
                    }

                    val selection = when {
                        selector.startsWith("__parent__") -> {
                            val subSel = selector.substringAfter("__parent__").removePrefix(":")
                            val p = parent.parent()
                            if (p == null) org.jsoup.select.Elements()
                            else if (subSel.isNotEmpty() && !p.`is`(subSel)) org.jsoup.select.Elements()
                            else org.jsoup.select.Elements(p)
                        }
                        selector.startsWith("__parents__") -> {
                            val subSel = selector.substringAfter("__parents__").removePrefix(":")
                            val parents = parent.parents()
                            if (subSel.isNotEmpty()) parents.select(subSel) else parents
                        }
                        selector.startsWith("__next__") -> {
                            val subSel = selector.substringAfter("__next__").removePrefix(":")
                            val next = parent.nextElementSibling()
                            if (next == null) org.jsoup.select.Elements()
                            else if (subSel.isNotEmpty() && !next.`is`(subSel)) org.jsoup.select.Elements()
                            else org.jsoup.select.Elements(next)
                        }
                        selector.startsWith("__prev__") -> {
                            val subSel = selector.substringAfter("__prev__").removePrefix(":")
                            val prev = parent.previousElementSibling()
                            if (prev == null) org.jsoup.select.Elements()
                            else if (subSel.isNotEmpty() && !prev.`is`(subSel)) org.jsoup.select.Elements()
                            else org.jsoup.select.Elements(prev)
                        }
                        selector.startsWith("__nextUntil__") || selector.startsWith("__prevUntil__") -> {
                            // cheerio nextUntil/prevUntil: following/preceding siblings up to (not including)
                            // the first one matching the selector, or all of them when nothing matches.
                            val forward = selector.startsWith("__nextUntil__")
                            val stopSel = selector.substringAfter("__", "").substringAfter("__").removePrefix(":")
                            val result = org.jsoup.select.Elements()
                            var sib = if (forward) parent.nextElementSibling() else parent.previousElementSibling()
                            while (sib != null && (stopSel.isEmpty() || !sib.`is`(stopSel))) {
                                result.add(sib)
                                sib = if (forward) sib.nextElementSibling() else sib.previousElementSibling()
                            }
                            result
                        }
                        selector.startsWith("__nextAll__") -> {
                            val subSel = selector.substringAfter("__nextAll__").removePrefix(":")
                            val allSibs = parent.parent()?.children() ?: org.jsoup.select.Elements()
                            val idx = parent.elementSiblingIndex()
                            val nextAll = org.jsoup.select.Elements(allSibs.filter { it.elementSiblingIndex() > idx })
                            if (subSel.isNotEmpty()) nextAll.select(subSel) else nextAll
                        }
                        selector.startsWith("__prevAll__") -> {
                            val subSel = selector.substringAfter("__prevAll__").removePrefix(":")
                            val allSibs = parent.parent()?.children() ?: org.jsoup.select.Elements()
                            val idx = parent.elementSiblingIndex()
                            val prevAll = org.jsoup.select.Elements(allSibs.filter { it.elementSiblingIndex() < idx }.reversed())
                            if (subSel.isNotEmpty()) prevAll.select(subSel) else prevAll
                        }
                        selector.startsWith("__siblings__") -> {
                            val subSel = selector.substringAfter("__siblings__").removePrefix(":")
                            val sibs = parent.siblingElements()
                            if (subSel.isNotEmpty()) sibs.select(subSel) else sibs
                        }
                        selector.startsWith("__closest__:") -> parent.closest(selector.substringAfter("__closest__:"))
                            ?.let { org.jsoup.select.Elements(it) }
                            ?: org.jsoup.select.Elements()
                        selector.startsWith("__children__") -> {
                            val subSel = selector.substringAfter("__children__").removePrefix(":")
                            val children = parent.children()
                            if (subSel.isNotEmpty()) children.select(subSel) else children
                        }
                        selector.isNotEmpty() -> parent.select(selector)
                        else -> org.jsoup.select.Elements()
                    }
                    val resultItems = mutableListOf<String>()
                    for (element in selection) {
                        val elId = cheerioIdCounter++
                        parsedElements[elId] = element
                        val attrs = buildMap {
                            element.attributes().forEach { attr ->
                                put(attr.key, attr.value)
                            }
                        }

                        val elText = if (element.wholeText().contains("\n")) {
                            element.wholeText()
                        } else {
                            element.text()
                        }

                        val itemData = mapOf(
                            "id" to elId.toString(),
                            "text" to elText,
                            "html" to element.html(),
                            "tagName" to element.tagName(),
                            "name" to element.tagName().lowercase(),
                            "attrs" to attrs,
                            "attribs" to attrs
                        )
                        // Convert map to Json string manually
                        resultItems.add(json.encodeToString(
                            JsonObject.serializer(),
                            JsonObject(itemData.mapValues { (k, v) ->
                                if (v is String) JsonPrimitive(v)
                                else JsonObject((v as Map<String, String>).mapValues { JsonPrimitive(it.value) })
                            })
                        ))
                    }

                    val selText = if (selection.size == 1) {
                        val el = selection.first()!!
                        val wt = el.wholeText()
                        if (wt.contains("\n")) wt else el.text()
                    } else {
                        val wt = selection.joinToString("") { it.wholeText() }
                        if (wt.contains("\n")) wt else selection.text()
                    }

                    val resultJson = """
						{
							"text": ${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(selText))},
							"html": ${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(selection.html()))},
							"attrs": {
								"href": ${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(selection.attr("href")))},
								"src": ${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(selection.attr("src")))},
								"class": ${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(selection.attr("class")))},
								"id": ${json.encodeToString(JsonPrimitive.serializer(), JsonPrimitive(selection.attr("id")))}
							},
							"items": [${resultItems.joinToString(",")}]
						}
                    """.trimIndent()

                    return@FunctionBinding resultJson
                } catch (e: Exception) {
                    Log.e(TAG, "Cheerio query error: ${e.message}")
                }
            }
            "{}"
        })
    }

    private fun registerCryptoBridge(qjs: QuickJs) {
        qjs.defineBinding("__nativeAesGcmDecrypt", FunctionBinding<String?> { args ->
            val keyBase64 = args.getOrNull(0) as? String ?: return@FunctionBinding null
            val ivBase64 = args.getOrNull(1) as? String ?: return@FunctionBinding null
            val dataBase64 = args.getOrNull(2) as? String ?: return@FunctionBinding null
            runCatching {
                val key = Base64.getDecoder().decode(keyBase64)
                val iv = Base64.getDecoder().decode(ivBase64)
                val data = Base64.getDecoder().decode(dataBase64)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                Base64.getEncoder().encodeToString(cipher.doFinal(data))
            }.getOrElse { error ->
                Log.e(TAG, "AES-GCM decrypt failed: ${error.message}")
                null
            }
        })
    }

    private fun getNativeCheerioBridge(): String {
        return """
			{
				load: function(html) {
					const docIdStr = globalThis.__nativeCheerio('parse', html);
					const docId = parseInt(docIdStr);
					
					function createSelection(parentId, result) {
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
									return this;
								}
								if (result._mutated) {
									if (result.items && result.items.length === 1) {
										return globalThis.__nativeCheerio('query', result.items[0].id, '__text__') || '';
									}
									return globalThis.__nativeCheerio('query', parentId, '__text__') || '';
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
									result._mutated = true;
									const valStr = typeof content === 'function' ? '' : String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'replaceWith', valStr);
									});
								}
								return this;
							},
							before: function(content) {
								if (result.items) {
									result._mutated = true;
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'before', valStr);
									});
								}
								return this;
							},
							after: function(content) {
								if (result.items) {
									result._mutated = true;
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'after', valStr);
									});
								}
								return this;
							},
							append: function(content) {
								if (result.items) {
									result._mutated = true;
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'append', valStr);
									});
								}
								return this;
							},
							prepend: function(content) {
								if (result.items) {
									result._mutated = true;
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'prepend', valStr);
									});
								}
								return this;
							},
							empty: function() {
								if (result.items) {
									result._mutated = true;
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'empty', '');
									});
								}
								return this;
							},
							wrap: function(content) {
								if (result.items) {
									result._mutated = true;
									const valStr = String(content !== undefined ? content : '');
									result.items.forEach(function(item) {
										globalThis.__nativeCheerio('mutate', item.id, 'wrap', valStr);
									});
								}
								return this;
							},
							unwrap: function() {
								if (result.items) {
									result._mutated = true;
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
									result._mutated = true;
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
										const elId = parseInt(item.id);
										const itemObj = createSelection(elId, item);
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
										const elId = parseInt(item.id);
										const itemObj = createSelection(elId, item);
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
										const elId = parseInt(item.id);
										const itemObj = createSelection(elId, item);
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
    }

    private fun getHtmlParser2Library(): String {
        return """
			(function() {
				const voidElements = new Set(['area', 'base', 'br', 'col', 'embed', 'hr', 'img', 'input', 'link', 'meta', 'param', 'source', 'track', 'wbr']);
				return {
					Parser: function(handlers, options) {
						this.handlers = handlers || {};
						this.options = options || {};
						this.tagStack = [];
						this.isVoidElement = function(tagName) { return voidElements.has(tagName.toLowerCase()); };
						
						this.write = function(html) {
							const tagRegex = /<(\/?)([\w-]+)([^>]*)>/g;
							let match;
							let lastIndex = 0;
							while ((match = tagRegex.exec(html)) !== null) {
								if (match.index > lastIndex) {
									const text = html.substring(lastIndex, match.index);
									if (text && this.handlers.ontext) this.handlers.ontext(text);
								}
								const isClosing = match[1] === '/';
								const tagName = match[2].toLowerCase();
								const attrsStr = match[3];
								const isSelfClosing = attrsStr.trim().endsWith('/');
								
								if (isClosing) {
									if (this.handlers.onclosetag) this.handlers.onclosetag(tagName);
								} else {
									const attrs = {};
									const attrRegex = /([\w-]+)(?:=["']([^"']*)["'])?/g;
									let attrMatch;
									while ((attrMatch = attrRegex.exec(attrsStr)) !== null) {
										if (attrMatch[1] && attrMatch[1] !== '/') attrs[attrMatch[1]] = attrMatch[2] || '';
									}
									if (this.handlers.onopentag) this.handlers.onopentag(tagName, attrs);
									if (voidElements.has(tagName) || isSelfClosing) {
										if (this.handlers.onclosetag) this.handlers.onclosetag(tagName);
									}
								}
								lastIndex = tagRegex.lastIndex;
							}
							if (lastIndex < html.length) {
								const text = html.substring(lastIndex);
								if (text && this.handlers.ontext) this.handlers.ontext(text);
							}
						};
						this.end = function() {
							if (this.handlers.onend) this.handlers.onend();
						};
					}
				};
			})()
        """.trimIndent()
    }

    private fun getNovelStatusLibrary(): String {
        return """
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
    }

    private fun getFilterInputsLibrary(): String {
        return """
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
    }

    private fun getAesLibrary(): String {
        return """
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
    }

    private fun getDayjsLibrary(): String {
        return """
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
    }

}

/**
 * Exception thrown by LNReader JS engine operations.
 */
class LNReaderJSException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)
