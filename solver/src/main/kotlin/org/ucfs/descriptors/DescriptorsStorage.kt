package org.ucfs.descriptors

import org.ucfs.util.OpenAddressingInterner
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

    private val descriptorsToHandle = ArrayDeque<Descriptor<VertexType>>()

    // Optional positive proof only. Unknown always consults the original table.
    internal var knownHandled: ((Descriptor<VertexType>) -> Boolean)? = null

    private fun alreadyHandled(descriptor: Descriptor<VertexType>): Boolean =
        knownHandled?.invoke(descriptor) == true ||
            (compactHandledDescriptors?.contains(descriptor) ?: handledDescriptors!!.contains(descriptor))

    internal val handledEntryCount: Int
        get() = compactHandledDescriptors?.size ?: handledDescriptors!!.size
    internal val pendingEntryCount: Int get() = descriptorsToHandle.size

    private fun isEmpty() = descriptorsToHandle.isEmpty()


    fun addToHandled(descriptor: Descriptor<VertexType>) {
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

