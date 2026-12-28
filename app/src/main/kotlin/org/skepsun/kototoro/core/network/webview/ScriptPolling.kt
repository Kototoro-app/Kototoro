package org.skepsun.kototoro.core.network.webview

import kotlinx.coroutines.delay

/** Calls [evaluate] until it yields a usable `evaluateJavascript` result; the caller bounds the wait. */
internal suspend fun pollUntilResult(intervalMs: Long, evaluate: suspend () -> String?): String {
	while (true) {
		val result = evaluate()
		if (!result.isNullOrBlank() && result != "null" && result != "\"\"") return result
		delay(intervalMs)
	}
}
