package org.ucfs.parser.boundary

import org.ucfs.descriptors.Descriptor
import org.ucfs.gss.GssNode
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.sppf.node.getEmptyRange

/**
 * Reachability for a wrapped one-box Dyck grammar with optional neutral labels.
 * Pass the physical graph without the boundary loops. Each start permits any sequence
 * of its opening labels, each requested sink any sequence of its closing labels.
 * Empty sets disable the corresponding loops. Interior edges are left intact.
 * Returns only endpoint pairs. Use ordinary GLL with explicit loops for witnesses.
 */
fun <V> boundaryPairs(
    root: RsmState,
    graph: InputGraph<V, TerminalInputLabel>,
    starts: Map<V, Set<ITerminal>>,
    ends: Map<V, Set<ITerminal>>
): Set<Pair<V, V>> {
    val dyck = DyckBoundary(root)
    require(starts.keys == graph.getInputStartVertices())
    require(graph.edges.values.none { edges -> edges.any { it.targetVertex in starts } }) {
        "A start port cannot be revisited"
    }
    require(ends.keys.all { graph.getEdges(it).isEmpty() }) { "End ports must be sinks" }
    starts.values.forEach(dyck::checkPrefix)
    ends.values.forEach(dyck::checkSuffix)

    val parser = Gll.gll(root, graph)
    val queue = parser.ctx.descriptors
    val completed = HashSet<Pair<GssNode<V>, V>>()
    val results = HashSet<Pair<V, V>>()
    parser.initDescriptors(graph)
    while (true) {
        val d = queue.nextToHandle() ?: break
        val at = d.inputPosition
        val call = d.gssNode
        val suffix = ends[at]
        if (suffix == null && !(call.rsm === root && d.rsmState.isFinal)) {
            parser.handleDescriptor(d)
            continue
        }
        queue.addToHandled(d)
        if (suffix != null && !dyck.canFinish(d.rsmState, suffix)) continue
        if (!completed.add(call to at)) continue
        if (call.rsm !== root) {
            // Complete one frame. GSS pop also records the end for future callers.
            parser.handleTerminalRsmState(d)
        } else if (suffix != null) {
            results.add(call.inputPosition to at)
        } else {
            // After a complete D only, consume a close supplied by the initial port:
            // D (close D)*. Keep the original root so different starts never mix.
            val allowed = starts.getValue(call.inputPosition)
            for (edge in graph.getEdges(at)) {
                if (dyck.canSupply(edge.label.terminal, allowed)) {
                    queue.add(Descriptor(edge.targetVertex, call, root, getEmptyRange()))
                }
            }
        }
    }
    return results
}
