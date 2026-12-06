package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal

/**
 * Input graph interface
 * @param VertexType - type of vertex in input graph
 * @param LabelType - type of label on edges in input graph
 */
interface IInputGraph<VertexType, LabelType : ILabel> {
    /**
     * @return collection of all starting vertices
     */
    fun getInputStartVertices(): MutableSet<VertexType>

    /**
     * Adds passed vertex both to collection of starting vertices and collection of all vertices
     * @param vertex - vertex to add
     */
    fun addStartVertex(vertex: VertexType)

    /**
     * Adds passed vertex to collection of all vertices, but not collection of starting vertices
     * @param vertex - vertex to add
     */
    fun addVertex(vertex: VertexType)


    /**
     * Returns all outgoing edges from given vertex
     * @param from - vertex to retrieve outgoing edges from
     * @return Collection of outgoing edges
     */
    fun getEdges(from: VertexType): MutableList<Edge<VertexType, LabelType>>

    /**
     * Adds edge to graph
     * @param from - tail of the edge
     * @param label - value to store on the edge
     * @param to - head of the edge
     */
    fun addEdge(from: VertexType, label: LabelType, to: VertexType)

    /**
     * Removes edge from graph
     * @param from - tail of the edge
     * @param label - value, stored on the edge
     * @param to - head of the edge
     */
    fun removeEdge(from: VertexType, label: LabelType, to: VertexType)

    /**
     * @param vertex - vertex to check
     * @return true if given vertex is starting, false otherwise
     */
    fun isStart(vertex: VertexType): Boolean

    /**
     * @param vertex - vertex to check
     * @return true if given vertex is final, false otherwise
     */
    fun isFinal(vertex: VertexType): Boolean

    fun removeVertex(vertex: VertexType)
}

/**
 * Optional certificate of a complete finite potential consumed-edge graph.
 * Self-loops may be omitted. Other edges may be overapproximated, never omitted.
 * Vertices and adjacency must remain static throughout preparation and the query.
 */
interface IFiniteTopologyInputGraph<V> {
    fun finiteTopology(): FiniteInputTopology<V>?
}

class FiniteInputTopology<V>(
    val vertices: Collection<V>,
    val forEachSuccessor: (V, (V) -> Unit) -> Unit,
)

/** Input graph that can retrieve matching edges without enumerating all outgoing edges. */
interface ITerminalIndexedInputGraph<VertexType, LabelType : ILabel> : IInputGraph<VertexType, LabelType> {
    /** Use indexed traversal at vertices with symbolic edges; ordinary-only vertices may use the legacy scan. */
    fun preferIndexedLookup(from: VertexType): Boolean = true

    fun getEdgesMatching(from: VertexType, terminal: ITerminal): List<Edge<VertexType, LabelType>>
}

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

data class Edge<VertexType, LabelType : ILabel>(
    val label: LabelType,
    val targetVertex: VertexType,
)

data class RecoveryEdge<VertexType>(
    val label: ITerminal?,
    val head: VertexType,
    val weight: Int,
)
