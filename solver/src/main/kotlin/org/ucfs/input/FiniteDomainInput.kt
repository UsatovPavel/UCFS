package org.ucfs.input

import org.ucfs.relation.FiniteRelation
import org.ucfs.rsm.symbol.ITerminal
import java.util.BitSet

/**
 * A finite graph whose original vertices carry finite domains. A matching edge transfers a
 * correlated pair of domain elements. The graph and its domains stay fixed during one parse;
 * a subsequent parse can observe changed input. Implementations need not create product vertices.
 */
interface FiniteDomainInput<V> {
    fun domain(vertex: V): BitSet

    /** Each transfer must be a subset of domain(vertex) x domain(target). */
    fun forEachMatching(vertex: V, terminal: ITerminal, visit: (V, FiniteRelation) -> Unit)
}
