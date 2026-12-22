package io.github.rsgarrido.sazanami.online

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException

/**
 * The only path from Sazanami to the internet. Every request needs a valid
 * [OnlineAuthorizationTicket] for its feature; nothing in the app calls this yet.
 *
 * Authorization is checked before validating the URL, before every connection (including each
 * redirect hop) is prepared and again immediately before it is opened, once it is established and
 * before the response is asked for, after the response headers, after the body is read, and once
 * more before the result is returned. A watchdog also follows [OnlineAccessPolicy.access] for the
 * whole request and aborts the active connection when the ticket stops being valid, so revocation
 * interrupts blocking I/O rather than waiting for a timeout. A body read under a ticket that is no
 * longer valid is handed to [OnlineBodyReader.discard] and never returned.
 *
 * Cancellation: cancelling the calling coroutine aborts the active connection (unblocking connect
 * and read) and [execute] throws CancellationException. Session 4's orchestration cancels work by
 * cancelling the coroutine Job that runs the request. Nothing here retries or schedules.
 */
class OnlineHttpTransport internal constructor(
    private val policy: OnlineAccessPolicy,
    private val connector: OnlineHttpConnector,
    private val networkConditions: OnlineNetworkConditions,
    private val config: OnlineTransportConfig = OnlineTransportConfig(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** What every request identifies itself as; providers never override it. */
    internal val userAgent: String get() = config.userAgent

    suspend fun fetchBytes(
        ticket: OnlineAuthorizationTicket,
        request: OnlineHttpRequest
    ): OnlineHttpResult<ByteArray> = execute(ticket, request, OnlineByteArrayReader)

    suspend fun <T> execute(
        ticket: OnlineAuthorizationTicket,
        request: OnlineHttpRequest,
        reader: OnlineBodyReader<T>
    ): OnlineHttpResult<T> = execute(ticket, request, reader, onConnectionAttempt = {})

    /**
     * [onConnectionAttempt] runs on the I/O thread just before each connection (including
     * redirect hops) is opened, so the throttle can tell requests that reached the network from
     * those refused before connecting.
     */
    internal suspend fun <T> execute(
        ticket: OnlineAuthorizationTicket,
        request: OnlineHttpRequest,
        reader: OnlineBodyReader<T>,
        onConnectionAttempt: () -> Unit
    ): OnlineHttpResult<T> {
        if (ticket.feature != request.feature || !policy.isValid(ticket)) {
            return OnlineHttpResult.Failure(OnlineFailureReason.NOT_AUTHORIZED)
        }
        val endpoint = try {
            request.endpointPolicy.validate(request.url)
        } catch (rejected: OnlineEndpointRejectedException) {
            return OnlineHttpResult.Failure(OnlineFailureReason.ENDPOINT_REJECTED, rejected)
        }

        val call = OnlineCall()
        val result = try {
            withTimeoutOrNull(config.callTimeoutMillis) {
                coroutineScope {
                    val watchdog = launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            policy.access.first { !policy.isValid(ticket) }
                            call.abort(OnlineCall.Abort.REVOKED)
                        } finally {
                            // Reached early only when the caller cancels or the deadline expires.
                            call.abort(OnlineCall.Abort.CANCELLED)
                        }
                    }
                    try {
                        withContext(ioDispatcher) { perform(ticket, request, endpoint, reader, call, onConnectionAttempt) }
                    } finally {
                        call.finish()
                        watchdog.cancel()
                    }
                }
            }
        } catch (error: Throwable) {
            // Cancellation (or an unexpected failure): a body already read never reaches anyone.
            call.discardPending()
            throw error
        }
        if (result == null) {
            call.discardPending()
            return OnlineHttpResult.Failure(OnlineFailureReason.TIMEOUT)
        }
        call.releasePending()
        // Final check on the caller's side: a result never outlives its authorization.
        if (result is OnlineHttpResult.Success && !policy.isValid(ticket)) {
            reader.discard(result.body)
            return OnlineHttpResult.Failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
        }
        return result
    }

    /** Blocking; runs on [ioDispatcher]. Every exit path closes the exchange it opened. */
    private fun <T> perform(
        ticket: OnlineAuthorizationTicket,
        request: OnlineHttpRequest,
        initial: OnlineEndpoint,
        reader: OnlineBodyReader<T>,
        call: OnlineCall,
        onConnectionAttempt: () -> Unit
    ): OnlineHttpResult<T> {
        var endpoint = initial
        val visited = mutableSetOf(endpoint.uri.toString())
        var redirects = 0
        while (true) {
            call.abortedResult()?.let { return it }
            if (!policy.isValid(ticket)) return failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
            val unmeteredOnly = policy.access.value.consent.record.unmeteredOnly
            val network = try {
                networkConditions.current()
            } catch (_: RuntimeException) {
                OnlineNetworkState.UNKNOWN
            }
            OnlineNetworkGate.refusal(network, unmeteredOnly)?.let { return failure(it) }

            val exchange = try {
                connector.prepare(
                    OnlineConnectionRequest(
                        url = endpoint.url,
                        headers = requestHeaders(request, endpoint),
                        connectTimeoutMillis = config.connectTimeoutMillis,
                        readTimeoutMillis = config.readTimeoutMillis
                    )
                )
            } catch (error: IOException) {
                return failure(OnlineFailureReason.CONNECTION_FAILED, error)
            }
            if (!call.attach(exchange)) {
                exchange.close()
                return call.abortedResult() ?: failure(OnlineFailureReason.CONNECTION_FAILED)
            }
            var bounded: BoundedInputStream? = null
            try {
                // Revocation may have happened since the check above, e.g. while the network state
                // was read, and the watchdog that reports it may not have run yet.
                if (!policy.isValid(ticket)) return failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
                onConnectionAttempt()
                exchange.connect(beforeRequest = {
                    // Or while the connection was being established.
                    if (call.isAborted || !policy.isValid(ticket)) throw RequestRefusedException()
                })
                call.abortedResult()?.let { return it }
                val status = exchange.statusCode
                if (status in REDIRECT_STATUSES) {
                    val location = exchange.header("Location")
                        ?: return failure(OnlineFailureReason.REDIRECT_REJECTED)
                    if (redirects >= config.maxRedirects) return failure(OnlineFailureReason.TOO_MANY_REDIRECTS)
                    val next = try {
                        request.endpointPolicy.resolveRedirect(endpoint, location)
                    } catch (rejected: OnlineEndpointRejectedException) {
                        return failure(OnlineFailureReason.REDIRECT_REJECTED, rejected)
                    }
                    if (!visited.add(next.uri.toString())) return failure(OnlineFailureReason.REDIRECT_LOOP)
                    redirects++
                    endpoint = next
                    continue
                }

                val headers = OnlineResponseHeaders(exchange.headers)
                if (!policy.isValid(ticket)) return failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
                if (status != HTTP_OK) {
                    return OnlineHttpResult.HttpError(
                        statusCode = status,
                        retryAfter = OnlineRetryAfter.parse(headers["Retry-After"], clock()),
                        headers = headers,
                        host = endpoint.host
                    )
                }
                val contentType = OnlineContentType.parse(headers["Content-Type"])
                if (contentType == null || contentType.mediaType !in request.acceptedContentTypes) {
                    return failure(OnlineFailureReason.UNEXPECTED_CONTENT_TYPE)
                }
                val declaredLength = headers["Content-Length"]?.trim()?.toLongOrNull()
                if (declaredLength != null && declaredLength > request.maxResponseBytes) {
                    return failure(OnlineFailureReason.RESPONSE_TOO_LARGE)
                }

                val stream = BoundedInputStream(exchange.body(), request.maxResponseBytes).also { bounded = it }
                val body = try {
                    reader.read(stream, contentType)
                } catch (error: IOException) {
                    throw error
                } catch (error: RuntimeException) {
                    if (stream.exceeded) return failure(OnlineFailureReason.RESPONSE_TOO_LARGE)
                    return call.abortedResult() ?: failure(OnlineFailureReason.MALFORMED_RESPONSE, error)
                }
                if (stream.exceeded) {
                    reader.discard(body)
                    return failure(OnlineFailureReason.RESPONSE_TOO_LARGE)
                }
                if (call.isAborted || !policy.isValid(ticket)) {
                    reader.discard(body)
                    return call.abortedResult() ?: failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
                }
                call.holdPending { reader.discard(body) }
                return OnlineHttpResult.Success(body, status, contentType, headers, endpoint.host)
            } catch (_: RequestRefusedException) {
                return call.abortedResult() ?: failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
            } catch (error: IOException) {
                call.abortedResult()?.let { return it }
                return when {
                    bounded?.exceeded == true -> failure(OnlineFailureReason.RESPONSE_TOO_LARGE)
                    error is SocketTimeoutException -> failure(OnlineFailureReason.TIMEOUT, error)
                    else -> failure(OnlineFailureReason.CONNECTION_FAILED, error)
                }
            } finally {
                call.detach(exchange)
                exchange.close()
            }
        }
    }

    private fun requestHeaders(request: OnlineHttpRequest, endpoint: OnlineEndpoint): Map<String, String> = buildMap {
        // A provider's own headers are meant for its API, not for a host it redirects to.
        if (!endpoint.isRedirectOnly) putAll(request.headers)
        put("User-Agent", config.userAgent)
        put("Accept", request.acceptedContentTypes.sorted().joinToString(", "))
    }

    companion object {
        private val REDIRECT_STATUSES = setOf(301, 302, 303, 307, 308)
        private const val HTTP_OK = 200

        @Volatile private var instance: OnlineHttpTransport? = null

        /** Not used by any feature yet; providers arrive in later milestones. */
        fun getInstance(context: Context): OnlineHttpTransport =
            instance ?: synchronized(this) {
                instance ?: OnlineHttpTransport(
                    policy = OnlineAccessPolicy.getInstance(context),
                    connector = HttpsUrlConnectionConnector(),
                    networkConditions = AndroidOnlineNetworkConditions(context)
                ).also { instance = it }
            }
    }
}

