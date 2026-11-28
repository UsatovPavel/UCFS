package org.ucfs.input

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
