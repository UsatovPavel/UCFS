package org.ucfs.descriptors

import org.ucfs.parser.component.PositionSccOrder
import java.util.ArrayDeque
import java.util.BitSet

/** Current-position worklists, ordered only between full input SCCs. */
internal class ComponentDescriptorQueue<V>(private val order: PositionSccOrder<V>) {
    private val queues = arrayOfNulls<ArrayDeque<Descriptor<V>>>(order.componentCount)
    private val pending = BitSet()
    private var current = -1
    var size = 0
        private set
    val hasActiveComponent: Boolean get() = current in 0 until order.componentCount

    fun add(descriptor: Descriptor<V>) {
        val rank = order.componentOf(descriptor.inputPosition)
        check(rank >= current) { "GLL work returned to a closed input component" }
        val queue = queues[rank] ?: ArrayDeque<Descriptor<V>>().also { queues[rank] = it }
        queue.addLast(descriptor); pending.set(rank); size++
    }

    fun next(): Descriptor<V>? {
        if (current == -1) current = pending.nextSetBit(0).let { if (it < 0) order.componentCount else it }
        if (!hasActiveComponent) return null
        val result = queues[current]?.pollLast() ?: return null
        size--
        if (queues[current]!!.isEmpty()) pending.clear(current)
        return result
    }

    fun advance() {
        check(hasActiveComponent && queues[current]?.isEmpty() != false)
        queues[current] = null
        val next = pending.nextSetBit(current + 1)
        current = if (next < 0) order.componentCount else next
    }
}
