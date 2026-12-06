package org.ucfs.parser

import java.util.BitSet
import java.util.Collections
import java.util.IdentityHashMap
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.FiniteDomainTerminalIndex
import org.ucfs.input.FiniteDomainTerminalSetInput
import org.ucfs.input.FiniteDomainTerminalSetMatcher
import org.ucfs.parser.relation.RelationalContinuationCache
import org.ucfs.parser.relation.RelationalDescriptorStore
import org.ucfs.input.relation.FiniteRelation
import org.ucfs.input.relation.FiniteRelationValuePool
import org.ucfs.input.relation.RelationValuePoolStats
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal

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

    var returnGroupStats: RelationalReturnGroupStats = RelationalReturnGroupStats()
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
        var groups: MutableMap<GroupKey<V>, ReturnGroup<V>>? = null
        var overflow: MutableMap<OverflowKey<V>, FiniteRelation>? = null
    }
    private class GroupKey<V>(val parent: Invocation<V>, val destination: RsmState, val weight: FiniteRelation) {
        override fun equals(other: Any?): Boolean = other is GroupKey<*> &&
            parent === other.parent && destination === other.destination && weight == other.weight
        override fun hashCode(): Int = 31 * (31 * System.identityHashCode(parent) +
            System.identityHashCode(destination)) + weight.hashCode()
    }
    private class ReturnGroup<V>(val key: GroupKey<V>, val matcher: FiniteDomainTerminalSetMatcher<V>)
    private class OverflowKey<V>(val parent: Invocation<V>, val destination: RsmState, val terminal: ITerminal) {
        override fun equals(other: Any?): Boolean = other is OverflowKey<*> &&
            parent === other.parent && destination === other.destination && terminal == other.terminal
        override fun hashCode(): Int = 31 * (31 * System.identityHashCode(parent) +
            System.identityHashCode(destination)) + terminal.hashCode()
    }
    private class GroupHistory<V>(val child: Invocation<V>, val group: ReturnGroup<V>, val newGroup: Boolean) {
        val labels = ArrayList<ITerminal>()
    }
    private class OverflowHistory<V>(val child: Invocation<V>, val key: OverflowKey<V>, val delta: FiniteRelation)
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
            returnGroupStats = run.snapshotReturnGroupStats()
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
        @Suppress("UNCHECKED_CAST")
        private val setInput = (input as? FiniteDomainTerminalSetInput<V>)?.takeIf {
            System.getProperty("ucfs.gll.relational.return-sets.enabled", "true").toBooleanStrict()
        }
        private fun limit(name: String, default: Long): Long {
            if (setInput == null) return 0
            val raw = System.getProperty("ucfs.gll.relational.return-sets.$name") ?: return default
            return requireNotNull(raw.toLongOrNull()?.takeIf { it >= 0 }) { "invalid return-set limit $name: $raw" }
        }
        private val maxGroups = limit("max-groups", 65536)
        private val maxLabels = limit("max-labels", Long.MAX_VALUE)
        private val maxWeightWords = limit("max-weight-words", 1048576)
        private val maxMatcherUnits = limit("max-matcher-units", 1048576)
        private var groupCount = 0L
        private var groupLabels = 0L
        private var groupWeightWords = 0L
        private var matcherStorageUnits = 0L
        private var historySetQueries = 0L
        private var freshSetQueries = 0L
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
            shiftTerminal(node, edge.destinationState, edge.symbol as ITerminal, position, delta)
        }

        private fun shiftTerminal(node: Invocation<V>, destination: RsmState, terminal: ITerminal,
                                  position: V, delta: FiniteRelation) {
            // Matching may own one reusable cursor. Finish this enumeration before a successor
            // can trigger lookahead, for fused returns just as for ordinary terminal steps.
            val deferred = if (needsTerminalStep(destination))
                ArrayList<Pair<V, FiniteRelation>>() else null
            input.forEachMatching(position, terminal) { to, transfer ->
                transfers++
                validateTransfer(position, to, transfer)
                val proposed = delta.compose(transfer)
                if (deferred == null) enqueue(node, destination, to, proposed)
                else if (!proposed.isEmpty) deferred.add(to to proposed)
            }
            if (deferred != null) {
                for ((to, proposed) in deferred) enqueue(node, destination, to, proposed)
            }
        }

        private fun resumeSet(group: ReturnGroup<V>, end: V, suffix: FiniteRelation,
                              matcher: FiniteDomainTerminalSetMatcher<V>, historical: Boolean) {
            joins++
            val proposed = group.key.weight.compose(suffix)
            if (proposed.isEmpty) return
            if (historical) historySetQueries++ else freshSetQueries++
            val destination = group.key.destination
            // Even validation can consult input.domain for a first-seen endpoint. Keep raw
            // transfers, including EMPTY ones, until the provider's set cursor has closed.
            val deferred = ArrayList<Pair<V, FiniteRelation>>()
            matcher.forEachMatching(end) { to, transfer ->
                transfers++
                deferred.add(to to transfer)
            }
            for ((to, transfer) in deferred) {
                validateTransfer(end, to, transfer)
                val value = proposed.compose(transfer)
                enqueue(group.key.parent, destination, to, value)
            }
        }

        private fun resumeOverflow(key: OverflowKey<V>, end: V, prefix: FiniteRelation, suffix: FiniteRelation) {
            joins++
            val proposed = prefix.compose(suffix)
            if (!proposed.isEmpty) shiftTerminal(key.parent, key.destination, key.terminal, end, proposed)
        }

        private fun createBatch(parent: Invocation<V>, edges: List<RsmEdge>, position: V, proposed: FiniteRelation) {
            if (edges.isEmpty()) return
            val provider = setInput
            if (provider == null) {
                for (edge in edges) create(parent, edge.destinationState,
                    (edge.symbol as Nonterminal).startState, position, proposed)
                return
            }
            val children = IdentityHashMap<RsmState, Invocation<V>>()
            val seedOrder = ArrayList<Invocation<V>>()
            var histories: IdentityHashMap<ReturnGroup<V>, GroupHistory<V>>? = null
            var overflowHistories: ArrayList<OverflowHistory<V>>? = null
            for (edge in edges) {
                val entry = (edge.symbol as Nonterminal).startState
                val child = children.getOrPut(entry) {
                    invocation(entry, position).also { seedOrder.add(it) }
                }
                val terminal = mandatoryTerminal(edge.destinationState)
                if (terminal == null) {
                    create(parent, edge.destinationState, entry, position, proposed, seedNow = false)
                    continue
                }
                val destination = edge.destinationState.terminalEdgesStorage.single().destinationState
                val key = GroupKey(parent, destination, proposed)
                var group = child.groups?.get(key)
                if (group != null && group.matcher.contains(terminal)) continue
                var newGroup = false
                var admitted = false
                if (groupLabels < maxLabels && (group != null ||
                        (groupCount < maxGroups && proposed.payloadWords <= maxWeightWords - groupWeightWords))) {
                    val matcher = group?.matcher ?: provider.newTerminalSetMatcher()
                    val cost = matcher.additionalStorageUnits(terminal)
                    require(cost >= 0) { "negative requested-set admission cost" }
                    if (cost <= maxMatcherUnits - matcherStorageUnits && matcher.add(terminal)) {
                        if (group == null) {
                            group = ReturnGroup(GroupKey(parent, destination, retain(proposed)), matcher)
                            (child.groups ?: HashMap<GroupKey<V>, ReturnGroup<V>>().also { child.groups = it })[group.key] = group
                            groupCount++
                            groupWeightWords += proposed.payloadWords
                            newGroup = true
                        }
                        groupLabels++
                        matcherStorageUnits += cost
                        admitted = true
                    }
                }
                if (admitted) {
                    if (child.pops.isNotEmpty()) {
                        val accepted = checkNotNull(group)
                        val pending = histories ?: IdentityHashMap<ReturnGroup<V>, GroupHistory<V>>().also { histories = it }
                        pending.getOrPut(accepted) { GroupHistory(child, accepted, newGroup) }.labels.add(terminal)
                    }
                } else {
                    // An admission refusal never clears authoritative groups or omits this contribution.
                    val overflowKey = OverflowKey(parent, destination, terminal)
                    val old = child.overflow?.get(overflowKey) ?: FiniteRelation.EMPTY
                    val delta = proposed.minus(old)
                    if (!delta.isEmpty) {
                        (child.overflow ?: HashMap<OverflowKey<V>, FiniteRelation>().also { child.overflow = it })[overflowKey] =
                            retain(old.union(delta))
                        if (child.pops.isNotEmpty()) {
                            val pending = overflowHistories ?: ArrayList<OverflowHistory<V>>().also { overflowHistories = it }
                            pending.add(OverflowHistory(child, overflowKey, delta))
                        }
                    }
                }
            }
            // Registration is complete before any replay. Only labels added in this batch consume old pops.
            histories?.values?.forEach { history ->
                if (history.newGroup) {
                    for ((end, popped) in history.child.pops)
                        resumeSet(history.group, end, popped, history.group.matcher, true)
                } else {
                    val deltaMatcher = provider.newTerminalSetMatcher()
                    val declined = ArrayList<ITerminal>()
                    var accepted = false
                    for (terminal in history.labels) {
                        if (deltaMatcher.add(terminal)) accepted = true else declined.add(terminal)
                    }
                    for ((end, popped) in history.child.pops) {
                        if (accepted) resumeSet(history.group, end, popped, deltaMatcher, true)
                        for (terminal in declined) resumeOverflow(OverflowKey(history.group.key.parent,
                            history.group.key.destination, terminal), end, history.group.key.weight, popped)
                    }
                }
            }
            overflowHistories?.forEach { history ->
                for ((end, popped) in history.child.pops) resumeOverflow(history.key, end, history.delta, popped)
            }
            // Seed even on overflow or already-covered contributions; a child can acquire entry tags late.
            if (children.isNotEmpty()) {
                val requested = proposed.range()
                for (child in seedOrder) seed(child, requested)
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
                           position: V, proposed: FiniteRelation, seedNow: Boolean = true) {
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
            if (seedNow) seed(child, delta.range())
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
            node.groups?.values?.forEach { group -> resumeSet(group, end, delta, group.matcher, false) }
            node.overflow?.forEach { (key, prefix) -> resumeOverflow(key, end, prefix, delta) }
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
                createBatch(node, state.nonterminalEdgesStorage, position, delta)
            }
            return result
        }

        fun snapshotStats(): RelationalGllStats = RelationalGllStats(
            gssNodes = invocations.size,
            descriptorKeys = descriptors.size,
            processedDeltas = processed,
            callerEdges = invocations.values.sumOf { it.callers.size.toLong() +
                (it.groups?.size ?: 0) + (it.overflow?.size ?: 0) },
            completionKeys = invocations.values.sumOf { it.pops.size.toLong() },
            terminalTransfers = transfers,
            returnJoins = joins,
            maxQueueSize = descriptors.maxPendingCount,
        )

        fun snapshotReturnGroupStats(): RelationalReturnGroupStats = RelationalReturnGroupStats(
            groups = groupCount, labelMemberships = groupLabels, weightPayloadWords = groupWeightWords,
            matcherStorageUnits = matcherStorageUnits,
            overflowRecords = invocations.values.sumOf { it.overflow?.size?.toLong() ?: 0 },
            regularCallerRecords = invocations.values.sumOf { it.callers.size.toLong() },
            historySetQueries = historySetQueries, freshSetQueries = freshSetQueries,
        )
    }
}

/** Stored recognition continuations and actual union queries, not total JVM memory or path counts. */
data class RelationalReturnGroupStats(
    val groups: Long = 0,
    val labelMemberships: Long = 0,
    val weightPayloadWords: Long = 0,
    val matcherStorageUnits: Long = 0,
    val overflowRecords: Long = 0,
    val regularCallerRecords: Long = 0,
    val historySetQueries: Long = 0,
    val freshSetQueries: Long = 0,
)
