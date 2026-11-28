package org.ucfs.input

import org.ucfs.relation.FiniteRelation
import org.ucfs.rsm.symbol.ITerminal

/** Optional exact union lookup for recognition; ordinary inputs retain individual matching. */
interface FiniteDomainTerminalSetInput<V> : FiniteDomainInput<V> {
    /** A fresh empty requested set, owned by its consumer for one parse. */
    fun newTerminalSetMatcher(): FiniteDomainTerminalSetMatcher<V>
}

/**
 * Exact union lookup over one mutable requested-label set and a fixed input.
 * Union of callback relations per target equals the union of the exact individual label lookups.
 * Every declared callback endpoint must remain represented, even when its union is EMPTY.
 * Repeated callbacks are allowed; terminal equality is ITerminal.equals, not toString.
 *
 * Exact, candidate and set enumeration may share a single non-reentrant cursor. Finish set
 * enumeration before starting another input query or mutating the requested set. Consumers
 * must not infer SPPF/provenance or a JVM memory bound from this recognition-only interface.
 */
interface FiniteDomainTerminalSetMatcher<V> {
    /** Requested-set membership, including labels having no matching input edges. */
    fun contains(terminal: ITerminal): Boolean
    /**
     * Nonnegative incremental admission units for this absent label, without mutating the set.
     * A packed provider may charge zero for a free bit in an existing block. Ordinary providers
     * charge one unit per membership. Units bound this provider's declared storage, not JVM bytes.
     */
    fun additionalStorageUnits(terminal: ITerminal): Long = 1
    /**
     * Add one label, or return false without mutation if already present or admission is declined.
     * A consumer can distinguish a decline by calling contains first. Exceptions are not declines.
     */
    fun add(terminal: ITerminal): Boolean
    fun forEachMatching(vertex: V, visit: (V, FiniteRelation) -> Unit)
}
