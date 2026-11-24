package org.ucfs.parser

import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.rsm.RsmState

/**
 * One-shot reachability on a static graph/RSM/source/target selection. GLL remains
 * the inference engine. The consumer owns persistence of selected raw pairs.
 * Certified topology enables retirement; unknown topology keeps ordinary worklist histories.
 * Full SPPF/provenance is deliberately available through the ordinary parse API.
 */
object ComponentGll {
    data class Summary(
        val emittedPairs: Long, val retainedRootRanges: Int, val mode: String,
        val retiredComponents: Long = 0, val peakHandled: Long = 0,
        val peakCompletionEndpoints: Long = 0, val remainingHandled: Long = 0,
        val remainingCompletionEndpoints: Long = 0,
        val remainingDeferredEndpoints: Long = 0,
        val deferredReturnsEnabled: Boolean = false,
        val deferredReturnCursorsEnabled: Boolean = false,
    )

    fun <V, L : ILabel> forEachPair(
        start: RsmState, input: IInputGraph<V, L>, targets: Set<V>? = null,
        sources: Set<V> = input.getInputStartVertices(),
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
            var retained = 0
            BatchedGll.forEachBatch(start, input, sources, Int.MAX_VALUE, true) { roots ->
                retained = roots.size
                for (root in roots) emit(root.inputFrom, root.inputTo)
            }
            return Summary(count, retained, "legacy-fallback")
        }
        val parser = Gll.gllForPairs(start, input, ::emit)
        parser.ctx.querySources = sources
        val preparationStart = System.nanoTime()
        val order = PositionSccOrder.prepare(input, sources)
        if (java.lang.Boolean.getBoolean("ucfs.gll.progress")) {
            System.err.println("#UCFS-GLL-position-scc: components=${order?.componentCount};largest=${order?.largestComponent};" +
                "mode=${if (order == null) "streaming-ordinary" else "component-epochs"};shared-completion-logs=false;" +
                "preparation_ms=${(System.nanoTime() - preparationStart) / 1_000_000}")
        }
        if (order != null) installPositionEpochs(parser.ctx, order)
        parser.parse()
        val stats = parser.ctx.epochStats
        return Summary(count, parser.ctx.sppfStorage.internedNodeCount,
            if (order == null) "streaming-ordinary" else "component-epochs",
            retiredComponents = stats?.retired ?: 0,
            peakHandled = stats?.peakHandled ?: parser.ctx.descriptors.handledEntryCount,
            peakCompletionEndpoints = stats?.peakCompletions ?: (parser.ctx.recognitionCompletions?.endpointCount ?: 0),
            remainingHandled = parser.ctx.descriptors.handledEntryCount,
            remainingCompletionEndpoints = parser.ctx.recognitionCompletions?.endpointCount ?: 0,
            remainingDeferredEndpoints = parser.ctx.deferredReturns?.retainedEndCount ?: 0,
            deferredReturnsEnabled = parser.ctx.deferredReturns != null,
            deferredReturnCursorsEnabled = parser.ctx.deferredReturns?.cursorsEnabled == true)
    }
}
