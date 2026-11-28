package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal

/** Input graph that can retrieve matching edges without enumerating all outgoing edges. */
interface ITerminalIndexedInputGraph<VertexType, LabelType : ILabel> : IInputGraph<VertexType, LabelType> {
    /** Use indexed traversal at vertices with symbolic edges; ordinary-only vertices may use the legacy scan. */
    fun preferIndexedLookup(from: VertexType): Boolean = true

    fun getEdgesMatching(from: VertexType, terminal: ITerminal): List<Edge<VertexType, LabelType>>
}
