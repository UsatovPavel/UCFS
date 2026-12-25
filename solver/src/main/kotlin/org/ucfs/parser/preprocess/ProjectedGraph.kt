package org.ucfs.parser.preprocess

/**
 * Original-ID topology over a finite label abstraction. Symbols may merge exact labels, but
 * matching pairs must be abstracted consistently. Loop masks describe possible identity self-loops.
 * No type product or transfer payload is materialized; the provider retains original transfers.
 */
class ProjectedGraph(
    val vertexCount: Int,
    from: IntArray,
    to: IntArray,
    symbols: IntArray,
    loopSymbols: LongArray? = null,
) {
    init {
        require(vertexCount >= 0)
        require(from.size == to.size && from.size == symbols.size)
        require(from.all { it in 0 until vertexCount } && to.all { it in 0 until vertexCount })
        require(symbols.all { it >= 0 })
        require(loopSymbols == null || loopSymbols.size == vertexCount && loopSymbols.all { it >= 0 })
    }
    private val sources = from.copyOf()
    private val targets = to.copyOf()
    private val labels = symbols.copyOf()
    private val loops = loopSymbols?.copyOf() ?: LongArray(vertexCount)
    val edgeCount: Int get() = sources.size
    fun from(edge: Int): Int = sources[edge]
    fun to(edge: Int): Int = targets[edge]
    fun symbol(edge: Int): Int = labels[edge]
    fun loopSymbols(vertex: Int): Long = loops[vertex]
}
