package org.ucfs.parser

import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.FiniteDomainTerminalIndex
import org.ucfs.relation.FiniteRelation
import org.ucfs.relation.FiniteRelationValuePool
import org.ucfs.relation.RelationValuePoolStats
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import java.util.BitSet
import java.util.Collections
import java.util.IdentityHashMap

/** Actual structural counts; a relation may still contain quadratically many domain pairs. */
data class RelationalGllStats(
    val gssNodes: Int = 0,
    val descriptorKeys: Int = 0,
    val processedDeltas: Long = 0,
    val callerEdges: Long = 0,
    val completionKeys: Long = 0,
    val terminalTransfers: Long = 0,
    val returnJoins: Long = 0,
    val maxQueueSize: Int = 0,
)

/**
 * Recognition GLL with finite relations in descriptor, caller-edge and pop payloads.
 * Keys contain original graph vertices and RSM controls, never a domain element. Terminal shift,
 * GSS create and pop use exact relational composition; no application grammar is recognized here.
 * Each parse owns a fresh context. The scalar GLL's optional storage switches do not select modes
 * of this backend; it does not build SPPF or terminal-witness provenance.
 */
class RelationalGll<V> internal constructor(
    private val start: RsmState,
    private val input: FiniteDomainInput<V>,
    sources: Set<V>,
    targets: Set<V>,
) {
    private val sources = sources.toSet()
    private val targets = targets.toSet()

    var stats: RelationalGllStats = RelationalGllStats()
        private set

    /** Only the bounded value cache, not total facts or heap; reset for each parse. */
    var relationValuePoolStats: RelationValuePoolStats = RelationValuePoolStats()
        private set

    // RsmState is a data class whose equality excludes outgoing edges. Physical controls must
    // stay distinct even when names/flags/numId coincide; graph vertices retain normal equality.
    private class InvocationKey<V>(val entry: RsmState, val origin: V) {
        override fun equals(other: Any?): Boolean = other is InvocationKey<*> &&
            entry === other.entry && origin == other.origin
        override fun hashCode(): Int = 31 * System.identityHashCode(entry) + origin.hashCode()
    }
    private class CallerKey<V>(val parent: Invocation<V>, val returnState: RsmState) {
        // Payload/index links never participate in the structural key's equality or hash.
        var prefix = FiniteRelation.EMPTY
        var nextReturn: CallerKey<V>? = null
        override fun equals(other: Any?): Boolean = other is CallerKey<*> &&
            parent === other.parent && returnState === other.returnState
        override fun hashCode(): Int = 31 * System.identityHashCode(parent) + System.identityHashCode(returnState)
    }
    private class Invocation<V>(val entry: RsmState, val origin: V, val id: Int) {
        val seededTags = BitSet()
        val callers = HashMap<CallerKey<V>, CallerKey<V>>()
        val pops = HashMap<V, FiniteRelation>()
        var returnIndex: ReturnIndex<V>? = null
        var returnIndexDisabled = false
    }
    private class ReturnIndex<V> {
        val terminals = HashMap<ITerminal, CallerKey<V>>()
        var fallback: CallerKey<V>? = null
    }

    fun parse(): Map<Pair<V, V>, FiniteRelation> {
        val run = Run()
        try {
            return Collections.unmodifiableMap(run.execute())
        } finally {
            stats = run.snapshotStats()
            relationValuePoolStats = run.snapshotValuePoolStats()
        }
    }

    private inner class Run {
        private val valuePool = FiniteRelationValuePool()
        private fun retain(value: FiniteRelation): FiniteRelation = valuePool.intern(value)
        fun snapshotValuePoolStats(): RelationValuePoolStats = valuePool.snapshot()

        private val domains = HashMap<V, BitSet>()
        private val invocations = HashMap<InvocationKey<V>, Invocation<V>>()
        private val invocationList = ArrayList<Invocation<V>>()
        private val controls = ArrayList<RsmState>()
        private val controlIds = IdentityHashMap<RsmState, Int>()
        private val terminalIndexes = IdentityHashMap<RsmState, Map<ITerminal, List<RsmEdge>>>()
        private val positions = ArrayList<V>()
        private val positionIds = HashMap<V, Int>()
        private val roots = HashSet<Invocation<V>>()
        private val descriptors = RelationalDescriptorStore(valuePool = valuePool)
        private val continuations = RelationalContinuationCache()
        private val result = HashMap<Pair<V, V>, FiniteRelation>()
        private var processed = 0L
        private var transfers = 0L
        private var joins = 0L
        // Only auxiliary label heads are bounded; canonical caller facts are never discarded.
        private var returnIndexLabels = 0
        private val maxReturnIndexLabels = 262144

        private fun mandatoryTerminal(state: RsmState): ITerminal? =
            if (!state.isFinal && state.nonterminalEdgesStorage.isEmpty() &&
                state.terminalEdgesStorage.size == 1)
                state.terminalEdgesStorage.single().symbol as ITerminal else null

        private fun indexCaller(node: Invocation<V>, index: ReturnIndex<V>, caller: CallerKey<V>): Boolean {
            val terminal = mandatoryTerminal(caller.returnState)
            if (terminal == null) {
                caller.nextReturn = index.fallback
                index.fallback = caller
            } else {
                val head = index.terminals[terminal]
                if (head == null) {
                    if (returnIndexLabels == maxReturnIndexLabels) {
                        // A partial index cannot omit the unregistered caller. Retire it wholly.
                        returnIndexLabels -= index.terminals.size
                        node.returnIndex = null
                        node.returnIndexDisabled = true
                        return false
                    }
                    returnIndexLabels++
                }
                caller.nextReturn = head
                index.terminals[terminal] = caller
            }
            return true
        }

        private fun indexedCallers(node: Invocation<V>, end: V): List<CallerKey<V>>? {
            if (node.returnIndexDisabled || node.callers.size < 2) return null
            @Suppress("UNCHECKED_CAST")
            val indexed = input as? FiniteDomainTerminalIndex<V> ?: return null
            if (!indexed.preferTerminalEnumeration(end, node.callers.size)) return null
            val index = node.returnIndex ?: ReturnIndex<V>().also { fresh ->
                node.returnIndex = fresh
                for (caller in node.callers.values)
                    if (!indexCaller(node, fresh, caller)) return null
            }
            val heads = ArrayList<CallerKey<V>>()
            val seen = HashSet<ITerminal>()
            indexed.forEachTerminal(end) { terminal ->
                if (seen.add(terminal)) index.terminals[terminal]?.let { heads.add(it) }
            }
            index.fallback?.let { heads.add(it) }
            // Exact matching and successor lookahead must run after the candidate cursor closes.
            return heads
        }

        private fun domain(vertex: V): BitSet = domains.getOrPut(vertex) {
            input.domain(vertex).clone() as BitSet
        }

        private fun invocation(entry: RsmState, origin: V): Invocation<V> =
            invocations.getOrPut(InvocationKey(entry, origin)) {
                Invocation(entry, origin, invocationList.size).also { invocationList.add(it) }
            }

        private fun enqueue(node: Invocation<V>, state: RsmState, position: V, proposed: FiniteRelation) {
            if (proposed.isEmpty) return
            val stateId = controlIds.getOrPut(state) { controls.size.also { controls.add(state) } }
            val positionId = positionIds.getOrPut(position) { positions.size.also { positions.add(position) } }
            // A nonfinal slot without NT edges must consume a terminal before accepting anything.
            // This is a conservative shape test: exact tag correlations remain in the ordinary
            // composition, and any NT/final state bypasses this rejection entirely.
            if (needsTerminalStep(state) &&
                !continuations.allows(stateId, positionId) { hasTerminalStep(state, position) }) return
            descriptors.offer(node.id, stateId, positionId, proposed)
        }

        private fun needsTerminalStep(state: RsmState): Boolean =
            !state.isFinal && state.nonterminalEdgesStorage.isEmpty()

        private fun hasTerminalStep(state: RsmState, position: V): Boolean =
            state.terminalEdgesStorage.any { edge ->
                var found = false
                input.forEachMatching(position, edge.symbol as ITerminal) { to, transfer ->
                    // Even an empty transfer must not conceal an invalid declared endpoint.
                    validateTransfer(position, to, transfer)
                    if (!transfer.isEmpty) found = true
                }
                found
            }

        private fun seed(node: Invocation<V>, requested: BitSet) {
            val added = requested.clone() as BitSet
            added.and(domain(node.origin))
            added.andNot(node.seededTags)
            if (added.isEmpty) return
            node.seededTags.or(added)
            enqueue(node, node.entry, node.origin, FiniteRelation.identity(added))
        }

        private fun resume(caller: CallerKey<V>, end: V, prefix: FiniteRelation, suffix: FiniteRelation) {
            joins++
            val proposed = prefix.compose(suffix)
            if (proposed.isEmpty) return
            val state = caller.returnState
            if (!state.isFinal && state.nonterminalEdgesStorage.isEmpty() &&
                state.terminalEdgesStorage.size == 1) {
                // This slot can only consume its one terminal. Deliver its successor directly;
                // accepting/NT slots still require ordinary worklist processing.
                shift(caller.parent, state.terminalEdgesStorage.single(), end, proposed)
            } else enqueue(caller.parent, state, end, proposed)
        }

        private fun shift(node: Invocation<V>, edge: RsmEdge, position: V, delta: FiniteRelation) {
            val terminal = edge.symbol as ITerminal
            // Matching may own one reusable cursor. Finish this enumeration before a successor
            // can trigger lookahead, for fused returns just as for ordinary terminal steps.
            val deferred = if (needsTerminalStep(edge.destinationState))
                ArrayList<Pair<V, FiniteRelation>>() else null
            input.forEachMatching(position, terminal) { to, transfer ->
                transfers++
                validateTransfer(position, to, transfer)
                val proposed = delta.compose(transfer)
                if (deferred == null) enqueue(node, edge.destinationState, to, proposed)
                else if (!proposed.isEmpty) deferred.add(to to proposed)
            }
            if (deferred != null) {
                for ((to, proposed) in deferred) enqueue(node, edge.destinationState, to, proposed)
            }
        }

        private fun terminalEdges(state: RsmState, position: V): List<RsmEdge> {
            val ordinary = state.terminalEdgesStorage
            if (ordinary.size < 2) return ordinary
            @Suppress("UNCHECKED_CAST")
            val indexed = input as? FiniteDomainTerminalIndex<V> ?: return ordinary
            if (!indexed.preferTerminalEnumeration(position, ordinary.size)) return ordinary
            val byTerminal = terminalIndexes.getOrPut(state) {
                val index = HashMap<ITerminal, MutableList<RsmEdge>>()
                // Keep every physical destination, even when data-class equality coincides.
                for (edge in ordinary)
                    index.getOrPut(edge.symbol as ITerminal) { ArrayList() }.add(edge)
                index
            }
            val matching = ArrayList<RsmEdge>()
            indexed.forEachTerminal(position) { terminal ->
                byTerminal[terminal]?.let { matching.addAll(it) }
            }
            // The input may use one cursor for candidates and exact transfers. Only after the
            // candidate enumeration returns may execute call shift/forEachMatching.
            return matching
        }

        private fun create(parent: Invocation<V>, returnState: RsmState, entry: RsmState,
                           position: V, proposed: FiniteRelation) {
            val child = invocation(entry, position)
            val key = CallerKey(parent, returnState)
            val caller = child.callers[key] ?: key
            val old = caller.prefix
            val delta = proposed.minus(old)
            if (delta.isEmpty) return
            caller.prefix = retain(old.union(delta))
            if (old.isEmpty) {
                child.callers[caller] = caller
                child.returnIndex?.let { indexCaller(child, it, caller) }
            }
            // A caller arriving after a pop must consume every old completion too.
            for ((end, popped) in child.pops) resume(caller, end, delta, popped)
            // The structural child can already exist, yet acquire new entry tags later.
            seed(child, delta.range())
        }

        private fun pop(node: Invocation<V>, end: V, proposed: FiniteRelation) {
            val old = node.pops[end] ?: FiniteRelation.EMPTY
            val delta = proposed.minus(old)
            if (delta.isEmpty) return
            node.pops[end] = retain(old.union(delta))
            if (node in roots && end in targets) {
                val pair = node.origin to end
                result[pair] = retain((result[pair] ?: FiniteRelation.EMPTY).union(delta))
            }
            val heads = indexedCallers(node, end)
            if (heads == null) {
                for (caller in node.callers.values) resume(caller, end, caller.prefix, delta)
            } else {
                for (head in heads) {
                    var caller: CallerKey<V>? = head
                    while (caller != null) {
                        resume(caller, end, caller.prefix, delta)
                        caller = caller.nextReturn
                    }
                }
            }
        }

        private fun validateTransfer(from: V, to: V, transfer: FiniteRelation) {
            val invalidSources = transfer.domain().apply { andNot(domain(from)) }
            require(invalidSources.isEmpty) { "transfer contains a source outside its vertex domain" }
            val invalidTargets = transfer.range().apply { andNot(domain(to)) }
            require(invalidTargets.isEmpty) { "transfer contains a target outside its vertex domain" }
        }

        fun execute(): Map<Pair<V, V>, FiniteRelation> {
            if (sources.isEmpty() || targets.isEmpty()) return result
            for (source in sources) {
                val tags = domain(source)
                if (tags.isEmpty) continue
                val root = invocation(start, source)
                roots.add(root)
                seed(root, tags)
            }
            while (true) {
                val fact = descriptors.poll() ?: break
                val node = invocationList[fact.invocation]
                val state = controls[fact.state]
                val position = positions[fact.position]
                val delta = fact.relation
                processed++
                if (state.isFinal) pop(node, position, delta)
                // Final states may also have outgoing transitions, including nullable cycles.
                for (edge in terminalEdges(state, position)) {
                    shift(node, edge, position, delta)
                }
                for (edge in state.nonterminalEdgesStorage) {
                    val child = edge.symbol as Nonterminal
                    create(node, edge.destinationState, child.startState, position, delta)
                }
            }
            return result
        }

        fun snapshotStats(): RelationalGllStats = RelationalGllStats(
            gssNodes = invocations.size,
            descriptorKeys = descriptors.size,
            processedDeltas = processed,
            callerEdges = invocations.values.sumOf { it.callers.size.toLong() },
            completionKeys = invocations.values.sumOf { it.pops.size.toLong() },
            terminalTransfers = transfers,
            returnJoins = joins,
            maxQueueSize = descriptors.maxPendingCount,
        )
    }
}
