package org.ucfs.parser

import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.parser.component.PositionSccOrder
import org.ucfs.parser.component.installPositionEpochs
import org.ucfs.parser.component.uniqueRsmCallEntries
import org.ucfs.parser.recognition.BulkLeafReplayState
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
        parser.ctx.selectedPairEmissions = { count }
        val preparationStart = System.nanoTime()
        val order = PositionSccOrder.prepare(input, sources)
        if (order != null) {
            if (java.lang.Boolean.getBoolean("ucfs.gll.bulk-leaf-replay")) {
                val rawBudget = System.getProperty("ucfs.gll.bulk-leaf-budget-bytes")
                val maxBytes = if (rawBudget == null) 512L * 1024 * 1024 else
                    rawBudget.toLongOrNull() ?: throw IllegalArgumentException("invalid bulk leaf budget bytes")
                val rawDelta = System.getProperty("ucfs.gll.bulk-leaf-max-delta")
                val maxDelta = if (rawDelta == null) 65536 else
                    rawDelta.toIntOrNull() ?: throw IllegalArgumentException("invalid bulk leaf max delta")
                parser.ctx.bulkLeafReplay = BulkLeafReplayState.create(order.ordinalDictionary(), maxBytes, maxDelta)
            }
            installPositionEpochs(parser.ctx, order)
        }
        if (java.lang.Boolean.getBoolean("ucfs.gll.progress")) {
            System.err.println("#UCFS-GLL-position-scc: components=${order?.componentCount};largest=${order?.largestComponent};" +
                "mode=${if (order == null) "streaming-ordinary" else "component-epochs"};shared-completion-logs=false;" +
                "return_cursors_enabled=${parser.ctx.deferredReturns?.cursorsEnabled == true};" +
                "preparation_ms=${(System.nanoTime() - preparationStart) / 1_000_000}")
        }
        parser.parse()
        if (java.lang.Boolean.getBoolean("ucfs.gll.progress")) parser.ctx.bulkLeafReplay?.let {
            System.err.println("#UCFS-GLL-bulk-leaf-summary: ${it.retentionSummary()}")
        }
        val stats = parser.ctx.epochStats
        return Summary(count, parser.ctx.sppfStorage.internedNodeCount,
            if (order == null) "streaming-ordinary" else "component-epochs",
            retiredComponents = stats?.retired ?: 0,
            peakHandled = stats?.peakHandled ?: parser.ctx.descriptors.handledEntryCount,
            peakCompletionEndpoints = stats?.peakCompletions ?: (parser.ctx.recognitionCompletions?.endpointCount ?: 0),
            remainingHandled = parser.ctx.descriptors.handledEntryCount,
            remainingCompletionEndpoints = parser.ctx.recognitionCompletions?.endpointCount ?: 0,
            remainingDeferredEndpoints = parser.ctx.deferredReturns?.retainedEndCount ?: 0,
            deferredReturnsEnabled = parser.ctx.deferredReturns != null)
    }
}
