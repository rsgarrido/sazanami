package io.github.rsgarrido.sazanami.online

import android.content.Context
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Runs explicitly requested online operations: nothing here starts on its own, and the manager
 * itself performs no network or disk work until an operation asks for it.
 *
 * Each operation belongs to one [OnlineFeature] and runs under a ticket obtained when it starts.
 * The manager follows [OnlineAccessPolicy.access] and cancels every pending or active operation
 * whose ticket stops being valid: all of them when online access is disabled, only that feature's
 * when one feature is disabled. A cancelled ticket never becomes valid again, so a revoked
 * operation cannot resume after access is re-enabled; the caller has to start a new one.
 *
 * Authorization is rechecked when an operation leaves the queue, after every throttling wait,
 * by the transport around every connection, and before a result is published. Results of an
 * operation that is cancelled or loses authorization are discarded and its staged files deleted.
 *
 * Operations run in the manager's application-wide scope so they survive configuration changes;
 * pass an `owner` Job (e.g. a ViewModel's) to cancel the operation when its owner ends.
 */
class OnlineOperationManager internal constructor(
    private val policy: OnlineAccessPolicy,
    private val transport: OnlineHttpTransport,
    private val throttle: OnlineProviderThrottle,
    val searchCache: OnlineSearchCache,
    private val stagingFactory: () -> OnlineDownloadStaging,
    private val scope: CoroutineScope,
    maxConcurrentOperations: Int = DEFAULT_MAX_CONCURRENT_OPERATIONS
) {
    private val slots = Semaphore(maxConcurrentOperations)
    private val operations = LinkedHashSet<OnlineOperation<*>>()
    private val _activity = MutableStateFlow(OnlineOperationActivity(0, 0))
    private val stagingLock = Any()
    @Volatile private var staging: OnlineDownloadStaging? = null
    private val holders = CopyOnWriteArraySet<OnlineTemporaryDataHolder>()

    /** Counts of queued and running operations, e.g. for a progress indicator. */
    val activity: StateFlow<OnlineOperationActivity> = _activity.asStateFlow()

    init {
        require(maxConcurrentOperations in 1..4)
        scope.launch {
            policy.access.collect { state -> onAccessChanged(state) }
        }
    }

    /**
     * Starts [block] for [feature]. If the feature is not authorized, nothing runs and the result
     * is [OnlineOperationResult.NotAuthorized]. [discard] releases a value that is produced but
     * never published (cancellation or revocation at the last moment).
     */
    fun <T> start(
        feature: OnlineFeature,
        owner: Job? = null,
        discard: (T) -> Unit = {},
        block: suspend OnlineOperationScope.() -> T
    ): OnlineOperation<T> {
        val ticket = policy.authorize(feature)
            ?: return OnlineOperation<T>(feature).also { it.complete(OnlineOperationResult.NotAuthorized) }
        val operation = OnlineOperation<T>(feature)
        val operationScope = OnlineOperationScope(ticket, this)
        synchronized(operations) {
            operations += operation
            publishActivityLocked()
        }
        val job = scope.launch {
            operation.complete(execute(operation, operationScope, discard, block))
        }
        operation.attach(job, ticket)
        job.invokeOnCompletion { cause ->
            // Covers operations cancelled before they ever ran.
            operation.complete(
                if (cause is OnlineOperationRevokedException || !policy.isValid(ticket)) {
                    OnlineOperationResult.NotAuthorized
                } else {
                    OnlineOperationResult.Cancelled
                }
            )
            // A normal completion already released or handed over its files; only an abnormal
            // end (cancellation, revocation) can leave some behind.
            if (cause != null) operationScope.releaseStagedFiles()
            synchronized(operations) {
                operations -= operation
                publishActivityLocked()
            }
        }
        val ownerHandle = owner?.invokeOnCompletion { operation.cancel() }
        if (ownerHandle != null) job.invokeOnCompletion { ownerHandle.dispose() }
        // Revocation may have happened between authorize() and registration.
        if (!policy.isValid(ticket)) operation.revoke()
        return operation
    }

    private suspend fun <T> execute(
        operation: OnlineOperation<T>,
        operationScope: OnlineOperationScope,
        discard: (T) -> Unit,
        block: suspend OnlineOperationScope.() -> T
    ): OnlineOperationResult<T> {
        try {
            val value = slots.withPermit {
                operationScope.ensureAuthorized()
                operation.markActive()
                synchronized(operations) { publishActivityLocked() }
                operationScope.block()
            }
            if (!policy.isValid(operationScope.ticket) || !currentCoroutineContext().isActive) {
                runCatching { discard(value) }
                operationScope.releaseStagedFiles()
                return if (policy.isValid(operationScope.ticket)) {
                    OnlineOperationResult.Cancelled
                } else {
                    OnlineOperationResult.NotAuthorized
                }
            }
            return OnlineOperationResult.Completed(value)
        } catch (revoked: OnlineOperationRevokedException) {
            operationScope.releaseStagedFiles()
            operation.complete(OnlineOperationResult.NotAuthorized)
            throw revoked
        } catch (cancelled: CancellationException) {
            operationScope.releaseStagedFiles()
            throw cancelled
        } catch (error: Throwable) {
            operationScope.releaseStagedFiles()
            return if (policy.isValid(operationScope.ticket)) {
                OnlineOperationResult.Failed(error)
            } else {
                OnlineOperationResult.NotAuthorized
            }
        }
    }

    private fun onAccessChanged(state: OnlineAccessState) {
        val revoked = synchronized(operations) {
            operations.filter { operation -> operation.ticket?.let(policy::isValid) == false }
        }
        revoked.forEach { it.revoke() }
        if (!state.isMasterAuthorized) {
            searchCache.clear()
            staging?.clearAll()
        } else {
            // Entries and files produced under authorization that has ended become unreachable
            // immediately (both check their tickets); this removes them.
            searchCache.prune()
            staging?.cleanup()
        }
        // Holders check their own tickets, so revoking the master or one feature both reach them.
        holders.forEach { holder -> runCatching { holder.pruneTemporaryData() } }
    }

    /**
     * Includes [holder] in [hasTemporaryData] and [clearTemporaryData], and prunes it whenever
     * authorization changes, until the returned handle is disposed.
     */
    internal fun registerTemporaryDataHolder(holder: OnlineTemporaryDataHolder): DisposableHandle {
        holders += holder
        return object : DisposableHandle {
            override fun dispose() {
                holders -= holder
            }
        }
    }

    internal fun ticketIsValid(ticket: OnlineAuthorizationTicket): Boolean = policy.isValid(ticket)

    /**
     * The feature's current authorization, without starting anything: binds a pending user
     * decision (e.g. a replacement confirmation) to the authorization it was made under, so a
     * later revocation makes it stale even if access is granted again.
     */
    internal fun authorize(feature: OnlineFeature): OnlineAuthorizationTicket? = policy.authorize(feature)

    internal suspend fun <T> request(
        ticket: OnlineAuthorizationTicket,
        provider: OnlineProviderDescriptor,
        request: OnlineHttpRequest,
        reader: OnlineBodyReader<T>,
        ensureAuthorized: () -> Unit
    ): OnlineHttpResult<T> {
        require(ticket.feature in provider.features) { "Provider does not serve this feature" }
        require(request.feature == ticket.feature) { "Request is for another feature" }
        require(request.endpointPolicy.isWithin(provider.endpointPolicy)) { "Request must use the provider's endpoint policy" }
        require(!provider.requiresIdentifyingUserAgent || OnlineUserAgent.isIdentifying(transport.userAgent)) {
            "Provider requires an identifying User-Agent"
        }
        ensureAuthorized()
        val permit = when (val decision = throttle.acquire(provider, ensureAuthorized)) {
            is OnlineProviderThrottle.Decision.Cooldown -> return OnlineHttpResult.Failure(
                OnlineFailureReason.PROVIDER_COOLDOWN,
                retryAfter = decision.retryAfter
            )
            is OnlineProviderThrottle.Decision.Granted -> decision.permit
        }
        val result = try {
            transport.execute(ticket, request, reader, permit::markConnectionAttempted)
        } finally {
            permit.release()
        }
        throttle.record(provider, result)
        return result
    }

    /** A rate limit [provider] stated in a response body; see [OnlineOperationScope.recordProviderCooldown]. */
    internal fun recordCooldown(ticket: OnlineAuthorizationTicket, provider: OnlineProviderDescriptor, delayMillis: Long) {
        require(ticket.feature in provider.features) { "Provider does not serve this feature" }
        throttle.recordCooldown(provider, delayMillis)
    }

    internal fun staging(): OnlineDownloadStaging =
        staging ?: synchronized(stagingLock) { staging ?: stagingFactory().also { staging = it } }

    /**
     * True while disposable search results or staged downloads are held. Never creates the
     * staging directory: if nothing has been staged in this process, there is nothing to report.
     */
    val hasTemporaryData: Boolean
        get() = searchCache.size > 0 || (staging?.stagedCount ?: 0) > 0 ||
            holders.any { holder -> runCatching { holder.hasTemporaryData() }.getOrDefault(true) }

    /**
     * Clears disposable search results, results held by registered holders and staged downloads
     * only. Content the user has accepted lives in persistent stores this manager never touches.
     * Returns false if a staged file or a holder's data could not be removed.
     */
    fun clearTemporaryData(): Boolean {
        searchCache.clear()
        val heldCleared = holders.map { holder -> runCatching { holder.clearTemporaryData() }.isSuccess }.all { it }
        val stagingCleared = staging?.clearAll() ?: true
        return heldCleared && stagingCleared
    }

    private fun publishActivityLocked() {
        val active = operations.count { it.state.value == OnlineOperationState.ACTIVE }
        _activity.value = OnlineOperationActivity(pending = operations.size - active, active = active)
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_OPERATIONS = 2

        @Volatile private var instance: OnlineOperationManager? = null

        /** Not used by any feature yet; providers arrive in later milestones. */
        fun getInstance(context: Context): OnlineOperationManager =
            instance ?: synchronized(this) {
                instance ?: create(context.applicationContext).also { instance = it }
            }

        /** The manager if something already created it; never creates one. */
        internal fun peekInstance(): OnlineOperationManager? = instance

        private fun create(context: Context): OnlineOperationManager {
            val policy = OnlineAccessPolicy.getInstance(context)
            return OnlineOperationManager(
                policy = policy,
                transport = OnlineHttpTransport.getInstance(context),
                throttle = OnlineProviderThrottle(),
                searchCache = OnlineSearchCache(policy::isValid),
                stagingFactory = { OnlineDownloadStaging.create(context, policy::isValid) },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            )
        }
    }
}

data class OnlineOperationActivity(val pending: Int, val active: Int)

enum class OnlineOperationState { PENDING, ACTIVE, FINISHED }

sealed class OnlineOperationResult<out T> {
    class Completed<T> internal constructor(val value: T) : OnlineOperationResult<T>()

    /** The feature was not authorized, or its authorization ended before a result was published. */
    data object NotAuthorized : OnlineOperationResult<Nothing>()

    /** Cancelled by its caller or owner. */
    data object Cancelled : OnlineOperationResult<Nothing>()

    class Failed internal constructor(val error: Throwable) : OnlineOperationResult<Nothing>() {
        override fun toString(): String = "Failed(${error::class.java.simpleName})"
    }
}

/** Thrown inside an operation whose authorization ended; it cancels the operation. */
class OnlineOperationRevokedException internal constructor(val feature: OnlineFeature) :
    CancellationException("Online access for ${feature.storageId} was revoked")

/** Handle for one operation. Cancelling it cancels its queued or active work. */
class OnlineOperation<T> internal constructor(val feature: OnlineFeature) {
    private val result = CompletableDeferred<OnlineOperationResult<T>>()
    private val _state = MutableStateFlow(OnlineOperationState.PENDING)
    @Volatile private var job: Job? = null
    @Volatile internal var ticket: OnlineAuthorizationTicket? = null
        private set

    val state: StateFlow<OnlineOperationState> = _state.asStateFlow()

    val isFinished: Boolean get() = result.isCompleted

    suspend fun await(): OnlineOperationResult<T> = result.await()

    fun cancel() {
        job?.cancel()
    }

    internal fun attach(job: Job, ticket: OnlineAuthorizationTicket) {
        this.ticket = ticket
        this.job = job
    }

    internal fun revoke() {
        job?.cancel(OnlineOperationRevokedException(feature))
    }

    internal fun markActive() {
        _state.compareAndSet(OnlineOperationState.PENDING, OnlineOperationState.ACTIVE)
    }

    /** First result wins. */
    internal fun complete(value: OnlineOperationResult<T>) {
        if (result.complete(value)) _state.value = OnlineOperationState.FINISHED
    }
}

/** What an operation's block can do. Every method fails closed once authorization has ended. */
class OnlineOperationScope internal constructor(
    internal val ticket: OnlineAuthorizationTicket,
    private val manager: OnlineOperationManager
) {
    private val stagedFiles = mutableListOf<OnlineStagedFile>()

    val feature: OnlineFeature get() = ticket.feature

    val isAuthorized: Boolean get() = manager.ticketIsValid(ticket)

    fun ensureAuthorized() {
        if (!isAuthorized) throw OnlineOperationRevokedException(feature)
    }

    /** Throttled, authorized request to [provider]. Nothing is retried. */
    suspend fun <T> request(
        provider: OnlineProviderDescriptor,
        request: OnlineHttpRequest,
        reader: OnlineBodyReader<T>
    ): OnlineHttpResult<T> {
        val result = manager.request(ticket, provider, request, reader, ::ensureAuthorized)
        if (!isAuthorized) {
            if (result is OnlineHttpResult.Success) reader.discard(result.body)
            throw OnlineOperationRevokedException(feature)
        }
        return result
    }

    /**
     * Reports a rate limit that [provider] stated inside a successful response (such as a
     * MediaWiki API `ratelimited` error), so later requests to it wait exactly as after an HTTP
     * 429: for [retryAfter] when given, otherwise the provider's temporary-failure cooldown.
     * Nothing is retried.
     */
    internal fun recordProviderCooldown(provider: OnlineProviderDescriptor, retryAfter: OnlineRetryAfter?) {
        manager.recordCooldown(ticket, provider, retryAfter?.delayMillis ?: provider.ratePolicy.temporaryFailureCooldownMillis)
    }

    suspend fun fetchBytes(provider: OnlineProviderDescriptor, request: OnlineHttpRequest): OnlineHttpResult<ByteArray> =
        request(provider, request, OnlineByteArrayReader)

    /**
     * Downloads into [OnlineDownloadStaging]. If this operation then fails, is cancelled or loses
     * authorization, the file is deleted; if it completes, the caller owns the file and must
     * [OnlineStagedFile.release] it.
     */
    suspend fun stage(provider: OnlineProviderDescriptor, request: OnlineHttpRequest): OnlineHttpResult<OnlineStagedFile> {
        ensureAuthorized()
        val staging = manager.staging()
        val reservation = staging.reserve(ticket, request.maxResponseBytes)
            ?: return OnlineHttpResult.Failure(OnlineFailureReason.STORAGE_LIMIT)
        // The reservation only holds space while the download runs; a staged file counts itself.
        val result = reservation.use { request(provider, request, it.reader) }
        if (result is OnlineHttpResult.Success) synchronized(stagedFiles) { stagedFiles += result.body }
        return result
    }

    /**
     * Stages [bytes] that were produced on the device rather than downloaded (development-build
     * synthetic previews), with exactly the ownership, size limits and cleanup of [stage]: the
     * file is deleted if this operation fails, is cancelled or loses authorization. Nothing is
     * sent anywhere. Returns null when staging has no room.
     */
    internal fun stageLocal(bytes: ByteArray, mediaType: String): OnlineStagedFile? {
        val contentType = requireNotNull(OnlineContentType.parse(mediaType)) { "Invalid media type" }
        require(bytes.isNotEmpty())
        ensureAuthorized()
        val reservation = manager.staging().reserve(ticket, bytes.size.toLong()) ?: return null
        val staged = reservation.use { it.reader.read(bytes.inputStream(), contentType) }
        synchronized(stagedFiles) { stagedFiles += staged }
        ensureAuthorized()
        return staged
    }

    /**
     * Returns a cached result for this search when allowed and still authorized, otherwise calls
     * [fetch] and caches a non-null result. Providers with [OnlineSearchCachePolicy.Disabled] are
     * never cached. Only candidate lists belong here, never content the user accepted.
     */
    suspend fun <V : Any> search(
        provider: OnlineProviderDescriptor,
        parameters: Map<String, String>,
        type: Class<V>,
        fetch: suspend () -> V?
    ): V? {
        require(feature in provider.features) { "Provider does not serve this feature" }
        ensureAuthorized()
        val cacheable = provider.cachePolicy == OnlineSearchCachePolicy.Allowed
        val key = OnlineSearchKey(provider.id, feature, parameters)
        if (cacheable) manager.searchCache.get(key, ticket, type)?.let { return it }
        val value = fetch() ?: return null
        ensureAuthorized()
        if (cacheable) manager.searchCache.put(key, ticket, value)
        return value
    }

    internal fun releaseStagedFiles() {
        val files = synchronized(stagedFiles) { stagedFiles.toList().also { stagedFiles.clear() } }
        files.forEach(OnlineStagedFile::release)
    }
}
