package org.ucfs.parser.component

import org.ucfs.input.ILabel
import org.ucfs.parser.context.Context
import org.ucfs.parser.recognition.RecognitionCompletions

/** Observations of live authorities, separate from cumulative processed descriptors. */
internal class PositionEpochStats {
    var retired = 0L
    var peakHandled = 0L
    var peakCompletions = 0L

    fun <V, L : ILabel> observe(ctx: Context<V, L>) {
        peakHandled = maxOf(peakHandled, ctx.descriptors.handledEntryCount)
        peakCompletions = maxOf(peakCompletions, ctx.recognitionCompletions?.endpointCount ?: 0)
    }
}

internal fun <V, L : ILabel> installPositionEpochs(ctx: Context<V, L>, order: PositionSccOrder<V>) {
    check(ctx.rootPairSink != null && ctx.compactRecognition)
    ctx.descriptors.useComponentOrder(order)
    ctx.deferredReturns?.enableEpochRetirement()
    val stats = PositionEpochStats()
    ctx.epochStats = stats
    val acceptedColumns = java.lang.Boolean.getBoolean("ucfs.gll.accepted-columns")
    ctx.finishPositionEpoch = {
        check(ctx.deferredReturns?.hasPending != true) { "deferred returns must reach a local fixed point" }
        stats.observe(ctx)
        ctx.deferredReturns?.retireCompletedEnds()
        ctx.recognitionCompletions?.retireBulkIndices()
        val fresh = RecognitionCompletions<V>(enableColumns = acceptedColumns)
        ctx.bulkLeafReplay?.let(fresh::enableBulkLeafReplay)
        ctx.recognitionCompletions = fresh
        // Replace the closure as well as its authority; do not retain the first epoch.
        val empty = ctx.recognitionEmpty
        ctx.descriptors.knownHandled = { descriptor ->
            descriptor.sppfNode == empty && fresh.wasAcceptedAt(
                descriptor.gssNode, descriptor.rsmState, descriptor.inputPosition)
        }
        ctx.descriptors.retireComponent()
        stats.retired++
    }
}