private fun failure(reason: OnlineFailureReason, cause: Throwable? = null) =
    OnlineHttpResult.Failure(reason, cause)

/** Stops an exchange whose request was aborted or lost its authorization while connecting. */
private class RequestRefusedException : IOException("Request refused")

/** Per-request abort state shared by the watchdog and the I/O thread. */
internal class OnlineCall {
    enum class Abort { REVOKED, CANCELLED }

    private var abort: Abort? = null
    private var finished = false
    private var exchange: OnlineHttpExchange? = null
    private var pendingDiscard: (() -> Unit)? = null

    val isAborted: Boolean @Synchronized get() = abort != null

    /** First reason wins; ignored once the request has finished. Cancels the active exchange. */
    fun abort(reason: Abort) {
        val active = synchronized(this) {
            if (finished || abort != null) return
            abort = reason
            exchange
        }
        active?.cancel()
    }

    /** False if the call was already aborted, so a new connection is never started. */
    @Synchronized fun attach(next: OnlineHttpExchange): Boolean {
        if (abort != null) return false
        exchange = next
        return true
    }

    @Synchronized fun detach(current: OnlineHttpExchange) {
        if (exchange === current) exchange = null
    }

    @Synchronized fun finish() {
        finished = true
    }

    /**
     * REVOKED maps to its own failure. CANCELLED only happens once the caller's coroutine has been
     * cancelled or timed out, so that value is never observed by the caller.
     */
    fun abortedResult(): OnlineHttpResult.Failure? = when (synchronized(this) { abort }) {
        Abort.REVOKED -> failure(OnlineFailureReason.AUTHORIZATION_REVOKED)
        Abort.CANCELLED -> failure(OnlineFailureReason.TIMEOUT)
        null -> null
    }

