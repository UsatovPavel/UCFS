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

    // Empty and epsilon prefixes can both be present at one end. Usually
    // a position has just one canonical range, so allocate extras only on collision.
    private class Ends<V> {
        private val prefixes = HashMap<V, RangeSppfNode<V>>()
        private var extra: HashMap<Pair<V, RangeSppfNode<V>>, RangeSppfNode<V>>? = null

        fun record(d: Descriptor<V>) {
            val first = prefixes.putIfAbsent(d.inputPosition, d.sppfNode)
            if (first == null || first == d.sppfNode) return
            val more = extra ?: HashMap<Pair<V, RangeSppfNode<V>>, RangeSppfNode<V>>().also { extra = it }
            more.putIfAbsent(d.inputPosition to d.sppfNode, d.sppfNode)
        }

        fun lookup(d: Descriptor<V>): RangeSppfNode<V>? {
            val first = prefixes[d.inputPosition] ?: return null
            return if (first == d.sppfNode) first else extra?.get(d.inputPosition to d.sppfNode)
        }
    }

    private val finals = IdentityHashMap<GssNode<VertexType>, IdentityHashMap<RsmState, Ends<VertexType>>>()

    private fun isSink(state: RsmState) =
        state.isFinal && state.terminalEdgesStorage.isEmpty() && state.nonterminalEdgesStorage.isEmpty()

    private fun handledPrefix(d: Descriptor<VertexType>, pending: Boolean): RangeSppfNode<VertexType>? {
        if (isSink(d.rsmState)) return finals[d.gssNode]?.get(d.rsmState)?.lookup(d)
        val handled = handledDescriptors[d] ?: return null
        // Value-equal states or stack nodes can have different physical continuations.
        if (pending && (handled.rsmState !== d.rsmState || handled.gssNode !== d.gssNode)) return null
        return handled.sppfNode
    }

    private val descriptorsToHandle = LinkedList<Descriptor<VertexType>>()

    private fun isEmptyPrefix(prefix: RangeSppfNode<VertexType>) =
        prefix is LeafSppfNode && prefix.type is EmptyType

    private fun isEmpty() = descriptorsToHandle.isEmpty()


    fun addToHandled(descriptor: Descriptor<VertexType>) {
        if (isSink(descriptor.rsmState)) {
            val row = finals.getOrPut(descriptor.gssNode) { IdentityHashMap() }
                .getOrPut(descriptor.rsmState) { Ends() }
            row.record(descriptor)
            return
        }
        handledDescriptors.putIfAbsent(descriptor, descriptor)
    }

    fun add(descriptor: Descriptor<VertexType>) {
        if (handledPrefix(descriptor, pending = false) == null) {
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
            val handled = handledPrefix(pending, pending = true) ?: return pending
            val prefix = pending.sppfNode
            if (handled !== prefix && !isEmptyPrefix(prefix)) {
                return pending
            }
        }
        return null
    }
}

