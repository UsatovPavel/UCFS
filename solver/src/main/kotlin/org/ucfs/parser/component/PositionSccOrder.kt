package org.ucfs.parser.component

import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.IFiniteTopologyInputGraph

/** Full consumed-edge SCC order; unlike prefix memoization it includes every label. */
internal class PositionSccOrder<V> private constructor(
    private val indices: Map<V, Int>,
    private val components: IntArray,
    val componentCount: Int,
    val largestComponent: Int,
) {
    fun componentOf(vertex: V): Int = components[indices.getValue(vertex)]
    internal fun ordinalDictionary(): Map<V, Int> = indices

    companion object {
        fun <V, L : ILabel> prepare(
            input: IInputGraph<V, L>, sources: Set<V> = input.getInputStartVertices(),
        ): PositionSccOrder<V>? {
            @Suppress("UNCHECKED_CAST")
            val topology = (input as? IFiniteTopologyInputGraph<V>)?.finiteTopology() ?: return null
            val vertices = LinkedHashSet(topology.vertices).apply { addAll(sources) }.toList()
            val n = vertices.size
            val indices = HashMap<V, Int>(n)
            vertices.forEachIndexed { i, v -> indices[v] = i }
            val offsets = IntArray(n + 1)
            val reverseOffsets = IntArray(n + 1)
            var edges = 0L
            for ((from, vertex) in vertices.withIndex()) topology.forEachSuccessor(vertex) { target ->
                val to = indices.getValue(target)
                if (from != to) {
                    require(++edges <= Int.MAX_VALUE) { "position topology edge capacity exceeded" }
                    offsets[from + 1]++; reverseOffsets[to + 1]++
                }
            }
            for (i in 1..n) { offsets[i] += offsets[i - 1]; reverseOffsets[i] += reverseOffsets[i - 1] }
            val targets = IntArray(edges.toInt()); val predecessors = IntArray(edges.toInt())
            val cursor = offsets.copyOf(); val reverseCursor = reverseOffsets.copyOf()
            for ((from, vertex) in vertices.withIndex()) topology.forEachSuccessor(vertex) { target ->
                val to = indices.getValue(target)
                if (from != to) {
                    targets[cursor[from]++] = to
                    predecessors[reverseCursor[to]++] = from
                }
            }
            for (i in 0 until n) check(cursor[i] == offsets[i + 1] && reverseCursor[i] == reverseOffsets[i + 1]) {
                "input changed during position SCC preparation"
            }
            val seen = BooleanArray(n); val stack = IntArray(n); val order = IntArray(n)
            offsets.copyInto(cursor)
            var count = 0
            for (root in 0 until n) {
                if (seen[root]) continue
                var top = 0; stack[top++] = root; seen[root] = true
                while (top > 0) {
                    val from = stack[top - 1]
                    val edge = cursor[from]
                    if (edge == offsets[from + 1]) { top--; order[count++] = from }
                    else {
                        cursor[from]++
                        val to = targets[edge]
                        if (!seen[to]) { seen[to] = true; stack[top++] = to }
                    }
                }
            }
            val components = IntArray(n) { -1 }
            var componentCount = 0; var largest = 0
            for (i in n - 1 downTo 0) {
                val root = order[i]
                if (components[root] >= 0) continue
                var top = 0; var size = 0
                stack[top++] = root; components[root] = componentCount
                while (top > 0) {
                    val to = stack[--top]; size++
                    for (edge in reverseOffsets[to] until reverseOffsets[to + 1]) {
                        val from = predecessors[edge]
                        if (components[from] < 0) { components[from] = componentCount; stack[top++] = from }
                    }
                }
                componentCount++; largest = maxOf(largest, size)
            }
            return PositionSccOrder(indices, components, componentCount, largest)
        }
    }
}
