package org.ucfs.intersection

import org.ucfs.descriptors.Descriptor
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.parser.IGll
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.symbol.Symbol
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal

object IntersectionEngine : IIntersectionEngine {


    /**
     * Process outgoing edges from input position in given descriptor, according to processing logic, represented as
     * separate functions for both outgoing terminal and nonterminal edges from rsmState in descriptor
     * @param gll - Gll parser instance
     * @param descriptor - descriptor, represents current parsing stage
     */
    override fun <VertexType, LabelType : ILabel> handleEdges(
        gll: IGll<VertexType, LabelType>,
        descriptor: Descriptor<VertexType>,
    ) {
        val input = gll.ctx.input
        @Suppress("UNCHECKED_CAST")
        val indexed = input as? ITerminalIndexedInputGraph<VertexType, LabelType>
        if (indexed != null && indexed.preferIndexedLookup(descriptor.inputPosition)) {
            for (rsmEdge in descriptor.rsmState.terminalEdgesStorage) {
                val terminal = rsmEdge.symbol as ITerminal
                for (inputEdge in indexed.getEdgesMatching(descriptor.inputPosition, terminal)) {
                    require(inputEdge.label.terminal == terminal) { "indexed graph returned an edge with the wrong terminal" }
                    gll.handleTerminalEdge(descriptor, inputEdge, rsmEdge.destinationState, terminal)
                }
            }
        } else {
            val transitions = gll.ctx.rsmTerminalIndex.getOrPut(descriptor.rsmState) {
                HashMap<Symbol, RsmEdge>().apply {
                    for (edge in descriptor.rsmState.terminalEdgesStorage) {
                        putIfAbsent(edge.symbol, edge)
                    }
                }
            }
            for (inputEdge in input.getEdges(descriptor.inputPosition)) {
                val inputTerminal = inputEdge.label.terminal
                val rsmEdge = if (inputTerminal == null) null else transitions[inputTerminal]
                if (rsmEdge != null) {
                    gll.handleTerminalEdge(
                        descriptor, inputEdge, rsmEdge.destinationState, rsmEdge.symbol as ITerminal
                    )
                }
            }
        }

        for (nonterminalEdge in descriptor.rsmState.nonterminalEdgesStorage) {
            gll.handleNonterminalEdge(
                descriptor, nonterminalEdge.destinationState, nonterminalEdge.symbol as Nonterminal
            )
        }
    }
}

