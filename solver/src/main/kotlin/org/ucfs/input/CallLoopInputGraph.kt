package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal
import java.util.BitSet
import java.util.IdentityHashMap

/** Integer graph with ordinary edges and compact op/cp self-loop masks keyed by call site. */
class CallLoopInputGraph : InputGraph<Int, TerminalInputLabel>(),
    ITerminalSetInputGraph<Int, TerminalInputLabel> {
    override fun finiteTopology(): FiniteInputTopology<Int> {
        val ordinary = ordinaryTopology()
        val universe = LinkedHashSet(ordinary.vertices)
        // Public raw adjacency may have been edited before parsing. At masked
        // vertices, matching still reads the separately maintained index.
        // Certify both stores; extra edges only merge SCCs conservatively.
        for ((from, buckets) in ordinaryByTerminal) {
            universe.add(from)
            for (edges in buckets.values) for (edge in edges) universe.add(edge.targetVertex)
        }
        return FiniteInputTopology(universe) { from, visit ->
            ordinary.forEachSuccessor(from, visit)
            for (edges in ordinaryByTerminal[from].orEmpty().values) for (edge in edges) visit(edge.targetVertex)
        }
        // Other hidden edges in this final class are self-loops, irrelevant to SCC order.
    }
    private data class CallSite(val open: Boolean, val site: Int)

    private val openMasks = HashMap<Int, BitSet>()
    private val closeMasks = HashMap<Int, BitSet>()
    private val pooledMasks = HashMap<BitSet, BitSet>()
    private val ordinaryByTerminal = HashMap<Int, MutableMap<ITerminal, MutableList<Edge<Int, TerminalInputLabel>>>>()
    private val nonCallSite = CallSite(false, 0)
    private val parsedSites = HashMap<ITerminal, CallSite>()
    private class DenseSiteMasks(rawMasks: Collection<BitSet>) {
        val sites = HashMap<Int, Int>()
        val masks = IdentityHashMap<BitSet, BitSet>()
        init {
            for (raw in rawMasks) {
                val dense = BitSet()
                var site = raw.nextSetBit(0)
                while (site >= 0) {
                    dense.set(sites.getOrPut(site) { sites.size })
                    if (site == Int.MAX_VALUE) break
                    site = raw.nextSetBit(site + 1)
                }
                masks[raw] = dense
            }
        }
    }
    private var denseSiteMasks: DenseSiteMasks? = null

    private fun masks(open: Boolean): HashMap<Int, BitSet> = if (open) openMasks else closeMasks

    private fun callSite(terminal: ITerminal): CallSite = parsedSites.getOrPut(terminal) {
        val label = terminal.toString()
        val open = when {
            label.startsWith("op--") -> true
            label.startsWith("cp--") -> false
            else -> return@getOrPut nonCallSite
        }
        val site = label.substring(4).toIntOrNull() ?: return@getOrPut nonCallSite
        CallSite(open, site)
    }

    fun addCallLoops(vertex: Int, open: Boolean, sites: BitSet) {
        if (sites.isEmpty) return
        addVertex(vertex)
        val indexedMasks = masks(open)
        val owned = (indexedMasks[vertex]?.clone() as? BitSet) ?: BitSet()
        owned.or(sites)
        indexedMasks[vertex] = pooledMasks.getOrPut(owned) { owned }
        denseSiteMasks = null
    }

    fun hasCallLoop(vertex: Int, open: Boolean, site: Int): Boolean = masks(open)[vertex]?.get(site) ?: false

    /** Returns a copy so callers cannot mutate a shared site mask. */
    fun callSites(vertex: Int, open: Boolean): BitSet =
        (masks(open)[vertex]?.clone() as? BitSet) ?: BitSet()

    override fun addEdge(from: Int, label: TerminalInputLabel, to: Int) {
        super.addEdge(from, label, to)
        ordinaryByTerminal.getOrPut(from) { HashMap() }
            .getOrPut(label.terminal) { ArrayList() }
            .add(Edge(label, to))
    }

    override fun removeEdge(from: Int, label: TerminalInputLabel, to: Int) {
        super.removeEdge(from, label, to)
        ordinaryByTerminal[from]?.get(label.terminal)?.remove(Edge(label, to))
    }

    override fun removeVertex(vertex: Int) {
        super.removeVertex(vertex)
        ordinaryByTerminal.remove(vertex)
        openMasks.remove(vertex)
        closeMasks.remove(vertex)
        denseSiteMasks = null
    }

    override fun isFinal(vertex: Int): Boolean =
        super.getEdges(vertex).isEmpty() && !openMasks.containsKey(vertex) && !closeMasks.containsKey(vertex)

    override fun preferIndexedLookup(from: Int): Boolean =
        openMasks.containsKey(from) || closeMasks.containsKey(from)

    override fun getEdgesMatching(from: Int, terminal: ITerminal): List<Edge<Int, TerminalInputLabel>> {
        val ordinary = ordinaryByTerminal[from]?.get(terminal).orEmpty()
        val call = callSite(terminal)
        if (call === nonCallSite) return ordinary
        if (!hasCallLoop(from, call.open, call.site) || ordinary.any { it.targetVertex == from }) return ordinary
        return ordinary + Edge(TerminalInputLabel(terminal), from)
    }

    override fun newTerminalSetMatcher(): TerminalSetMatcher<Int> {
        val dense = denseSiteMasks ?: DenseSiteMasks(pooledMasks.values).also { denseSiteMasks = it }
        return object : TerminalSetMatcher<Int> {
            private val terminals = HashSet<ITerminal>()
            private val open = BitSet()
            private val close = BitSet()
            private val negativeOpen = ArrayList<Int>()
            private val negativeClose = ArrayList<Int>()

            override fun add(terminal: ITerminal): Boolean {
                if (!terminals.add(terminal)) return false
                val call = callSite(terminal)
                if (call !== nonCallSite) {
                    if (call.site < 0) {
                        (if (call.open) negativeOpen else negativeClose).add(call.site)
                    } else {
                        val code = dense.sites[call.site]
                        if (code != null) (if (call.open) open else close).set(code)
                    }
                }
                return true
            }

            override fun targets(from: Int): Set<Int> {
                val rawOpen = openMasks[from]
                val rawClose = closeMasks[from]
                // Keep the direction-specific error of the existing single-terminal lookup.
                if (rawOpen != null) negativeOpen.forEach { rawOpen.get(it) }
                if (rawClose != null) negativeClose.forEach { rawClose.get(it) }
                val result = HashSet<Int>()
                if (rawOpen != null || rawClose != null) {
                    // At indexed vertices, preserve the same ordinary buckets as point lookup.
                    for ((terminal, edges) in ordinaryByTerminal[from].orEmpty()) {
                        if (terminal in terminals) for (edge in edges) {
                            require(edge.label.terminal == terminal) { "indexed graph returned an edge with the wrong terminal" }
                            result.add(edge.targetVertex)
                        }
                    }
                } else {
                    for (edge in getEdges(from)) {
                        if (edge.label.terminal in terminals) result.add(edge.targetVertex)
                    }
                }
                if (rawOpen != null && open.intersects(checkNotNull(dense.masks[rawOpen]) {
                        "input masks changed while a terminal set was in use"
                    })) result.add(from)
                if (rawClose != null && close.intersects(checkNotNull(dense.masks[rawClose]) {
                        "input masks changed while a terminal set was in use"
                    })) result.add(from)
                return result
            }
        }
    }
}
