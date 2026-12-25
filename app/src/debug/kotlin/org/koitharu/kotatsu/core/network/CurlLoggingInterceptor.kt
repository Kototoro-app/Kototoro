package org.skepsun.kototoro.core.network

import android.util.Log
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import org.skepsun.kototoro.core.network.CommonHeaders.ACCEPT_ENCODING

class CurlLoggingInterceptor(
	private val curlOptions: String? = null
) : Interceptor {

	private val escapeRegex = Regex("""([\[\]"])""")

	override fun intercept(chain: Interceptor.Chain): Response {
		val response = chain.proceed(chain.request())
		logRequest(response.networkResponse?.request ?: response.request)
		
		// Log response for debugging (especially for login failures)
		logResponse(response)
		
		return response
	}

	private fun logRequest(request: Request) {
		var isCompressed = false

		val curlCmd = StringBuilder()
		curlCmd.append("curl")
		if (curlOptions != null) {
			curlCmd.append(' ').append(curlOptions)
		}
		curlCmd.append(" -X ").append(request.method)

		for ((name, value) in request.headers) {
			if (name.equals(ACCEPT_ENCODING, ignoreCase = true) && value.equals("gzip", ignoreCase = true)) {
				isCompressed = true
			}
			curlCmd.append(" -H \"").append(name).append(": ").append(value.escape()).append('"')
		}

		val body = request.body
		if (body != null) {
			val buffer = Buffer()
			body.writeTo(buffer)
			val charset = body.contentType()?.charset() ?: Charsets.UTF_8
			curlCmd.append(" --data-raw '")
				.append(buffer.readString(charset).replace("\n", "\\n"))
				.append("'")
		}
		if (isCompressed) {
			curlCmd.append(" --compressed")
		}
		curlCmd.append(" \"").append(request.url.toString().escape()).append('"')

		log("---cURL (" + request.url + ")")
		log(curlCmd.toString())
	}
	
	private fun logResponse(response: Response) {
		val url = response.request.url.toString()
		
		// Only log detailed response for specific URLs (login, auth, etc.) to avoid too much noise
		if (url.contains("sign-in") || url.contains("login") || url.contains("auth") || !response.isSuccessful) {
			try {
				// Matching downloads can be gigabytes, for example ModelScope files with an auth_key in the URL.
				val responseBody = response.peekBody(MAX_LOGGED_BYTES)
				val bodyString = responseBody.string()
				log("---Response (${response.code}) for: $url")
				log("Response body: ${bodyString.take(500)}")
			} catch (e: Exception) {
				log("Failed to log response body: ${e.message}")
			}
		}
	}

	private fun String.escape() = replace(escapeRegex) { match ->
		"\\" + match.value
	}

	private fun log(msg: String) {
		Log.d("CURL", msg)
	}

	private companion object {
		const val MAX_LOGGED_BYTES = 2048L
	}
}
