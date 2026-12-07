package org.ucfs.descriptors

import org.ucfs.sppf.node.EmptyType
import org.ucfs.sppf.node.LeafSppfNode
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

    private val descriptorsToHandle = LinkedList<Descriptor<VertexType>>()

    private fun isEmpty() = descriptorsToHandle.isEmpty()


    fun addToHandled(descriptor: Descriptor<VertexType>) {
        handledDescriptors.putIfAbsent(descriptor, descriptor)
    }

    fun add(descriptor: Descriptor<VertexType>) {
        if (!handledDescriptors.containsKey(descriptor)) {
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
            val handled = handledDescriptors[pending]
            // Value-equal states or stack nodes can have different physical continuations.
            if (handled == null || handled.rsmState !== pending.rsmState || handled.gssNode !== pending.gssNode) {
                return pending
            }
            val prefix = pending.sppfNode
            if (handled.sppfNode !== prefix && !(prefix is LeafSppfNode && prefix.type is EmptyType)) {
                return pending
            }
        }
        return null
    }
}

