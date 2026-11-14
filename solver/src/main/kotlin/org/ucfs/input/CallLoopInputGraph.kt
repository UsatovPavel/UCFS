package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal
import java.util.BitSet

/** Integer graph with ordinary edges and compact op/cp self-loop masks keyed by call site. */
class CallLoopInputGraph : InputGraph<Int, TerminalInputLabel>(),
    ITerminalIndexedInputGraph<Int, TerminalInputLabel> {
    private data class CallSite(val open: Boolean, val site: Int)

    private val openMasks = HashMap<Int, BitSet>()
    private val closeMasks = HashMap<Int, BitSet>()
    private val pooledMasks = HashMap<BitSet, BitSet>()
    private val ordinaryByTerminal = HashMap<Int, MutableMap<ITerminal, MutableList<Edge<Int, TerminalInputLabel>>>>()
    private val nonCallSite = CallSite(false, 0)
    private val parsedSites = HashMap<ITerminal, CallSite>()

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
}
