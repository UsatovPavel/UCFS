package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal

/** Mutable query set over a graph which stays fixed throughout its use. */
interface TerminalSetMatcher<V> {
    /** True only when a new terminal value was registered. */
    fun add(terminal: ITerminal): Boolean
    /** The exact union of targets of all registered terminals. */
    fun targets(from: V): Set<V>
}

/** Optional set lookup; existing indexed inputs need not implement it. */
interface ITerminalSetInputGraph<V, L : ILabel> : ITerminalIndexedInputGraph<V, L> {
    fun newTerminalSetMatcher(): TerminalSetMatcher<V>
}

/** Exact fallback preserving the existing indexed/ordinary lookup choice. */
internal class DefaultTerminalSetMatcher<V, L : ILabel>(private val input: IInputGraph<V, L>) :
    TerminalSetMatcher<V> {
    private val terminals = HashSet<ITerminal>()
    override fun add(terminal: ITerminal): Boolean = terminals.add(terminal)
    override fun targets(from: V): Set<V> {
        val result = HashSet<V>()
        @Suppress("UNCHECKED_CAST")
        val indexed = input as? ITerminalIndexedInputGraph<V, L>
        if (indexed != null && indexed.preferIndexedLookup(from)) {
            for (terminal in terminals) for (edge in indexed.getEdgesMatching(from, terminal)) {
                require(edge.label.terminal == terminal) { "indexed graph returned an edge with the wrong terminal" }
                result.add(edge.targetVertex)
            }
        } else {
            for (edge in input.getEdges(from)) {
                val terminal = edge.label.terminal ?: continue
                if (terminal in terminals) result.add(edge.targetVertex)
            }
        }
        return result
    }
}
