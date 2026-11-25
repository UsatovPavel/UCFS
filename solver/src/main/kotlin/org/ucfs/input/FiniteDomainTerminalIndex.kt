package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal

/** Optional candidate-label index for a finite input; exact transfers still use forEachMatching. */
interface FiniteDomainTerminalIndex<V> : FiniteDomainInput<V> {
    /** The provider can keep direct lookup when enumeration would visit more labels. */
    fun preferTerminalEnumeration(vertex: V, terminalCount: Int): Boolean

    /**
     * Emit a candidate equal to every terminal for which forEachMatching would invoke its
     * callback, including EMPTY transfers. Extra or repeated candidates are allowed. Equality
     * means ITerminal.equals, not a textual rendering. Input and labels stay fixed during parse.
     *
     * The provider may share one non-reentrant cursor between these two enumeration methods.
     * Consumers must finish this enumeration before asking for exact matching transfers.
     */
    fun forEachTerminal(vertex: V, visit: (ITerminal) -> Unit)
}
