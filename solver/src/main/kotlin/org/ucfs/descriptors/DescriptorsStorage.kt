package org.ucfs.descriptors

import org.ucfs.util.OpenAddressingInterner
import org.ucfs.sppf.node.getEmptyRange
import org.ucfs.parser.PositionSccOrder
import java.util.ArrayDeque

/**
 * Collection of default descriptors
 * @param VertexType - type of vertex in input graph
 */
open class DescriptorsStorage<VertexType>(private val compact: Boolean = false) {
    /**
     * Collection of already handled descriptors, accessible via descriptor's hashcode
     */
    private var handledDescriptors = if (compact) null else HashSet<Descriptor<VertexType>>()
    private var compactHandledDescriptors = if (compact) OpenAddressingInterner<Descriptor<VertexType>>() else null
    private val factorAllEmptyKeys = compact && java.lang.Boolean.getBoolean("ucfs.reach.factor-empty-keys")
    private var finalHandledKeys = if (compact &&
        (factorAllEmptyKeys || java.lang.Boolean.getBoolean("ucfs.reach.factor-final-keys")))
        FinalHandledKeys<VertexType>() else null
    private val emptyPrefix = finalHandledKeys?.let { getEmptyRange<VertexType>() }

    private val descriptorsToHandle = ArrayDeque<Descriptor<VertexType>>()
    private var componentQueue: ComponentDescriptorQueue<VertexType>? = null

    internal fun useComponentOrder(order: PositionSccOrder<VertexType>) {
        check(descriptorsToHandle.isEmpty() && handledEntryCount == 0L && componentQueue == null)
        componentQueue = ComponentDescriptorQueue(order)
    }

    internal val hasActiveComponent: Boolean get() = componentQueue?.hasActiveComponent == true

    /** Caller has drained ordinary and deferred events in the current component. */
    internal fun retireComponent() {
        check(componentQueue != null)
        handledDescriptors = if (compact) null else HashSet()
        compactHandledDescriptors = if (compact) OpenAddressingInterner() else null
        if (finalHandledKeys != null) finalHandledKeys = FinalHandledKeys()
        componentQueue!!.advance()
    }

    // Optional positive proof only. Unknown always consults the original table.
    internal var knownHandled: ((Descriptor<VertexType>) -> Boolean)? = null

    private fun alreadyHandled(descriptor: Descriptor<VertexType>): Boolean =
        knownHandled?.invoke(descriptor) == true ||
            ((factorAllEmptyKeys || descriptor.rsmState.isFinal) && descriptor.sppfNode == emptyPrefix &&
                finalHandledKeys?.contains(descriptor.gssNode, descriptor.rsmState, descriptor.inputPosition) == true) ||
            originalContains(descriptor)

    private fun originalContains(descriptor: Descriptor<VertexType>): Boolean =
        compactHandledDescriptors?.contains(descriptor) ?: handledDescriptors!!.contains(descriptor)

    internal val handledEntryCount: Long
        get() = (compactHandledDescriptors?.size ?: handledDescriptors!!.size).toLong() + (finalHandledKeys?.size ?: 0L)
    internal val factoredHandledEntryCount: Long get() = finalHandledKeys?.size ?: 0L
    internal val factoredHandledRowCount: Long get() = finalHandledKeys?.rowCount ?: 0L
    internal val pendingEntryCount: Int get() = componentQueue?.size ?: descriptorsToHandle.size

    private fun isEmpty() = descriptorsToHandle.isEmpty()


    fun addToHandled(descriptor: Descriptor<VertexType>) {
        val rows = finalHandledKeys
        val state = descriptor.rsmState
        if (rows != null && (factorAllEmptyKeys || state.isFinal) && descriptor.sppfNode == emptyPrefix) {
            // Edge lists can change without changing a state's value key. Always
            // consult both authorities so a key cannot disappear or be counted twice.
            if (factorAllEmptyKeys || (state.terminalEdgesStorage.isEmpty() && state.nonterminalEdgesStorage.isEmpty())) {
                if (!originalContains(descriptor)) rows.add(descriptor.gssNode, state, descriptor.inputPosition)
                return
            }
            if (rows.contains(descriptor.gssNode, state, descriptor.inputPosition)) return
        }
        val compactTable = compactHandledDescriptors
        if (compactTable != null) compactTable.add(descriptor)
        else handledDescriptors!!.add(descriptor)
    }

    fun add(descriptor: Descriptor<VertexType>) {
        if (!alreadyHandled(descriptor)) {
            val ordered = componentQueue
            if (ordered == null) descriptorsToHandle.addLast(descriptor)
            else ordered.add(descriptor)
        }
    }

    /**
     * Gets next descriptor to handle
     * @return default descriptor if there is available one, null otherwise
     */
    fun nextToHandle(): Descriptor<VertexType>? {
        componentQueue?.let { queue ->
            while (true) {
                val descriptor = queue.next() ?: return null
                if (!alreadyHandled(descriptor)) return descriptor
            }
        }
        while (!isEmpty()) {
            val descriptor = descriptorsToHandle.removeLast()
            if (!alreadyHandled(descriptor)) return descriptor
        }
        return null
    }
}

