package org.ucfs.intersection

import org.ucfs.input.Edge
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.IVirtualTerminalOrder
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import java.util.IdentityHashMap

internal class IndexedTerminalEdges<V, L : ILabel>(private val input: ITerminalIndexedInputGraph<V, L>) {
    @Suppress("UNCHECKED_CAST")
    private val virtualOrder = input as? IVirtualTerminalOrder<V>
    private val cached = IdentityHashMap<RsmState, List<Map.Entry<ITerminal, RsmEdge>>>()

    fun clear() {
        cached.clear()
    }

    private fun transitions(state: RsmState) = cached.getOrPut(state) {
        val firstByTerminal = LinkedHashMap<ITerminal, RsmEdge>()
        for (edge in state.terminalEdgesStorage) {
            val terminal = edge.symbol as? ITerminal ?: continue
            firstByTerminal.putIfAbsent(terminal, edge)
        }
        val order = virtualOrder
        if (order == null) firstByTerminal.entries.toList()
        else firstByTerminal.entries.sortedBy { order.virtualTerminalOrder(it.key) }
    }

    fun hasMatch(position: V, state: RsmState): Boolean =
        input.preferIndexedLookup(position) &&
            transitions(state).any { input.getEdgesMatching(position, it.key).isNotEmpty() }

    fun forEachAdditional(
        position: V,
        state: RsmState,
        physical: List<Edge<V, L>>,
        follow: (Edge<V, L>, RsmEdge, ITerminal) -> Unit,
    ) {
        if (!input.preferIndexedLookup(position)) return
        for ((terminal, transition) in transitions(state)) {
            var emittedOverlappingLoop = false
            for (edge in input.getEdgesMatching(position, terminal)) {
                if (edge !in physical) {
                    follow(edge, transition, terminal)
                } else if (!emittedOverlappingLoop && edge.targetVertex == position &&
                    virtualOrder?.hasVirtualLoop(position, terminal) == true
                ) {
                    // Expand the virtual loop here. The physical traversal keeps its own occurrence.
                    emittedOverlappingLoop = true
                    follow(edge, transition, terminal)
                }
            }
        }
    }
}
