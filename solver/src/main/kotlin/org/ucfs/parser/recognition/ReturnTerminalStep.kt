package org.ucfs.parser.recognition

import org.ucfs.descriptors.Descriptor
import org.ucfs.gss.GssNode
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.parser.context.Context
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal

/** The common compact continuation, for both fresh pops and historical replay. */
internal fun <V, L : ILabel> resumeRecognitionReturn(
    context: Context<V, L>, caller: GssNode<V>, state: RsmState, position: V,
) {
    // This exact empty-prefix key is already in handled storage. Avoid both
    // descriptor allocation and the global lookup during old-end replay.
    if (context.recognitionCompletions?.wasAcceptedAt(caller, state, position) == true) return
    if (composeReturnTerminal(context, caller, state, position)) return
    if (!canResume(context, state, position)) return
    context.descriptors.add(Descriptor(position, caller, state, context.recognitionEmpty))
}

/**
 * Compose delivery to a pure terminal return slot with its next GLL step.
 * Compact recognition has an empty prefix, so only the successor descriptors
 * matter. Calls and accepting slots stay on the ordinary worklist.
 * Returns true for an eligible slot even when no input edge matches it.
 */
internal fun <V, L : ILabel> composeReturnTerminal(
    context: Context<V, L>, caller: GssNode<V>, state: RsmState, position: V,
): Boolean {
    if (!context.returnTerminalStep || state.isFinal ||
        state.nonterminalEdgesStorage.isNotEmpty() || state.terminalEdgesStorage.size != 1) return false
    val rsmEdge = state.terminalEdgesStorage.single()
    val terminal = rsmEdge.symbol as? ITerminal ?: return false
    val input = context.input
    @Suppress("UNCHECKED_CAST")
    val indexed = input as? ITerminalIndexedInputGraph<V, L>
    val useIndex = indexed != null && indexed.preferIndexedLookup(position)
    val edges = if (useIndex) indexed!!.getEdgesMatching(position, terminal) else {
        context.ordinaryTerminalIndex.getOrPut(position) {
            val byTerminal = HashMap<ITerminal, MutableList<org.ucfs.input.Edge<V, L>>>()
            for (edge in input.getEdges(position)) {
                val label = edge.label.terminal ?: continue
                byTerminal.getOrPut(label) { ArrayList() }.add(edge)
            }
            byTerminal
        }[terminal].orEmpty()
    }
    for (edge in edges) {
        if (useIndex) {
            require(edge.label.terminal == terminal) { "indexed graph returned an edge with the wrong terminal" }
        }
        context.descriptors.add(Descriptor(edge.targetVertex, caller,
            rsmEdge.destinationState, context.recognitionEmpty))
    }
    return true
}
