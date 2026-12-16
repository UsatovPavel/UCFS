package org.ucfs.parser.context

import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GraphStructuredStack
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.intersection.IndexedTerminalEdges
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Symbol
import java.util.IdentityHashMap
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.node.RangeSppfNode


/**
 * @param InputNodeType - type of vertex in input graph
 * @param LabelType - type of label on edges in input graph
 */
class Context<InputNodeType, LabelType : ILabel>(
    /**
     * Starting state of accepting Nonterminal in RSM
     */
    val fictiveStartState: RsmState,
    val fictiveFinalState: RsmState,
    val input: IInputGraph<InputNodeType, LabelType>


) {

    internal val indexedTerminalEdges =
        (input as? ITerminalIndexedInputGraph<InputNodeType, LabelType>)?.let { IndexedTerminalEdges(it) }

    private val terminalTransitions = IdentityHashMap<RsmState, Map<Symbol, RsmEdge>>()

    private val returnLookahead = IdentityHashMap<RsmState, MutableMap<InputNodeType, Boolean>>()

    internal fun beginParse() {
        indexedTerminalEdges?.clear()
        terminalTransitions.clear()
        returnLookahead.clear()
    }

    internal fun canContinue(state: RsmState, position: InputNodeType): Boolean {
        if (state.isFinal || state.nonterminalEdgesStorage.isNotEmpty()) return true
        if (state.terminalEdgesStorage.isEmpty()) return false
        return returnLookahead.getOrPut(state) { HashMap() }.getOrPut(position) {
            input.getEdges(position).any { matchTerminal(state, it.label.terminal) != null } ||
                indexedTerminalEdges?.hasMatch(position, state) == true
        }
    }

    internal fun matchTerminal(state: RsmState, terminal: ITerminal?): RsmEdge? {
        if (terminal == null) return null
        val transitions = terminalTransitions.getOrPut(state) {
            val index = HashMap<Symbol, RsmEdge>(state.terminalEdgesStorage.size * 2)
            for (edge in state.terminalEdgesStorage) index.putIfAbsent(edge.symbol, edge)
            index
        }
        return transitions[terminal]
    }

    /**
     * Collection of descriptors
     */
    val descriptors: DescriptorsStorage<InputNodeType> = DescriptorsStorage()

    /**
     * Derivation trees storage
     */
    val sppfStorage: SppfStorage<InputNodeType> = SppfStorage()

    val gss: GraphStructuredStack<InputNodeType> = GraphStructuredStack()



    var parseResults = HashSet<RangeSppfNode<InputNodeType>>()
}