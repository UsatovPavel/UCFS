package org.ucfs.descriptors

import org.ucfs.util.OpenAddressingInterner
import org.ucfs.sppf.node.getEmptyRange
import java.util.ArrayDeque

/**
 * Collection of default descriptors
 * @param VertexType - type of vertex in input graph
 */
open class DescriptorsStorage<VertexType>(compact: Boolean = false) {
    /**
     * Collection of already handled descriptors, accessible via descriptor's hashcode
     */
    private val handledDescriptors = if (compact) null else HashSet<Descriptor<VertexType>>()
    private val compactHandledDescriptors = if (compact) OpenAddressingInterner<Descriptor<VertexType>>() else null
    private val factorAllEmptyKeys = compact && java.lang.Boolean.getBoolean("ucfs.reach.factor-empty-keys")
    private val finalHandledKeys = if (compact &&
        (factorAllEmptyKeys || java.lang.Boolean.getBoolean("ucfs.reach.factor-final-keys")))
        FinalHandledKeys<VertexType>() else null
    private val emptyPrefix = finalHandledKeys?.let { getEmptyRange<VertexType>() }

    private val descriptorsToHandle = ArrayDeque<Descriptor<VertexType>>()

    // Optional positive proof only. Unknown always consults the original table.
    internal var knownHandled: ((Descriptor<VertexType>) -> Boolean)? = null

    private fun alreadyHandled(descriptor: Descriptor<VertexType>): Boolean =
        knownHandled?.invoke(descriptor) == true ||
            (finalHandledKeys != null && (factorAllEmptyKeys || descriptor.rsmState.isFinal) && descriptor.sppfNode == emptyPrefix &&
                finalHandledKeys.contains(descriptor.gssNode, descriptor.rsmState, descriptor.inputPosition)) ||
            originalContains(descriptor)

    private fun originalContains(descriptor: Descriptor<VertexType>): Boolean =
        compactHandledDescriptors?.contains(descriptor) ?: handledDescriptors!!.contains(descriptor)

    internal val handledEntryCount: Long
        get() = (compactHandledDescriptors?.size ?: handledDescriptors!!.size).toLong() + (finalHandledKeys?.size ?: 0L)
    internal val factoredHandledEntryCount: Long get() = finalHandledKeys?.size ?: 0L
    internal val factoredHandledRowCount: Long get() = finalHandledKeys?.rowCount ?: 0L
    internal val pendingEntryCount: Int get() = descriptorsToHandle.size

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
        if (compactHandledDescriptors != null) compactHandledDescriptors.add(descriptor)
        else handledDescriptors!!.add(descriptor)
    }

    fun add(descriptor: Descriptor<VertexType>) {
        if (!alreadyHandled(descriptor)) {
            descriptorsToHandle.addLast(descriptor)
        }
    }

    /**
     * Gets next descriptor to handle
     * @return default descriptor if there is available one, null otherwise
     */
    fun nextToHandle(): Descriptor<VertexType>? {
        while (!isEmpty()) {
            val descriptor = descriptorsToHandle.removeLast()
            if (!alreadyHandled(descriptor)) return descriptor
        }
        return null
    }
}

