package org.ucfs.parser

import org.ucfs.input.DefaultTerminalSetMatcher
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.InputGraph
import org.ucfs.input.ITerminalSetInputGraph
import org.ucfs.input.TerminalSetMatcher
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import java.util.Collections
import java.util.IdentityHashMap

/** Immutable recognition memo classes; no Context, GSS or query roots are retained. */
internal class PrefixSccMemo<V> private constructor(
    private val vertices: List<V>,
    private val indices: Map<V, Int>,
    private val representatives: IdentityHashMap<RsmState, IntArray>,
) {
    fun representative(entry: RsmState, vertex: V): V {
        val partition = representatives[entry] ?: return vertex
        val index = indices[vertex] ?: return vertex
        return vertices[partition[index]]
    }

    companion object {
        /** InputGraph.addEdge does not register endpoints in its declared vertex set. */
        fun <V, L : ILabel> prepareFromInput(
            root: RsmState, input: IInputGraph<V, L>, progress: Boolean,
        ): PrefixSccMemo<V>? = try {
            @Suppress("UNCHECKED_CAST")
            val finite = input as? InputGraph<V, L>
            if (finite == null) null else {
                var expanded: MutableSet<V>? = null
                fun include(vertex: V) {
                    if (vertex !in finite.vertices) {
                        if (expanded == null) expanded = LinkedHashSet(finite.vertices)
                        expanded!!.add(vertex)
                    }
                }
                finite.getInputStartVertices().forEach(::include)
                for ((from, edges) in finite.edges) {
                    include(from)
                    for (edge in edges) include(edge.targetVertex)
                }
                prepare(root, input, expanded ?: finite.vertices, progress)
            }
        } catch (failure: RuntimeException) {
            fallback(progress, failure)
            null
        }

        fun <V, L : ILabel> prepare(
            root: RsmState, input: IInputGraph<V, L>, universe: Set<V>, progress: Boolean,
        ): PrefixSccMemo<V>? = try {
            build(root, input, universe, progress)
        } catch (failure: RuntimeException) {
            // Probing an unreachable position must not add a new parse failure.
            // The ordinary parse still performs its own relevant matching/errors.
            fallback(progress, failure)
            null
        }

        private fun fallback(progress: Boolean, failure: RuntimeException) {
            if (progress) System.err.println("#UCFS-GLL-prefix-scc-fallback: ${failure.javaClass.simpleName}")
        }

        private fun <V, L : ILabel> build(
            root: RsmState, input: IInputGraph<V, L>, universe: Set<V>, progress: Boolean,
        ): PrefixSccMemo<V>? {
            if (universe.isEmpty()) return null
            val began = System.nanoTime()
            val visited = Collections.newSetFromMap(IdentityHashMap<RsmState, Boolean>())
            val entries = Collections.newSetFromMap(IdentityHashMap<RsmState, Boolean>())
            val structural = HashMap<RsmState, RsmState>()
            val pending = ArrayDeque<RsmState>(); pending.add(root)
            while (pending.isNotEmpty()) {
                val state = pending.removeLast()
                if (!visited.add(state)) continue
                val same = structural.putIfAbsent(state, state)
                if (same != null && same !== state) {
                    if (progress) System.err.println("#UCFS-GLL-prefix-scc-fallback: equal-distinct-RSM-controls")
                    return null
                }
                for (edge in state.terminalEdgesStorage) pending.add(edge.destinationState)
                for (edge in state.nonterminalEdgesStorage) {
                    pending.add(edge.destinationState)
                    val entry = (edge.symbol as Nonterminal).startState
                    entries.add(entry); pending.add(entry)
                }
            }
            val certificates = IdentityHashMap<RsmState, Set<ITerminal>>()
            for (entry in entries) {
                if (entry === root) continue
                val first = LinkedHashMap<ITerminal, RsmEdge>()
                for (edge in entry.terminalEdgesStorage) first.putIfAbsent(edge.symbol as ITerminal, edge)
                val labels = LinkedHashSet<ITerminal>()
                for ((label, edge) in first) {
                    val next = edge.destinationState
                    if (next === entry || next.nonterminalEdgesStorage.any {
                            (it.symbol as Nonterminal).startState === entry && it.destinationState.isFinal
                        }) labels.add(label)
                }
                if (labels.isNotEmpty()) certificates[entry] = labels
            }
            if (certificates.isEmpty()) return null
            require(universe.size < Int.MAX_VALUE) { "prefix SCC vertex capacity exceeded" }
            val vertices = universe.toList()
            val indices = HashMap<V, Int>(vertices.size)
            vertices.forEachIndexed { index, vertex -> indices[vertex] = index }
            val shared = HashMap<Set<ITerminal>, Partition?>()
            val representatives = IdentityHashMap<RsmState, IntArray>()
            for ((entry, labels) in certificates) {
                val partition = if (shared.containsKey(labels)) shared[labels] else {
                    @Suppress("UNCHECKED_CAST")
                    val capable = input as? ITerminalSetInputGraph<V, L>
                    val matcher: TerminalSetMatcher<V> = capable?.newTerminalSetMatcher()
                        ?: DefaultTerminalSetMatcher(input)
                    labels.forEach { matcher.add(it) }
                    val result = components(vertices, indices, matcher)
                    shared[labels] = result
                    result
                }
                if (partition != null && partition.count < vertices.size) representatives[entry] = checkNotNull(partition.representative)
                if (progress) System.err.println("#UCFS-GLL-prefix-scc: entry=${entry.id}; labels=${labels.size}; vertices=${vertices.size}; components=${partition?.count}; largest=${partition?.largest}")
            }
            if (progress) System.err.println("#UCFS-GLL-prefix-scc-prepared: entries=${representatives.size}; partitions=${shared.size}; dense_cached_cells=${shared.values.sumOf { it?.representative?.size?.toLong() ?: 0L }}; ms=${(System.nanoTime() - began) / 1_000_000}")
            return if (representatives.isEmpty()) null else PrefixSccMemo(vertices, indices, representatives)
        }

        private data class Partition(val representative: IntArray?, val count: Int, val largest: Int)

        /** Iterative Kosaraju; matching is the existing preferred input lookup. */
        private fun <V> components(
            vertices: List<V>, indices: Map<V, Int>, matcher: TerminalSetMatcher<V>,
        ): Partition {
            val n = vertices.size
            val offsets = IntArray(n + 1); val reverseOffsets = IntArray(n + 1)
            var edges = 0L
            for ((from, vertex) in vertices.withIndex()) for (target in matcher.targets(vertex)) {
                val to = indices.getValue(target)
                if (from == to) continue
                require(++edges <= Int.MAX_VALUE) { "prefix SCC edge capacity exceeded" }
                offsets[from + 1]++; reverseOffsets[to + 1]++
            }
            for (i in 1..n) { offsets[i] += offsets[i - 1]; reverseOffsets[i] += reverseOffsets[i - 1] }
            val targets = IntArray(edges.toInt()); val predecessors = IntArray(edges.toInt())
            val cursor = offsets.copyOf(); val reverseCursor = reverseOffsets.copyOf()
            for ((from, vertex) in vertices.withIndex()) for (target in matcher.targets(vertex)) {
                val to = indices.getValue(target)
                if (from == to) continue
                targets[cursor[from]++] = to
                predecessors[reverseCursor[to]++] = from
            }
            for (i in 0 until n) check(cursor[i] == offsets[i + 1] && reverseCursor[i] == reverseOffsets[i + 1]) {
                "input changed during prefix SCC preparation"
            }
            val seen = BooleanArray(n); val stack = IntArray(n); val order = IntArray(n)
            offsets.copyInto(cursor)
            var orderSize = 0
            for (root in 0 until n) {
                if (seen[root]) continue
                var top = 0; stack[top++] = root; seen[root] = true
                while (top > 0) {
                    val vertex = stack[top - 1]
                    val edge = cursor[vertex]
                    if (edge >= offsets[vertex + 1]) { top--; order[orderSize++] = vertex }
                    else {
                        cursor[vertex]++
                        val target = targets[edge]
                        if (!seen[target]) { seen[target] = true; stack[top++] = target }
                    }
                }
            }
            val representative = IntArray(n) { -1 }
            var count = 0; var largest = 0
            for (i in orderSize - 1 downTo 0) {
                val root = order[i]
                if (representative[root] >= 0) continue
                var top = 0; var size = 0
                stack[top++] = root; representative[root] = root; count++
                while (top > 0) {
                    val vertex = stack[--top]; size++
                    for (edge in reverseOffsets[vertex] until reverseOffsets[vertex + 1]) {
                        val predecessor = predecessors[edge]
                        if (representative[predecessor] < 0) {
                            representative[predecessor] = root; stack[top++] = predecessor
                        }
                    }
                }
                largest = maxOf(largest, size)
            }
            return Partition(if (count == n) null else representative, count, largest)
        }
    }
}
