package org.ucfs.parser

import java.util.ConcurrentModificationException
import java.util.IdentityHashMap
import org.ucfs.gss.GssNode

/** Bounded exact side indices for historical leaf replay; ordinary histories remain authoritative. */
internal class BulkLeafReplayState<V> private constructor(
    private val ordinals: Map<V, Int>,
    private val vertices: Array<Any?>,
    private val budget: OrdinalCacheBudget,
    private val maxSnapshot: Int,
) {
    private var owner: Any? = null
    private var rows = IdentityHashMap<GssNode<V>, OrdinalWordRow>(1)
    private var metadataCharge = 0L
    private var allowNewRows = true
    private var mutationDepth = 0
    private var mutationStamp = 0L
    private var cacheGeneration = 0L
    private var replayActive = false
    private var scratch = EMPTY_SCRATCH
    private var scratchCharge = 0L
    private var scratchCount = 0

    var replayCalls = 0L
        private set
    var optimizedCalls = 0L
        private set
    var wordProbes = 0L
        private set
    var deliveredEvents = 0L
        private set
    var fallbackCalls = 0L
        private set
    var pressureResets = 0L
        private set
    var emptyDeltaCalls = 0L
        private set
    val retainedBytes: Long get() = budget.currentBytes
    val peakBytes: Long get() = budget.peakBytes

    fun attachOwner(next: Any) {
        check(owner == null || owner === next) { "bulk cache already belongs to another authority" }
        owner = next
    }

    fun retireOwner(previous: Any) {
        check(owner === previous)
        check(mutationDepth == 0 && !replayActive) { "cannot retire active bulk replay or record" }
        clearIndices(pressure = false)
        owner = null
    }

    fun beginRecord(current: Any) {
        check(owner === current)
        check(mutationStamp <= Long.MAX_VALUE - 2) { "bulk mutation stamp exhausted" }
        mutationStamp++
        mutationDepth++
    }

    fun endRecord() {
        check(mutationDepth > 0)
        mutationDepth--
        check(mutationStamp != Long.MAX_VALUE) { "bulk mutation stamp exhausted" }
        mutationStamp++
    }

    fun invalidate(node: GssNode<V>) {
        rows.remove(node)?.close()
        // Map capacity does not shrink on removal; retain its metadata charge.
    }

    fun endpointAdded(node: GssNode<V>, endpoint: V) {
        check(mutationDepth > 0)
        val row = rows[node] ?: return
        try {
            val ordinal = ordinalOf(endpoint)
            // An ordinal lookup callback may have already invalidated this row.
            if (rows[node] !== row) return
            if (ordinal == null) {
                invalidate(node)
                allowNewRows = false
                return
            }
            if (row.add(ordinal) == OrdinalWordRow.AddResult.Refused) {
                invalidate(node)
                clearIndices(pressure = true)
            }
        } catch (failure: Exception) {
            invalidate(node)
            throw failure
        }
    }

    fun rejectUnqualifiedReplay(): Boolean { replayCalls++; return fallback() }

    /** Caller already proved an empty selected delta without any callbacks. */
    fun acceptEmptyDelta(current: Any): Boolean {
        replayCalls++
        if (owner !== current || mutationDepth != 0 || replayActive) return fallback()
        optimizedCalls++; emptyDeltaCalls++
        return true
    }

    private fun clearIndices(pressure: Boolean) {
        check(cacheGeneration != Long.MAX_VALUE) { "bulk cache generation exhausted" }
        for (row in rows.values) row.close()
        if (metadataCharge != 0L) {
            rows = IdentityHashMap(1)
            budget.release(metadataCharge)
            metadataCharge = 0
        } else rows.clear()
        allowNewRows = true
        cacheGeneration++
        if (pressure) pressureResets++
        // A synchronous outer replay can still own its scratch snapshot.
    }

    private fun pressureAfterFailure() {
        if (metadataCharge != 0L || rows.isNotEmpty()) clearIndices(pressure = true)
        else allowNewRows = false
    }

    private fun ordinalOf(value: V): Int? = ordinals[value]?.takeIf { it in vertices.indices }

    @Suppress("UNCHECKED_CAST")
    private fun vertexAt(ordinal: Int): V = vertices[ordinal] as V

    private fun rowFor(
        node: GssNode<V>, scan: ((V) -> Unit) -> Unit, valid: () -> Boolean,
    ): OrdinalWordRow? {
        if (!valid()) return null
        rows[node]?.let { return it }
        if (!allowNewRows) return null
        if (!budget.reserve(METADATA_BYTES)) {
            pressureAfterFailure()
            return null
        }
        val row = OrdinalWordRow.create(budget)
        if (row == null) {
            budget.release(METADATA_BYTES)
            pressureAfterFailure()
            return null
        }
        var published = false
        var pressure = false
        try {
            scan { endpoint ->
                val ordinal = ordinalOf(endpoint) ?: throw UnknownOrdinal
                if (!valid()) throw InvalidSnapshot
                if (row.add(ordinal) == OrdinalWordRow.AddResult.Refused) throw BudgetRefusal
            }
            if (!valid()) return null
            rows[node] = row
            metadataCharge += METADATA_BYTES
            published = true
            return row
        } catch (_: UnknownOrdinal) {
            allowNewRows = false
            return null
        } catch (_: InvalidSnapshot) {
            return null
        } catch (_: BudgetRefusal) {
            pressure = true
            return null
        } catch (failure: ConcurrentModificationException) {
            if (!valid()) return null
            throw failure
        } finally {
            if (!published) {
                row.close()
                budget.release(METADATA_BYTES)
            }
            if (pressure) pressureAfterFailure()
        }
    }

    private fun append(ordinal: Int) {
        if (scratchCount == maxSnapshot) throw DeltaLimit
        if (scratchCount == scratch.size) {
            val capacity = minOf(maxSnapshot, if (scratch.isEmpty()) 16 else scratch.size * 2)
            val charge = 32L + 4L * capacity
            if (!budget.reserve(charge)) throw BudgetRefusal
            var installed = false
            try {
                val next = scratch.copyOf(capacity)
                val previousCharge = scratchCharge
                scratch = next
                scratchCharge = charge
                installed = true
                budget.release(previousCharge)
            } finally {
                if (!installed) budget.release(charge)
            }
        }
        scratch[scratchCount++] = ordinal
    }

    /** False delegates the complete old history to ordinary scalar resume. */
    fun replay(
        current: Any, child: GssNode<V>, caller: GssNode<V>, childEmpty: Boolean,
        selected: () -> Boolean,
        childEnds: ((V) -> Unit) -> Unit,
        callerEnds: ((V) -> Unit) -> Unit,
        exceptions: ((V) -> Unit) -> Unit,
        findStoredChild: (V, (V) -> Unit) -> Boolean,
        visit: (V) -> Unit,
    ): Boolean {
        replayCalls++
        if (owner !== current || mutationDepth != 0 || replayActive) return fallback()
        val stamp = mutationStamp
        val generation = cacheGeneration
        fun valid(): Boolean = owner === current && mutationDepth == 0 &&
            mutationStamp == stamp && cacheGeneration == generation && selected()
        replayActive = true
        scratchCount = 0
        try {
            if (!valid()) return fallback()
            if (childEmpty) { optimizedCalls++; return true }
            // Physical identity gives E=A without building either side index.
            // It does not prove that X is empty: those events remain required.
            val self = child === caller
            val e: OrdinalWordRow? = if (self) null else {
                rowFor(child, childEnds, ::valid) ?: return fallback()
            }
            if (!valid()) return fallback()
            if (!self) {
                val childRow = checkNotNull(e)
                val a = rowFor(caller, callerEnds, ::valid) ?: return fallback()
                if (!valid()) return fallback()
                val previousProbes = childRow.differenceWordProbes
                try {
                    childRow.forEachNotIn(a) { append(it) }
                } finally {
                    wordProbes += childRow.differenceWordProbes - previousProbes
                }
            }
            exceptions { endpoint ->
                val ordinal = ordinalOf(endpoint) ?: throw UnknownOrdinal
                // The lookup can invoke a record callback and evict e.
                if (!valid()) throw InvalidSnapshot
                if (self || checkNotNull(e).contains(ordinal)) append(ordinal)
            }
            if (!valid()) return fallback()
            val count = scratchCount
            val snapshot = scratch
            if (count != 0) {
                val emitOriginal: (V) -> Unit = { original ->
                    if (!valid()) throw InvalidSnapshot
                    visit(original)
                    deliveredEvents++
                    if (!valid()) throw InvalidSnapshot
                }
                for (index in 0 until count) {
                    if (!valid()) return fallback()
                    val found = findStoredChild(vertexAt(snapshot[index]), emitOriginal)
                    if (!found) {
                        invalidate(child)
                        return fallback()
                    }
                }
            }
            optimizedCalls++
            return true
        } catch (abort: Abort) {
            when (abort) {
                BudgetRefusal -> clearIndices(pressure = true)
                UnknownOrdinal -> allowNewRows = false
                InvalidSnapshot, DeltaLimit -> Unit
            }
            return fallback()
        } catch (failure: ConcurrentModificationException) {
            if (!valid()) return fallback()
            throw failure
        } finally {
            scratchCount = 0
            replayActive = false
        }
    }

    private fun fallback(): Boolean { fallbackCalls++; return false }

    fun retentionSummary(): String = "bulk_leaf_mode=${owner != null};bulk_replay_calls=$replayCalls;" +
        "bulk_optimized_calls=$optimizedCalls;bulk_word_probes=$wordProbes;" +
        "bulk_resume_events=$deliveredEvents;bulk_fallbacks=$fallbackCalls;" +
        "bulk_empty_delta_calls=$emptyDeltaCalls;" +
        "bulk_cached_rows=${rows.size};bulk_model_bytes=$retainedBytes;" +
        "bulk_model_peak=$peakBytes;bulk_pressure_resets=$pressureResets"

    companion object {
        private const val METADATA_BYTES = 64L
        private const val STATE_DICTIONARY_BASE_BYTES = 352L
        private val EMPTY_SCRATCH = IntArray(0)
        private val UNASSIGNED = Any()
        fun <V> create(
            ordinals: Map<V, Int>, maxBytes: Long = 512L * 1024 * 1024,
            maxSnapshot: Int = 65536,
        ): BulkLeafReplayState<V>? {
            require(maxBytes >= 0 && maxSnapshot in 0..65536)
            val charge = STATE_DICTIONARY_BASE_BYTES + 8L * ordinals.size
            val budget = OrdinalCacheBudget(maxBytes)
            if (!budget.reserve(charge)) return null
            try {
                val reverse = Array<Any?>(ordinals.size) { UNASSIGNED }
                for ((value, ordinal) in ordinals) {
                    require(ordinal in reverse.indices && reverse[ordinal] === UNASSIGNED) { "ordinals must be a dense bijection" }
                    reverse[ordinal] = value
                }
                require(reverse.none { it === UNASSIGNED }) { "ordinal dictionary has holes" }
                return BulkLeafReplayState(ordinals, reverse, budget, maxSnapshot)
            } catch (failure: Throwable) {
                budget.release(charge)
                throw failure
            }
        }
    }

    private sealed class Abort : RuntimeException(null, null, false, false)
    private object UnknownOrdinal : Abort()
    private object InvalidSnapshot : Abort()
    private object BudgetRefusal : Abort()
    private object DeltaLimit : Abort()
}
