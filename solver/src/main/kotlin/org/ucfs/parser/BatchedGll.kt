package org.ucfs.parser

import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalIndexedInputGraph
import org.ucfs.input.ITerminalSetInputGraph
import org.ucfs.parser.component.PrefixSccMemo
import org.ucfs.rsm.RsmState
import org.ucfs.sppf.node.RangeSppfNode

/**
 * Evaluates source groups sequentially using the ordinary GLL algorithm.
 *
 * Every group can traverse the entire input graph; only the activated sources
 * differ. The input graph, its source universe and the grammar must stay fixed
 * throughout this call. Edge labels must not change with the activated group.
 *
 * [consume] runs after each group reaches its fixed point. It should extract
 * pairs or required provenance, or write them to external storage, without
 * retaining the roots. Otherwise it retains forests from previous groups and
 * defeats the memory saving. A group's context is not reused by later groups.
 *
 * This bounds the number of simultaneously active sources, not the memory of
 * one source or of the consumer's accumulated output. Shared work may be
 * repeated across groups. Exceptions propagate without starting later groups.
 */
object BatchedGll {
    fun <V, L : ILabel> forEachBatch(
        startState: RsmState,
        input: IInputGraph<V, L>,
        batchSize: Int,
        reachabilityOnly: Boolean = false,
        consume: (Set<RangeSppfNode<V>>) -> Unit,
    ) {
        require(batchSize > 0) { "batchSize must be positive" }
        forEachBatch(startState, input, input.getInputStartVertices(), batchSize, reachabilityOnly, consume)
    }

    /** Select a query source universe without copying the graph or changing its stored start vertices. */
    fun <V, L : ILabel> forEachBatch(
        startState: RsmState,
        input: IInputGraph<V, L>,
        sources: Set<V>,
        batchSize: Int,
        reachabilityOnly: Boolean = false,
        consume: (Set<RangeSppfNode<V>>) -> Unit,
    ) {
        require(batchSize > 0) { "batchSize must be positive" }
        val progress = java.lang.Boolean.getBoolean("ucfs.gll.progress")
        if (progress) System.err.println("#UCFS-GLL-source-count: ${sources.size}; batch-size: $batchSize")
        val memo = if (sources.isNotEmpty() && reachabilityOnly &&
            java.lang.Boolean.getBoolean("ucfs.reach.compact") &&
            java.lang.Boolean.getBoolean("ucfs.gll.prefix-scc")) {
            PrefixSccMemo.prepareFromInput(startState, input, progress)
        } else null
        var batchIndex = 0
        val sourceIterator = sources.iterator()
        while (sourceIterator.hasNext()) {
            val batch = LinkedHashSet<V>()
            while (batch.size < batchSize && sourceIterator.hasNext()) {
                batch.add(sourceIterator.next())
            }
            batchIndex++
            if (progress) System.err.println("#UCFS-GLL-batch-begin: $batchIndex; active-sources: ${batch.size}")
            runBatch(startState, input, batch, reachabilityOnly, memo, consume)
            if (progress) System.err.println("#UCFS-GLL-batch-end: $batchIndex")
        }
    }

    // Keep the parser and roots in a per-group stack frame. The outer loop
    // carries no reference to the completed context into the next parse.
    private fun <V, L : ILabel> runBatch(
        startState: RsmState,
        input: IInputGraph<V, L>,
        sources: MutableSet<V>,
        reachabilityOnly: Boolean,
        memo: PrefixSccMemo<V>?,
        consume: (Set<RangeSppfNode<V>>) -> Unit,
    ) {
        @Suppress("UNCHECKED_CAST")
        val indexed = input as? ITerminalIndexedInputGraph<V, L>
        @Suppress("UNCHECKED_CAST")
        val setIndexed = input as? ITerminalSetInputGraph<V, L>
        // Virtual edges may exist only through the terminal-indexed interface.
        // An activation view must preserve that capability, not fall back to
        // enumerating only the ordinary edges exposed by getEdges().
        val view: IInputGraph<V, L> = if (setIndexed != null) {
            object : ITerminalSetInputGraph<V, L> by setIndexed {
                override fun getInputStartVertices(): MutableSet<V> = sources
                override fun isStart(vertex: V): Boolean = vertex in sources
            }
        } else if (indexed != null) {
            object : ITerminalIndexedInputGraph<V, L> by indexed {
                override fun getInputStartVertices(): MutableSet<V> = sources
                override fun isStart(vertex: V): Boolean = vertex in sources
            }
        } else {
            object : IInputGraph<V, L> by input {
                override fun getInputStartVertices(): MutableSet<V> = sources
                override fun isStart(vertex: V): Boolean = vertex in sources
            }
        }
        val roots = Gll.gllForBatch(startState, view, reachabilityOnly, memo).parse()
        consume(roots)
    }
}
