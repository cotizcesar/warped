package com.warped.data.agentic

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

enum class ToolRiskLevel {
    /** Pure read/compute tools that auto-execute with no side effects. */
    READ_ONLY,

    /** Tools with side effects, external actions, or sensitive access — require user approval. */
    ACTION,
}

data class PendingToolConfirmation(
    val id: String,
    val toolName: String,
    val displayTitle: String,
    val argumentsSummary: String,
)

/**
 * Coordinates inline user approval ("Ask before running") for [ToolRiskLevel.ACTION] tools.
 *
 * Thread-safe, cancellation-safe: if the user taps Stop while waiting for approval,
 * the pending confirmation card clears immediately and `CancellationException` propagates.
 */
@Singleton
class ToolConfirmationGate @Inject constructor() {

    private val mutex = Mutex()
    private val stateLock = Any()
    private val attachedCount = AtomicInteger(0)

    private val _pending = MutableStateFlow<PendingToolConfirmation?>(null)
    val pending: StateFlow<PendingToolConfirmation?> = _pending.asStateFlow()

    @Volatile
    private var activeDeferred: Pair<String, CompletableDeferred<Boolean>>? = null

    /**
     * Reference-counted attach/detach so NavHost crossfade (where the new ChatScreen
     * attaches before the outgoing ChatScreen disposes) never clobbers UI availability.
     */
    fun setUiAttached(attached: Boolean) {
        if (attached) {
            attachedCount.incrementAndGet()
        } else {
            val remaining = attachedCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            if (remaining == 0) {
                cancelPending()
            }
        }
    }

    suspend fun requestApproval(
        toolName: String,
        displayTitle: String,
        argumentsSummary: String,
    ): Boolean {
        if (attachedCount.get() <= 0) return false
        return mutex.withLock {
            val id = UUID.randomUUID().toString()
            val deferred = CompletableDeferred<Boolean>()
            synchronized(stateLock) {
                if (attachedCount.get() <= 0) return@withLock false
                activeDeferred = id to deferred
                _pending.value = PendingToolConfirmation(
                    id = id,
                    toolName = toolName,
                    displayTitle = displayTitle,
                    argumentsSummary = argumentsSummary,
                )
            }
            try {
                deferred.await()
            } finally {
                synchronized(stateLock) {
                    if (activeDeferred?.first == id) {
                        activeDeferred = null
                    }
                    if (_pending.value?.id == id) {
                        _pending.value = null
                    }
                }
            }
        }
    }

    fun respond(id: String, approved: Boolean) {
        val deferred = synchronized(stateLock) {
            val current = activeDeferred
            if (current != null && current.first == id) current.second else null
        }
        deferred?.complete(approved)
    }

    fun cancelPending() {
        val deferred = synchronized(stateLock) {
            val current = activeDeferred
            activeDeferred = null
            _pending.value = null
            current?.second
        }
        deferred?.complete(false)
    }
}
