package org.ucfs.parser

import org.ucfs.input.FiniteDomainInput
import org.ucfs.relation.FiniteRelation
import org.ucfs.relation.FiniteRelationValuePool
import org.ucfs.relation.RelationValuePoolStats
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import java.util.ArrayDeque
import java.util.BitSet
import java.util.Collections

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
        override fun equals(other: Any?): Boolean = other is CallerKey<*> &&
            parent === other.parent && returnState === other.returnState
        override fun hashCode(): Int = 31 * System.identityHashCode(parent) + System.identityHashCode(returnState)
    }
    private class Invocation<V>(val entry: RsmState, val origin: V) {
        val seededTags = BitSet()
        val callers = HashMap<CallerKey<V>, FiniteRelation>()
        val pops = HashMap<V, FiniteRelation>()
    }
    private class DescriptorKey<V>(val invocation: Invocation<V>, val state: RsmState, val position: V) {
        override fun equals(other: Any?): Boolean = other is DescriptorKey<*> &&
            invocation === other.invocation && state === other.state && position == other.position
        override fun hashCode(): Int =
            (31 * System.identityHashCode(invocation) + System.identityHashCode(state)) * 31 + position.hashCode()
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
        private val roots = HashSet<Invocation<V>>()
        private val known = HashMap<DescriptorKey<V>, FiniteRelation>()
        private val pending = HashMap<DescriptorKey<V>, FiniteRelation>()
        private val queue = ArrayDeque<DescriptorKey<V>>()
        private val result = HashMap<Pair<V, V>, FiniteRelation>()
        private var processed = 0L
        private var transfers = 0L
        private var joins = 0L
        private var maxQueued = 0

        private fun domain(vertex: V): BitSet = domains.getOrPut(vertex) {
            input.domain(vertex).clone() as BitSet
        }

        private fun invocation(entry: RsmState, origin: V): Invocation<V> =
            invocations.getOrPut(InvocationKey(entry, origin)) { Invocation(entry, origin) }

        private fun enqueue(key: DescriptorKey<V>, proposed: FiniteRelation) {
            if (proposed.isEmpty) return
            val previous = known[key] ?: FiniteRelation.EMPTY
            val novel = proposed.minus(previous)
            if (novel.isEmpty) return
            val delta = retain(novel)
            known[key] = retain(previous.union(delta))
            val waiting = pending[key]
            if (waiting == null) {
                pending[key] = delta
                queue.addLast(key)
                maxQueued = maxOf(maxQueued, queue.size)
            } else pending[key] = retain(waiting.union(delta))
        }

        private fun seed(node: Invocation<V>, requested: BitSet) {
            val added = requested.clone() as BitSet
            added.and(domain(node.origin))
            added.andNot(node.seededTags)
            if (added.isEmpty) return
            node.seededTags.or(added)
            enqueue(DescriptorKey(node, node.entry, node.origin), FiniteRelation.identity(added))
        }

        private fun resume(caller: CallerKey<V>, end: V, prefix: FiniteRelation, suffix: FiniteRelation) {
            joins++
            enqueue(DescriptorKey(caller.parent, caller.returnState, end), prefix.compose(suffix))
        }

        private fun create(parent: Invocation<V>, returnState: RsmState, entry: RsmState,
                           position: V, proposed: FiniteRelation) {
            val child = invocation(entry, position)
            val caller = CallerKey(parent, returnState)
            val old = child.callers[caller] ?: FiniteRelation.EMPTY
            val delta = proposed.minus(old)
            if (delta.isEmpty) return
            child.callers[caller] = retain(old.union(delta))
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
            for ((caller, prefix) in node.callers) resume(caller, end, prefix, delta)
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
            while (!queue.isEmpty()) {
                val key = queue.removeFirst()
                val delta = checkNotNull(pending.remove(key))
                processed++
                if (key.state.isFinal) pop(key.invocation, key.position, delta)
                // Final states may also have outgoing transitions, including nullable cycles.
                for (edge in key.state.terminalEdgesStorage) {
                    val terminal = edge.symbol as ITerminal
                    input.forEachMatching(key.position, terminal) { to, transfer ->
                        transfers++
                        validateTransfer(key.position, to, transfer)
                        enqueue(DescriptorKey(key.invocation, edge.destinationState, to),
                            delta.compose(transfer))
                    }
                }
                for (edge in key.state.nonterminalEdgesStorage) {
                    val child = edge.symbol as Nonterminal
                    create(key.invocation, edge.destinationState, child.startState, key.position, delta)
                }
            }
            return result
        }

        fun snapshotStats(): RelationalGllStats = RelationalGllStats(
            gssNodes = invocations.size,
            descriptorKeys = known.size,
            processedDeltas = processed,
            callerEdges = invocations.values.sumOf { it.callers.size.toLong() },
            completionKeys = invocations.values.sumOf { it.pops.size.toLong() },
            terminalTransfers = transfers,
            returnJoins = joins,
            maxQueueSize = maxQueued,
        )
    }
}
