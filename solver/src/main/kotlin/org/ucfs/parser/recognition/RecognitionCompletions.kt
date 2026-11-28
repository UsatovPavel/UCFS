package org.ucfs.parser.recognition

import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.descriptors.OpenAddressingInterner
import java.util.IdentityHashMap

/** Exact endpoint histories for recognition; no internal SPPF ranges are retained. */
internal class RecognitionCompletions<V>(
    private val maxCachedExceptions: Int = 1 shl 20,
    private val maxRowExceptions: Int = 1 shl 16,
    private val enableColumns: Boolean = java.lang.Boolean.getBoolean("ucfs.gll.accepted-columns"),
    private val maxCacheableOwners: Int = Int.MAX_VALUE,
) {
    init { require(maxCachedExceptions >= 0 && maxRowExceptions >= 0 && maxCacheableOwners >= 0) }

    private class History(val cacheOrdinal: Int) {
        val ends = OpenAddressingInterner<Any>(4)
        var selected: RsmState? = null
        var exceptions: HashSet<Any>? = null
        var exceptionHighWater = 0
        var disabled = false
        var replayLog: ArrayList<Any>? = null
        var replayBorrowers = 0L
    }
    // A GSS node's old popped field was owned by that physical node, not by equals().
    private val histories = IdentityHashMap<GssNode<V>, History>()
    private var bulkLeafReplay: BulkLeafReplayState<V>? = null
    internal val bulkLeafReplayEnabled: Boolean get() = bulkLeafReplay != null

    internal fun enableBulkLeafReplay(state: BulkLeafReplayState<V>) {
        if (bulkLeafReplay === state) return
        check(bulkLeafReplay == null)
        state.attachOwner(this)
        bulkLeafReplay = state
    }

    internal fun retireBulkIndices() {
        val state = bulkLeafReplay ?: return
        state.retireOwner(this)
        bulkLeafReplay = null
    }

    @Suppress("UNCHECKED_CAST")
    private fun endpointValue(value: Any): V = if (value === nullEndpoint) null as V else value as V

    internal fun replayUnknownLeafEnds(
        child: GssNode<V>, caller: GssNode<V>, control: RsmState, visit: (V) -> Unit,
    ): Boolean {
        val state = bulkLeafReplay ?: return false
        val childHistory = histories[child]
        val callerHistory = histories[caller]
        if (callerHistory == null || callerHistory.selected !== control) return state.rejectUnqualifiedReplay()
        if (childHistory == null || childHistory.ends.size == 0 ||
            (child === caller && callerHistory.exceptions.isNullOrEmpty())) return state.acceptEmptyDelta(this)
        // Scalar replay is cheaper than scanning a larger exception set, or
        // building a much larger cold caller row for a tiny child history.
        val childSize = childHistory.ends.size
        if ((callerHistory.exceptions?.size ?: 0) > childSize ||
            (!state.hasCompleteRow(caller) && callerHistory.ends.size.toLong() > 64L * childSize)) {
            return state.rejectUnqualifiedReplay()
        }
        return state.replay(this, child, caller, false,
            selected = { bulkLeafReplay === state && callerHistory?.selected === control },
            childEnds = { emit -> forEach(child, emit) },
            callerEnds = { emit -> forEach(caller, emit) },
            exceptions = { emit -> callerHistory?.exceptions?.forEach { emit(endpointValue(it)) } },
            findStoredChild = { key, emit ->
                val stored = childHistory?.ends?.find(key ?: nullEndpoint)
                if (stored == null) false else { emit(endpointValue(stored)); true }
            },
            visit = visit)
    }
    private var nextCacheOrdinal = 1L
    private var columns: AcceptedColumnCache? = null
    var acceptedColumnLookups = 0L
        private set
    var acceptedColumnHits = 0L
        private set
    val acceptedColumnReplacements: Long get() = columns?.replacements ?: 0L

    private fun newHistory(): History {
        val ordinal = if (enableColumns && nextCacheOrdinal <= maxCacheableOwners.toLong())
            nextCacheOrdinal++.toInt() else 0
        return History(ordinal)
    }
    var endpointCount: Long = 0
        private set
    var cachedExceptionCount: Long = 0
        private set
    var activeCacheRows: Long = 0
        private set
    var disabledCacheRows: Long = 0
        private set
    var cacheChecks: Long = 0
        private set
    var cacheControlChecks: Long = 0
        private set
    var cacheHits: Long = 0
        private set
    var replayLogEntries: Long = 0
        private set

    fun record(node: GssNode<V>, end: V): Boolean = record(node, end, null)

    /** Called after the original empty-prefix descriptor was inserted into handled storage. */
    fun recordAccepted(node: GssNode<V>, end: V, control: RsmState): Boolean =
        record(node, end, control)

    private fun record(node: GssNode<V>, end: V, control: RsmState?): Boolean {
        val state = bulkLeafReplay ?: return recordWithoutBulk(node, end, control)
        state.beginRecord(this)
        try {
            val added = recordWithoutBulk(node, end, control)
            if (added) state.endpointAdded(node, end)
            return added
        } catch (failure: Exception) {
            // The main set may already contain a new end. A retry can then
            // return added=false, so a partial side index must not survive.
            state.invalidate(node)
            histories[node]?.let { disable(it) }
            throw failure
        } finally {
            state.endRecord()
        }
    }

    private fun recordWithoutBulk(node: GssNode<V>, end: V, control: RsmState?): Boolean {
        val history = histories.getOrPut(node) { newHistory() }
        val key: Any = end ?: nullEndpoint
        if (!history.disabled && history.selected == null && control != null && control.isFinal &&
            control.terminalEdgesStorage.isEmpty() && control.nonterminalEdgesStorage.isEmpty()) {
            val oldSize = history.ends.size
            if (oldSize > maxRowExceptions || cachedExceptionCount + oldSize > maxCachedExceptions) {
                disable(history)
            } else {
                history.selected = control
                activeCacheRows++
                if (oldSize > 0) {
                    history.exceptions = HashSet<Any>().also { exceptions ->
                        history.ends.forEach { exceptions.add(it) }
                    }
                    history.exceptionHighWater = oldSize
                    cachedExceptionCount += oldSize
                }
            }
        }
        val added = history.ends.add(key)
        if (added) endpointCount++
        if (history.selected != null) {
            if (history.selected == control) {
                val exceptions = history.exceptions
                if (exceptions != null && exceptions.remove(key)) {
                    cachedExceptionCount--
                    if (exceptions.isEmpty()) {
                        history.exceptions = null
                        history.exceptionHighWater = 0
                    } else if (exceptions.size < history.exceptionHighWater / 4) {
                        // Bound retained bucket arrays as exceptions disappear.
                        history.exceptions = HashSet(exceptions)
                        history.exceptionHighWater = exceptions.size
                    }
                }
            } else if (added) {
                val size = history.exceptions?.size ?: 0
                if (size + 1 > maxRowExceptions || cachedExceptionCount + 1 > maxCachedExceptions) {
                    disable(history)
                } else {
                    val exceptions = history.exceptions ?: HashSet<Any>().also { history.exceptions = it }
                    if (exceptions.add(key)) {
                        cachedExceptionCount++
                        history.exceptionHighWater = maxOf(history.exceptionHighWater, exceptions.size)
                    }
                }
            }
        }
        if (added) history.replayLog?.let { it.add(key); replayLogEntries++ }
        return added
    }

    /** Stable append order for an explicit borrowed history; does not publish acceptance proofs. */
    fun replayView(node: GssNode<V>): CompletionReplayView<V> {
        val history = histories.getOrPut(node) { newHistory() }
        val values = history.replayLog ?: ArrayList<Any>(history.ends.size).also { log ->
            history.ends.forEach { log.add(it) }
            history.replayLog = log
            replayLogEntries += log.size
        }
        history.replayBorrowers++
        return CompletionReplayView(values, nullEndpoint) {
            check(history.replayBorrowers > 0)
            history.replayBorrowers--
            if (history.replayBorrowers == 0L) {
                check(history.replayLog === values)
                history.replayLog = null
                replayLogEntries -= values.size.toLong()
            }
        }
    }

    /** True proves an event at this control; false is unknown and requires ordinary membership. */
    fun wasAcceptedAt(node: GssNode<V>, control: RsmState, end: V): Boolean {
        cacheChecks++
        val history = histories[node] ?: return false
        if (history.selected != control) return false
        cacheControlChecks++
        val key: Any = end ?: nullEndpoint
        val column = if (enableColumns && history.cacheOrdinal > 0) {
            acceptedColumnLookups++
            val cache = columns ?: AcceptedColumnCache().also { columns = it }
            cache.column(key, checkNotNull(history.selected))
        } else null
        // Resolving an endpoint key may call user hash/equals which can disable
        // this history and clear its exception metadata. Unknown then requires
        // the handled authority, even if a column was successfully resolved.
        if (enableColumns && history.selected != control) return false
        val version = column?.version ?: 0L
        if (column?.contains(history.cacheOrdinal, version) == true) {
            acceptedColumnHits++
            cacheHits++
            return true
        }
        val known = history.ends.contains(key) && history.exceptions?.contains(key) != true
        // The authoritative row itself also invokes user hash/equals. A cleared
        // exception set after disable must never be mistaken for acceptance.
        if (enableColumns && history.selected != control) return false
        if (known) {
            cacheHits++
            // A user equality callback may have replaced the column while the
            // row was probed. The nonwrapping version rejects that stale write.
            column?.remember(history.cacheOrdinal, version)
        }
        return known
    }

    private fun disable(history: History) {
        if (history.disabled) return
        history.disabled = true
        disabledCacheRows++
        if (history.selected != null) activeCacheRows--
        history.selected = null
        cachedExceptionCount -= history.exceptions?.size ?: 0
        history.exceptions = null
        history.exceptionHighWater = 0
    }

    @Suppress("UNCHECKED_CAST")
    fun forEach(node: GssNode<V>, visit: (V) -> Unit) {
        val ends = histories[node]?.ends ?: return
        ends.forEach { value -> visit(if (value === nullEndpoint) null as V else value as V) }
    }

    private companion object {
        val nullEndpoint = Any()
    }
}

/** A prefix is selected by the consumer's notifications, not by the source's current size. */
internal class CompletionReplayView<V>(values: ArrayList<Any>, private val nullKey: Any, onClose: () -> Unit) {
    private var values: ArrayList<Any>? = values
    private var release: (() -> Unit)? = onClose
    val size: Int get() = checkNotNull(values).size
    fun lastMatches(end: V): Boolean = checkNotNull(values).lastOrNull() == (end ?: nullKey)
    fun containsPrefix(count: Int, end: V): Boolean {
        val data = checkNotNull(values)
        val key = end ?: nullKey
        repeat(count) { if (data[it] == key) return true }
        return false
    }

    @Suppress("UNCHECKED_CAST")
    fun at(index: Int): V = checkNotNull(values)[index].let { if (it === nullKey) null as V else it as V }

    fun close() {
        val action = release ?: return
        release = null
        values = null
        action()
    }
}
