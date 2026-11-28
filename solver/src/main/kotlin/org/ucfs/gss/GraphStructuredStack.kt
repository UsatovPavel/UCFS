package org.ucfs.gss

import java.util.IdentityHashMap
import org.ucfs.descriptors.Descriptor
import org.ucfs.rsm.RsmState
import org.ucfs.sppf.node.RangeSppfNode

class GraphStructuredStack<InputNode> {
    internal var canonicalStart: ((RsmState, InputNode) -> InputNode)? = null
    private val canonicalEdges = IdentityHashMap<GssNode<InputNode>, HashSet<GssEdge<InputNode>>>()
    val nodes = HashMap<GssNode<InputNode>, GssNode<InputNode>>()

    fun getOrCreateNode(input: InputNode, rsm: RsmState): GssNode<InputNode> {
        val canonical = canonicalStart
        val start = if (canonical == null) input else canonical(rsm, input)
        val node = GssNode(rsm, start)
        return nodes.getOrPut(node, {node})
    }

    fun addEdge(
        gssNode: GssNode<InputNode>,
        rsmStateToReturn: RsmState,
        inputToContinue: InputNode,
        rsmStateToContinue: RsmState,
        matcherRange: RangeSppfNode<InputNode>
    ): GssResult<InputNode> {
        val addedNode = getOrCreateNode(inputToContinue, rsmStateToContinue)
        val edge = GssEdge(gssNode, rsmStateToReturn, matcherRange)


        // There is no need to check GSS edges duplication.
        // "Faster, Practical GLL Parsing", Ali Afroozeh and Anastasia Izmaylova
        // p.13: "There is at most one call to the create function with the same arguments.
        // Thus no check for duplicate GSS edges is needed."
        if (canonicalStart != null && !canonicalEdges.getOrPut(addedNode) {
                HashSet(addedNode.outgoingEdges)
            }.add(edge)) {
            // Its old pops were replayed once; all future pops visit the retained edge.
            // The caller still activates the child at its actual input position.
            return GssResult(addedNode, ArrayList()).also { it.replayRequired = false }
        }
        val popped = addedNode.addEdge(edge)
        return GssResult(addedNode, popped)
    }


    /**
     * return outgoing edges
     */
    fun pop(
        descriptor: Descriptor<InputNode>, range: RangeSppfNode<InputNode>
    ): ArrayList<GssEdge<InputNode>> {
        val gssNode = descriptor.gssNode
        gssNode.popped.add(range)
        return gssNode.outgoingEdges
    }

}

data class GssResult<InputNodeType>(
    val gssNode: GssNode<InputNodeType>, val popped: ArrayList<RangeSppfNode<InputNodeType>>
) {
    // Keep the public constructor/components while distinguishing a new empty
    // history from suppression of a previously registered canonical edge.
    internal var replayRequired: Boolean = true
}


