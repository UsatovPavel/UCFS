package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal

/** Input graph whose terminal lookup can include virtual edges absent from its physical adjacency. */
interface ITerminalIndexedInputGraph<VertexType, LabelType : ILabel> : IInputGraph<VertexType, LabelType> {
    /** Use indexed traversal at vertices with symbolic edges; ordinary-only vertices may use the legacy scan. */
    fun preferIndexedLookup(from: VertexType): Boolean = true

    fun getEdgesMatching(from: VertexType, terminal: ITerminal): List<Edge<VertexType, LabelType>>
}

/** Relative order and membership of virtual self-loops in a graph's explicit expansion. */
interface IVirtualTerminalOrder<VertexType> {
    fun virtualTerminalOrder(terminal: ITerminal): Long

    fun hasVirtualLoop(vertex: VertexType, terminal: ITerminal): Boolean
}
