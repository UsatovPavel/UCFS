package org.ucfs.parser

import org.ucfs.gss.GssNode
import org.ucfs.util.OpenAddressingInterner
import java.util.IdentityHashMap

/** Exact endpoint histories for recognition; no internal SPPF ranges are retained. */
internal class RecognitionCompletions<V> {
    // A GSS node's old popped field was owned by that physical node, not by equals().
    private val histories = IdentityHashMap<GssNode<V>, OpenAddressingInterner<Any>>()
    var endpointCount: Long = 0
        private set

    fun record(node: GssNode<V>, end: V): Boolean {
        val ends = histories.getOrPut(node) { OpenAddressingInterner(4) }
        if (!ends.add(end ?: nullEndpoint)) return false
        endpointCount++
        return true
    }

    @Suppress("UNCHECKED_CAST")
    fun forEach(node: GssNode<V>, visit: (V) -> Unit) {
        val ends = histories[node] ?: return
        ends.forEach { value -> visit(if (value === nullEndpoint) null as V else value as V) }
    }

    private companion object {
        val nullEndpoint = Any()
    }
}
