package org.ucfs.input

import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Term
import java.util.BitSet

/**
 * Integer graph with ordinary edges and compact op/cp self-loop masks keyed by call site.
 * [getEdges] and [removeEdge] operate on physical edges. Terminal lookup also reads the masks.
 * Set [allowNumericAliases] when the caller's grammar treats different spellings as one site.
 */
class CallLoopInputGraph(private val allowNumericAliases: Boolean = false) : InputGraph<Int, TerminalInputLabel>(),
    ITerminalIndexedInputGraph<Int, TerminalInputLabel>, IVirtualTerminalOrder<Int> {
    private data class CallSite(val open: Boolean, val site: Int)

    private val openMasks = HashMap<Int, BitSet>()
    private val closeMasks = HashMap<Int, BitSet>()
    private val nonCallSite = CallSite(false, 0)

    private fun masks(open: Boolean): HashMap<Int, BitSet> = if (open) openMasks else closeMasks

    private fun callSite(terminal: ITerminal): CallSite {
        val label = (terminal as? Term<*>)?.value as? String ?: return nonCallSite
        val open = when {
            label.startsWith("op--") -> true
            label.startsWith("cp--") -> false
            else -> return nonCallSite
        }
        val spelling = label.substring(4)
        val site = spelling.toIntOrNull() ?: return nonCallSite
        if (site < 0 || (!allowNumericAliases && spelling != site.toString())) return nonCallSite
        return CallSite(open, site)
    }

    override fun virtualTerminalOrder(terminal: ITerminal): Long {
        val call = callSite(terminal)
        if (call === nonCallSite) return Long.MAX_VALUE
        return (if (call.open) 0L else 1L shl 32) + call.site
    }

    fun addCallLoops(vertex: Int, open: Boolean, sites: BitSet) {
        if (sites.isEmpty) return
        addVertex(vertex)
        val indexedMasks = masks(open)
        val owned = (indexedMasks[vertex]?.clone() as? BitSet) ?: BitSet()
        owned.or(sites)
        indexedMasks[vertex] = owned
    }

    fun hasCallLoop(vertex: Int, open: Boolean, site: Int): Boolean = masks(open)[vertex]?.get(site) ?: false

    override fun hasVirtualLoop(vertex: Int, terminal: ITerminal): Boolean {
        val call = callSite(terminal)
        return call !== nonCallSite && hasCallLoop(vertex, call.open, call.site)
    }

    /** Returns a copy so callers cannot mutate a shared site mask. */
    fun callSites(vertex: Int, open: Boolean): BitSet =
        (masks(open)[vertex]?.clone() as? BitSet) ?: BitSet()

    override fun removeVertex(vertex: Int) {
        super.removeVertex(vertex)
        openMasks.remove(vertex)
        closeMasks.remove(vertex)
    }

    override fun isFinal(vertex: Int): Boolean =
        super.getEdges(vertex).isEmpty() && !openMasks.containsKey(vertex) && !closeMasks.containsKey(vertex)

    override fun preferIndexedLookup(from: Int): Boolean =
        openMasks.containsKey(from) || closeMasks.containsKey(from)

    override fun getEdgesMatching(from: Int, terminal: ITerminal): List<Edge<Int, TerminalInputLabel>> {
        val ordinary = super.getEdges(from).filter { it.label.terminal == terminal }
        val call = callSite(terminal)
        if (call === nonCallSite) return ordinary
        if (!hasCallLoop(from, call.open, call.site) || ordinary.any { it.targetVertex == from }) return ordinary
        return ordinary + Edge(TerminalInputLabel(terminal), from)
    }
}
