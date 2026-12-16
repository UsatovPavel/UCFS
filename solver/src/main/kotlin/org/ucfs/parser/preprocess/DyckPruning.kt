package org.ucfs.parser.preprocess

import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.rsm.symbol.ITerminal

/**
 * Filter an input before running GLL for the given targets. Supply the Dyck grammar's
 * opening -> closing terminal pairs. All other terminals are treated as neutral.
 * The caller must ensure every valid path projects to a balanced word in this alphabet.
 * Use separate filters for different grammars. Only answers at [targets] are guaranteed.
 * Include all edges, including any boundary loops, before pruning. For virtual loops
 * use [RegularGraphPruner] with the corresponding [ProjectedGraph] masks instead.
 *
 * The DFA rejects a leading close, a trailing open and adjacent mismatches after neutral
 * symbols are ignored. Sharing a bucket can only retain extra edges. GLL still checks
 * the complete grammar on the original labels. The source graph is never modified.
 */
@JvmOverloads
fun <V> InputGraph<V, TerminalInputLabel>.pruneDyck(
    targets: Set<V>,
    pairs: Map<out ITerminal, ITerminal>,
    buckets: Int = 8
): InputGraph<V, TerminalInputLabel> {
    require(buckets in 1..31)
    val symbols = HashMap<ITerminal, Int>()
    pairs.entries.forEachIndexed { i, (open, close) ->
        val group = 1 + i % buckets
        require(symbols.put(open, group) == null && symbols.put(close, group + buckets) == null) {
            "Each terminal must belong to exactly one pair"
        }
    }

    // InputGraph.addEdge does not register its endpoints in vertices.
    val ids = HashMap<V, Int>()
    fun id(v: V) = ids.getOrPut(v) { ids.size }
    val sources = startVertices.mapTo(HashSet(), ::id)
    val sinks = targets.mapTo(HashSet(), ::id)
    var count = 0
    for ((v, row) in edges) {
        id(v)
        for (edge in row) {
            id(edge.targetVertex)
            if (v != edge.targetVertex) count++
        }
    }

    // A single mask bit represents every self-loop of that class during pruning.
    // Restore every original edge of a surviving class, including parallel edges.
    val from = IntArray(count)
    val to = IntArray(count)
    val labels = IntArray(count)
    val loops = LongArray(ids.size)
    var index = 0
    for ((v, row) in edges) {
        val u = ids.getValue(v)
        for (edge in row) {
            val symbol = symbols[edge.label.terminal] ?: 0
            if (v == edge.targetVertex) {
                loops[u] = loops[u] or (1L shl symbol)
            } else {
                from[index] = u
                to[index] = ids.getValue(edge.targetVertex)
                labels[index++] = symbol
            }
        }
    }
    val plan = RegularGraphPruner.prune(
        ProjectedGraph(ids.size, from, to, labels, loops), adjacentDyck(buckets), sources, sinks
    )
    val result = InputGraph<V, TerminalInputLabel>()
    result.name = name
    result.vertices.addAll(vertices)
    startVertices.forEach(result::addStartVertex)
    index = 0
    for ((v, row) in edges) {
        val mask = plan.keptLoopSymbols(ids.getValue(v))
        for (edge in row) {
            val keep = if (v == edge.targetVertex) {
                val symbol = symbols[edge.label.terminal] ?: 0
                mask and (1L shl symbol) != 0L
            } else plan.keepsEdge(index++)
            if (keep) result.edges.getOrPut(v) { ArrayList() }.add(edge)
        }
    }
    return result
}

private fun adjacentDyck(buckets: Int): FiniteAutomaton {
    // 0 = no brackets yet, 1..buckets = latest open, closed = latest close.
    val closed = buckets + 1
    val table = Array(buckets + 2) { state ->
        IntArray(2 * buckets + 1) { symbol ->
            when {
                symbol == 0 -> state
                symbol <= buckets -> symbol
                state == 0 -> -1
                state == closed || state == symbol - buckets -> closed
                else -> -1
            }
        }
    }
    return FiniteAutomaton(buckets + 2, 2 * buckets + 1, 0, 1L or (1L shl closed), table)
}
