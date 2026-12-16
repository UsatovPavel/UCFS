package org.ucfs.parser.preprocess

/**
 * Forward/backward regular-language contributing-edge filter (MoYe-style). The caller proves
 * its desired language is contained in the DFA language; this routine does not solve a CFL.
 * All paths accepted by the DFA between the supplied endpoint sets survive. Separate languages
 * with independent witnesses require separate plans, or the union of their retained edges.
 */
object RegularGraphPruner {
    @JvmStatic
    fun prune(graph: ProjectedGraph, automaton: FiniteAutomaton,
              sources: Set<Int>, targets: Set<Int>): GraphPruningResult {
        val started = System.nanoTime()
        val n = graph.vertexCount
        require(sources.all { it in 0 until n } && targets.all { it in 0 until n })
        val symbolMask = if (automaton.symbolCount == 63) Long.MAX_VALUE else (1L shl automaton.symbolCount) - 1
        for (edge in 0 until graph.edgeCount) require(graph.symbol(edge) < automaton.symbolCount)
        var inputLoops = 0L
        for (v in 0 until n) {
            require(graph.loopSymbols(v) and symbolMask.inv() == 0L)
            inputLoops += java.lang.Long.bitCount(graph.loopSymbols(v))
        }
        val outgoing = adjacency(graph, false)
        val incoming = adjacency(graph, true)
        val forward = Worklist(n)
        for (v in sources) forward.add(v, 1L shl automaton.initialState)
        forward.drain { v, delta ->
            bits(delta) { state ->
                for (index in outgoing.first[v] until outgoing.first[v + 1]) {
                    val edge = outgoing.second[index]
                    val next = automaton.next(state, graph.symbol(edge))
                    if (next >= 0) forward.add(graph.to(edge), 1L shl next)
                }
                bits(graph.loopSymbols(v)) { symbol ->
                    val next = automaton.next(state, symbol)
                    if (next >= 0) forward.add(v, 1L shl next)
                }
            }
        }
        val backward = Worklist(n)
        for (v in targets) backward.add(v, automaton.acceptingStates and forward.seen[v])
        backward.drain { v, delta ->
            bits(delta) { state ->
                for (index in incoming.first[v] until incoming.first[v + 1]) {
                    val edge = incoming.second[index]
                    val from = graph.from(edge)
                    backward.add(from, automaton.predecessors(state, graph.symbol(edge)) and forward.seen[from])
                }
                bits(graph.loopSymbols(v)) { symbol ->
                    backward.add(v, automaton.predecessors(state, symbol) and forward.seen[v])
                }
            }
        }
        fun contributes(from: Int, to: Int, symbol: Int): Boolean {
            var candidates = backward.seen[from]
            while (candidates != 0L) {
                val state = java.lang.Long.numberOfTrailingZeros(candidates)
                val next = automaton.next(state, symbol)
                if (next >= 0 && backward.seen[to] and (1L shl next) != 0L) return true
                candidates = candidates and (candidates - 1)
            }
            return false
        }
        var keptEdges = 0
        val edges = BooleanArray(graph.edgeCount) { edge ->
            contributes(graph.from(edge), graph.to(edge), graph.symbol(edge)).also { if (it) keptEdges++ }
        }
        var keptLoops = 0L
        val loops = LongArray(n) { v ->
            var result = 0L
            bits(graph.loopSymbols(v)) { symbol ->
                if (contributes(v, v, symbol)) { result = result or (1L shl symbol); keptLoops++ }
            }
            result
        }
        return GraphPruningResult(edges, loops, backward.seen, GraphPruningStats(n, graph.edgeCount,
            backward.seen.count { it != 0L }, keptEdges, inputLoops, keptLoops,
            forward.processed, backward.processed, System.nanoTime() - started))
    }

    private fun adjacency(graph: ProjectedGraph, reverse: Boolean): Pair<IntArray, IntArray> {
        val offsets = IntArray(graph.vertexCount + 1)
        for (edge in 0 until graph.edgeCount) offsets[(if (reverse) graph.to(edge) else graph.from(edge)) + 1]++
        for (v in 0 until graph.vertexCount) offsets[v + 1] += offsets[v]
        val next = offsets.copyOf()
        val edges = IntArray(graph.edgeCount)
        for (edge in 0 until graph.edgeCount) {
            val vertex = if (reverse) graph.to(edge) else graph.from(edge)
            edges[next[vertex]++] = edge
        }
        return offsets to edges
    }

    private inline fun bits(mask: Long, visit: (Int) -> Unit) {
        var remaining = mask
        while (remaining != 0L) {
            visit(java.lang.Long.numberOfTrailingZeros(remaining))
            remaining = remaining and (remaining - 1)
        }
    }

    private class Worklist(n: Int) {
        val seen = LongArray(n)
        private val pending = LongArray(n)
        private val queued = BooleanArray(n)
        private val queue = IntArray(maxOf(1, n))
        private var head = 0
        private var tail = 0
        private var size = 0
        var processed = 0L
            private set

        fun add(vertex: Int, states: Long) {
            val fresh = states and seen[vertex].inv()
            if (fresh == 0L) return
            seen[vertex] = seen[vertex] or fresh
            pending[vertex] = pending[vertex] or fresh
            if (!queued[vertex]) {
                check(size < queue.size)
                queued[vertex] = true
                queue[tail] = vertex
                tail = (tail + 1) % queue.size
                size++
            }
        }
        fun drain(visit: (Int, Long) -> Unit) {
            while (size > 0) {
                val v = queue[head]
                head = (head + 1) % queue.size
                size--
                queued[v] = false
                val delta = pending[v]
                pending[v] = 0
                processed += java.lang.Long.bitCount(delta)
                visit(v, delta)
            }
        }
    }
}
