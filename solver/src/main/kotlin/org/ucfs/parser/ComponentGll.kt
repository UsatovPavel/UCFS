package org.ucfs.parser

import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.rsm.RsmState

/** A one-shot reachability query. The consumer owns persistence of selected raw pairs. */
object ComponentGll {
    data class Summary(val emittedPairs: Long, val retainedRootRanges: Int, val mode: String)

    fun <V, L : ILabel> forEachPair(
        start: RsmState, input: IInputGraph<V, L>, targets: Set<V>? = null,
        sink: (V, V) -> Unit,
    ): Summary {
        var count = 0L
        fun emit(from: V, to: V) {
            if (targets == null || to in targets) {
                sink(from, to)
                count++
            }
        }
        // Endpoint-only recognition changes old-pop order and requires distinct controls.
        val safe = try { uniqueRsmCallEntries(start) != null } catch (_: RuntimeException) { false }
        if (!safe) {
            val roots = Gll.gll(start, input, true).parse()
            for (root in roots) emit(root.inputFrom, root.inputTo)
            return Summary(count, roots.size, "legacy-fallback")
        }
        val parser = Gll.gllForPairs(start, input, ::emit)
        parser.parse()
        return Summary(count, parser.ctx.sppfStorage.internedNodeCount, "streaming-fifo")
    }
}
