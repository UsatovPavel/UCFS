package org.ucfs.parser.recognition

import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.parser.context.Context
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal

/** Only reject a continuation which cannot accept or make even its next step. */
internal fun <V, L : ILabel> canResume(
    context: Context<V, L>, state: RsmState, position: V,
): Boolean {
    if (!context.returnLookahead || state.isFinal || state.nonterminalEdgesStorage.isNotEmpty()) return true
    val input = context.input
    @Suppress("UNCHECKED_CAST")
    val indexed = input as? ITerminalIndexedInputGraph<V, L>
    if (indexed != null && indexed.preferIndexedLookup(position)) {
        return state.terminalEdgesStorage.any {
            indexed.getEdgesMatching(position, it.symbol as ITerminal).isNotEmpty()
        }
    }
    return input.getEdges(position).any { edge ->
        state.terminalEdgesStorage.any { it.symbol == edge.label.terminal }
    }
}
