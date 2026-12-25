package io.github.rsgarrido.sazanami.online.metadataworkflow

import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchApplier
import io.github.rsgarrido.sazanami.online.metadatabatch.OnlineMetadataBatchState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * The one batch applier of this process. It is made when a search for several songs is first opened,
 * never before, and stays from then on, so that a batch and what became of it outlive the screen, the
 * ViewModel and the authorization it was started with. Nothing is kept beyond the process.
 */
internal class OnlineMetadataBatches {
    private val made = MutableStateFlow<OnlineMetadataBatchApplier?>(null)

    /** Null in a process that never opened such a search. */
    val applier: OnlineMetadataBatchApplier? get() = made.value

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: Flow<OnlineMetadataBatchState> = made.flatMapLatest { it?.state ?: flowOf(OnlineMetadataBatchState.Idle) }

    val current: OnlineMetadataBatchState get() = applier?.state?.value ?: OnlineMetadataBatchState.Idle

    /** The applier of the process. [create] is asked for it at most once, whoever asks first. */
    fun obtain(create: () -> OnlineMetadataBatchApplier): OnlineMetadataBatchApplier =
        synchronized(this) { made.value ?: create().also { made.value = it } }

    companion object {
        val shared = OnlineMetadataBatches()
    }
}

/** Confirmed, and not every file has its outcome yet. */
internal val OnlineMetadataBatchState.isUnderWay: Boolean
    get() = this is OnlineMetadataBatchState.AwaitingAccess || this is OnlineMetadataBatchState.Running
