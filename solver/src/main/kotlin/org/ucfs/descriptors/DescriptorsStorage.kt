package org.ucfs.descriptors

import org.ucfs.sppf.node.EmptyType
import org.ucfs.sppf.node.LeafSppfNode
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import java.util.IdentityHashMap
import java.util.LinkedList

/**
 * Collection of default descriptors
 * @param VertexType - type of vertex in input graph
 */
open class DescriptorsStorage<VertexType> {
    /**
     * First handled descriptor for each value key.
     */
    private val handledDescriptors = HashMap<Descriptor<VertexType>, Descriptor<VertexType>>()

    // A final position still needs its forest prefix. Empty and epsilon prefixes
    // can both be present at the same end. Keep additional keys in handledDescriptors.
    private class Ends<V> {
        val prefixes = HashMap<V, RangeSppfNode<V>>()
    }

    private val finals = IdentityHashMap<GssNode<VertexType>, IdentityHashMap<RsmState, Ends<VertexType>>>()

    private fun isSink(state: RsmState) =
        state.isFinal && state.terminalEdgesStorage.isEmpty() && state.nonterminalEdgesStorage.isEmpty()

    private fun groupedPrefix(d: Descriptor<VertexType>): RangeSppfNode<VertexType>? {
        if (!isSink(d.rsmState)) return null
        return finals[d.gssNode]?.get(d.rsmState)?.prefixes?.get(d.inputPosition)
    }

    private val descriptorsToHandle = LinkedList<Descriptor<VertexType>>()

    private fun isEmptyPrefix(prefix: RangeSppfNode<VertexType>) =
        prefix is LeafSppfNode && prefix.type is EmptyType

    private fun isEmpty() = descriptorsToHandle.isEmpty()


    fun addToHandled(descriptor: Descriptor<VertexType>) {
        if (isSink(descriptor.rsmState)) {
            val row = finals.getOrPut(descriptor.gssNode) { IdentityHashMap() }
                .getOrPut(descriptor.rsmState) { Ends() }
            val first = row.prefixes.putIfAbsent(descriptor.inputPosition, descriptor.sppfNode)
            if (first == null || first == descriptor.sppfNode) return
        }
        handledDescriptors.putIfAbsent(descriptor, descriptor)
    }

    fun add(descriptor: Descriptor<VertexType>) {
        if (groupedPrefix(descriptor) != descriptor.sppfNode && !handledDescriptors.containsKey(descriptor)) {
            descriptorsToHandle.addLast(descriptor)
        }
    }

    /**
     * Gets next descriptor to handle
     * @return default descriptor if there is available one, null otherwise
     */
    fun nextToHandle(): Descriptor<VertexType>? {
        while (!isEmpty()) {
            val pending = descriptorsToHandle.removeLast()
            val first = groupedPrefix(pending)
            if (first == pending.sppfNode) {
                if (first !== pending.sppfNode && !isEmptyPrefix(pending.sppfNode)) return pending
                continue
            }
            val handled = handledDescriptors[pending]
            // Value-equal states or stack nodes can have different physical continuations.
            if (handled == null || handled.rsmState !== pending.rsmState || handled.gssNode !== pending.gssNode) {
                return pending
            }
            val prefix = pending.sppfNode
            if (handled.sppfNode !== prefix && !isEmptyPrefix(prefix)) {
                return pending
            }
        }
        return null
    }
}

