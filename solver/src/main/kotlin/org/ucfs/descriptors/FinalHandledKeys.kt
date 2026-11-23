package org.ucfs.descriptors

import org.ucfs.gss.GssNode
import org.ucfs.rsm.RsmState
import org.ucfs.util.OpenAddressingInterner

/** Exact (GSS value, control value, endpoint) keys; never stores a descriptor or a prefix. */
internal class FinalHandledKeys<V> {
    private object NullEnd

    private class Ends(firstValue: Any) {
        private var first: Any? = firstValue
        private var many: OpenAddressingInterner<Any>? = null

        fun contains(value: Any): Boolean = many?.contains(value) ?: (first == value)

        fun add(value: Any): Boolean {
            many?.let { return it.add(value) }
            if (first == value) return false
            val table = OpenAddressingInterner<Any>(4)
            table.add(first!!)
            table.add(value)
            many = table
            first = null
            return true
        }
    }

    private class Controls(val firstControl: RsmState, firstEnd: Any) {
        val firstEnds = Ends(firstEnd)
        private var others: HashMap<RsmState, Ends>? = null

        fun get(control: RsmState): Ends? =
            if (firstControl == control) firstEnds else others?.get(control)

        fun put(control: RsmState, end: Any) {
            val map = others ?: HashMap<RsmState, Ends>().also { others = it }
            map[control] = Ends(end)
        }
    }

    private val owners = HashMap<GssNode<V>, Controls>()
    var size: Long = 0L
        private set
    var rowCount: Long = 0L
        private set

    fun contains(owner: GssNode<V>, control: RsmState, end: V): Boolean =
        owners[owner]?.get(control)?.contains(end ?: NullEnd) == true

    fun add(owner: GssNode<V>, control: RsmState, end: V): Boolean {
        val value = end ?: NullEnd
        val controls = owners[owner]
        if (controls == null) {
            owners[owner] = Controls(control, value)
            rowCount++
        } else {
            val row = controls.get(control)
            if (row == null) {
                controls.put(control, value)
                rowCount++
            } else if (!row.add(value)) return false
        }
        size++
        return true
    }
}
