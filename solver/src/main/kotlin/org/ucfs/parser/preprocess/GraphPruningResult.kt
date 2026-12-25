package org.ucfs.parser.preprocess

/** Immutable deletion plan. Original vertex/edge IDs and all retained payloads remain unchanged. */
class GraphPruningResult internal constructor(
    private val edges: BooleanArray,
    private val loops: LongArray,
    private val states: LongArray,
    val stats: GraphPruningStats,
) {
    fun keepsEdge(edge: Int): Boolean = edges[edge]
    fun keptLoopSymbols(vertex: Int): Long = loops[vertex]
    fun configurations(vertex: Int): Long = states[vertex]
}