    @Synchronized fun holdPending(discard: () -> Unit) {
        pendingDiscard = discard
    }

    /** The caller received the result and now owns it. */
    @Synchronized fun releasePending() {
        pendingDiscard = null
    }

    /** The result was read but never reached the caller (cancellation or deadline). */
    fun discardPending() {
        val discard = synchronized(this) { pendingDiscard.also { pendingDiscard = null } }
        discard?.invoke()
    }
}

/**
 * Enforces the response limit on bytes actually read, independent of Content-Length (which may be
 * missing, wrong, or describe a compressed body). Reading past the limit throws and sets
 * [exceeded], so even a reader that swallows the exception cannot return a truncated body.
 */
internal class BoundedInputStream(delegate: InputStream, private val limit: Long) : FilterInputStream(delegate) {
    private var count = 0L
    @Volatile var exceeded = false
        private set

    override fun read(): Int {
        if (count >= limit) return probeEnd()
        val value = super.read()
        if (value >= 0) count++
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (count >= limit) return probeEnd()
        val allowed = minOf(length.toLong(), limit - count).toInt()
        val read = super.read(buffer, offset, allowed)
        if (read > 0) count += read
        return read
    }

    override fun skip(n: Long): Long {
        if (n <= 0) return 0
        if (count >= limit) {
            probeEnd()
            return 0
        }
        val skipped = super.skip(minOf(n, limit - count))
        if (skipped > 0) count += skipped
        return skipped
    }

    override fun markSupported(): Boolean = false

    override fun mark(readlimit: Int) = Unit

    override fun reset() = throw IOException("mark/reset not supported")

    /** At the limit: the body is acceptable only if it ends here. */
    private fun probeEnd(): Int {
        if (super.read() == -1) return -1
        exceeded = true
        throw ResponseTooLargeException()
    }
}

internal class ResponseTooLargeException : IOException("Response exceeded its size limit")
