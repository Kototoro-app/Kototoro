package org.skepsun.kototoro.core.logs

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Observes only calls made with the app content client. Never inspects addresses, headers, or bodies. */
internal class DiagnosticHttpListener(
    private val session: DiagnosticSession,
    private val token: Long,
) : EventListener() {
    override fun callStart(call: Call) = session.record(DiagnosticEvent.CONTENT_HTTP_START, token)

    override fun responseHeadersEnd(call: Call, response: Response) {
        val outcome = when (response.code) {
            in 200..299 -> return
            in 300..399 -> DiagnosticEvent.CONTENT_HTTP_REDIRECT
            in 400..499 -> DiagnosticEvent.CONTENT_HTTP_CLIENT_ERROR
            in 500..599 -> DiagnosticEvent.CONTENT_HTTP_SERVER_ERROR
            else -> DiagnosticEvent.CONTENT_HTTP_OTHER
        }
        session.record(outcome, token)
    }

    override fun callEnd(call: Call) = session.record(DiagnosticEvent.CONTENT_HTTP_END, token)

    override fun callFailed(call: Call, ioe: IOException) = session.record(
        when {
            call.isCanceled() -> DiagnosticEvent.CONTENT_CANCELLED
            ioe is UnknownHostException -> DiagnosticEvent.CONTENT_DNS_FAILURE
            ioe is SocketTimeoutException -> DiagnosticEvent.CONTENT_TIMEOUT
            ioe is SSLException -> DiagnosticEvent.CONTENT_TLS_FAILURE
            else -> DiagnosticEvent.CONTENT_NETWORK_FAILURE
        }, token,
    )

    companion object {
        fun create(session: DiagnosticSession): EventListener =
            session.token()?.let { DiagnosticHttpListener(session, it) } ?: NONE
    }
}
