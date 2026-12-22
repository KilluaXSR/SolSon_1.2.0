package com.solson.core.resources

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class ActiveWorkloadKind {
    IDLE,
    TEXT_INFERENCE,
    VISION_INFERENCE,
    OCR_EXTRACTION,
    IMAGE_GENERATION,
    IMAGE_EDIT,
    MODEL_BENCHMARK
}

sealed interface CoordinatedResult<out T> {
    data class Executed<T>(
        val value: T,
        val decision: BudgetDecision
    ) : CoordinatedResult<T>

    data class BudgetRejected(
        val decision: BudgetDecision.Rejected
    ) : CoordinatedResult<Nothing>

    data class Busy(
        val currentWorkload: ActiveWorkloadKind
    ) : CoordinatedResult<Nothing>
}

/**
 * Single-owner heavy-workload serializer layered directly on top of the existing
 * [ResourceBudgetManager] (does NOT introduce a second memory budget engine).
 *
 * Guarantees:
 * - Mutual exclusion across LLM inference, AI image generation, heavy bitmap edits, and benchmarks.
 * - Strict unload-first, re-measure-second semantics when exclusive memory is required.
 * - Automatic workload reset to [ActiveWorkloadKind.IDLE] on success, exception, or cancellation.
 */
class WorkloadCoordinator(
    private val resourceBudgetManager: ResourceBudgetManager
) {
    private val mutex = Mutex()

    private val _activeWorkload = MutableStateFlow(ActiveWorkloadKind.IDLE)
    val activeWorkload: StateFlow<ActiveWorkloadKind> = _activeWorkload.asStateFlow()

    /**
     * Runs [block] exclusively under [mutex] after validating safe memory headroom
     * via [ResourceBudgetManager.evaluateAfterUnloadIfNeeded].
     * If another heavy workload is currently active and [waitIfBusy] is false, returns [CoordinatedResult.Busy].
     */
    suspend fun <T> runExclusive(
        kind: ActiveWorkloadKind,
        requirement: TaskRequirement,
        isLlmLoaded: () -> Boolean,
        unloadLlm: suspend () -> Boolean,
        allowUnloadOnPressure: Boolean = true,
        waitIfBusy: Boolean = false,
        block: suspend (BudgetDecision) -> T
    ): CoordinatedResult<T> {
        require(kind != ActiveWorkloadKind.IDLE) { "Workload kind must not be IDLE" }
        val acquired = if (waitIfBusy) {
            mutex.lock()
            true
        } else {
            mutex.tryLock()
        }
        if (!acquired) {
            return CoordinatedResult.Busy(_activeWorkload.value)
        }
        return try {
            val decision = resourceBudgetManager.evaluateAfterUnloadIfNeeded(
                requirement = requirement,
                isLlmLoaded = isLlmLoaded,
                unloadLlm = unloadLlm,
                allowUnloadOnPressure = allowUnloadOnPressure
            )
            if (decision is BudgetDecision.Rejected) {
                return CoordinatedResult.BudgetRejected(decision)
            }
            _activeWorkload.value = kind
            val value = block(decision)
            CoordinatedResult.Executed(value = value, decision = decision)
        } finally {
            _activeWorkload.value = ActiveWorkloadKind.IDLE
            mutex.unlock()
        }
    }

    /**
     * Convenience wrapper for lightweight tasks that can still honor mutual exclusion
     * without unloading an idle LLM unless safe budget is insufficient.
     */
    suspend fun <T> runWithBudget(
        kind: ActiveWorkloadKind,
        requirement: TaskRequirement,
        isLlmLoaded: () -> Boolean,
        unloadLlm: suspend () -> Boolean,
        block: suspend (BudgetDecision) -> T
    ): CoordinatedResult<T> = mutex.withLock {
        require(kind != ActiveWorkloadKind.IDLE) { "Workload kind must not be IDLE" }
        val decision = resourceBudgetManager.evaluateAfterUnloadIfNeeded(
            requirement = requirement,
            isLlmLoaded = isLlmLoaded,
            unloadLlm = unloadLlm,
            allowUnloadOnPressure = false
        )
        if (decision is BudgetDecision.Rejected) {
            return@withLock CoordinatedResult.BudgetRejected(decision)
        }
        _activeWorkload.value = kind
        try {
            CoordinatedResult.Executed(value = block(decision), decision = decision)
        } finally {
            _activeWorkload.value = ActiveWorkloadKind.IDLE
        }
    }
}
