package org.ucfs.parser

import org.ucfs.rsm.RsmState

/** Tracks positions for a call and grammar state without retaining descriptor objects. */
internal class ScheduledPositions<Owner : Any, V> {
    private object NullEnd

    private class Ends(firstValue: Any) {
        private var first: Any? = firstValue
        private var many: HashSet<Any>? = null

        fun add(value: Any): Boolean {
            many?.let { return it.add(value) }
            if (first == value) return false
            val table = HashSet<Any>(4)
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

    private val owners = HashMap<Owner, Controls>()

    fun add(owner: Owner, control: RsmState, end: V): Boolean {
        val value = end ?: NullEnd
        val controls = owners[owner]
        if (controls == null) {
            owners[owner] = Controls(control, value)
        } else {
            val row = controls.get(control)
            if (row == null) {
                controls.put(control, value)
            } else if (!row.add(value)) return false
        }
        return true
    }
}
