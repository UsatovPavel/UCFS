package org.ucfs.parser

import org.ucfs.descriptors.Descriptor
import org.ucfs.input.Edge
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.parser.context.Context
import org.ucfs.parser.recognition.canResume
import org.ucfs.parser.recognition.composeReturnTerminal
import org.ucfs.parser.recognition.resumeRecognitionReturn
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.*

/**
 * Interface for Gll parser
 * @param InputNodeType - type of vertex in input graph
 * @param LabelType - type of label on edges in input graph
 */
interface IGll<InputNodeType, LabelType : ILabel> {
    /**
     * Parser configuration
     */
    var ctx: Context<InputNodeType, LabelType>

    /**
     * Main parsing loop. Iterates over available descriptors and processes them
     * @return Pair of derivation tree root and collection of reachability pairs
     */
    fun parse(): Set<RangeSppfNode<InputNodeType>> {
        ctx.parseResults = HashSet()
        val prepare = ctx.prepareMemoization
        if (prepare != null && (ctx.querySources ?: ctx.input.getInputStartVertices()).isNotEmpty()) {
            ctx.prepareMemoization = null
            prepare()
        }
        initDescriptors(ctx.input)

        var curDescriptor = ctx.descriptors.nextToHandle()
        val probeLimit = ctx.descriptorProbeLimit
        var processed = 0L
        var fingerprint = 0L
        var flushes = 0L
        val progress = ctx.reportProgress

        while (curDescriptor != null || ctx.deferredReturns?.hasPending == true || ctx.descriptors.hasActiveComponent) {
            if (curDescriptor == null) {
                if (ctx.deferredReturns?.hasPending != true) {
                    checkNotNull(ctx.finishPositionEpoch).invoke()
                    curDescriptor = ctx.descriptors.nextToHandle()
                    continue
                }
                ctx.deferredReturns!!.flushOne()
                if (progress) {
                    flushes++
                    if (flushes and 65535L == 0L) reportRetention(ctx, processed, flushes)
                }
                curDescriptor = ctx.descriptors.nextToHandle()
                continue
            }
            handleDescriptor(curDescriptor)
            ctx.epochStats?.observe(ctx)
            if (probeLimit != null || progress) {
                processed++
                if (probeLimit != null) {
                    fingerprint = fingerprint * 31 + descriptorProbeHash(curDescriptor)
                    if (processed == probeLimit) {
                        throw DescriptorProbeLimitReached(
                            "descriptor-probe processed=$processed fingerprint=$fingerprint"
                        )
                    }
                }
                if (progress && processed and 1048575L == 0L) reportRetention(ctx, processed, flushes)
            }
            curDescriptor = ctx.descriptors.nextToHandle()
        }

        return ctx.parseResults
    }

    /**
     * Processes descriptor
     * @param descriptor - descriptor to process
     */
    fun handleDescriptor(descriptor: Descriptor<InputNodeType>)

    /**
     * Creates descriptors for all starting vertices in input graph
     * @param input - input graph
     */
    fun initDescriptors(input: IInputGraph<InputNodeType, LabelType>) {
        for (startVertex in ctx.querySources ?: input.getInputStartVertices()) {

            val gssNode = ctx.gss.getOrCreateNode(startVertex, ctx.fictiveStartState)
            val startDescriptor = Descriptor(
                startVertex, gssNode, ctx.fictiveStartState, if (ctx.compactRecognition) ctx.recognitionEmpty else getEmptyRange()
            )
            ctx.descriptors.add(startDescriptor)
        }
    }

    fun handleNonterminalEdge(
        descriptor: Descriptor<InputNodeType>, destinationRsmState: RsmState, edgeNonterminal: Nonterminal
    ) {
        val rsmStartState = edgeNonterminal.startState
        val deferred = ctx.deferredReturns
        if (deferred != null && deferred.isEligible(destinationRsmState)) {
            val child = ctx.gss.getOrCreateNode(descriptor.inputPosition, rsmStartState)
            ctx.descriptors.add(Descriptor(descriptor.inputPosition, child, rsmStartState, ctx.recognitionEmpty))
            deferred.add(child, descriptor.gssNode, destinationRsmState)
            return
        }
        val registration = ctx.gss.addEdge(
            descriptor.gssNode, destinationRsmState, descriptor.inputPosition, rsmStartState, descriptor.sppfNode
        )
        val (newGssNode, positionToPops) = registration

        var newDescriptor = Descriptor(
            descriptor.inputPosition, newGssNode, rsmStartState, if (ctx.compactRecognition) ctx.recognitionEmpty else getEmptyRange()
        )
        ctx.descriptors.add(newDescriptor)

        val completions = ctx.recognitionCompletions
        if (completions != null) {
            if (registration.replayRequired) {
                val resume: (InputNodeType) -> Unit = { end ->
                    resumeRecognitionReturn(ctx, descriptor.gssNode, destinationRsmState, end)
                }
                if (!completions.replayUnknownLeafEnds(newGssNode, descriptor.gssNode, destinationRsmState, resume)) {
                    completions.forEach(newGssNode, resume)
                }
            }
            return
        }
        for (rangeToPop in positionToPops) {
            if (ctx.compactRecognition) {
                resumeRecognitionReturn(ctx, descriptor.gssNode, destinationRsmState, rangeToPop.inputTo)
                continue
            }
            if (composeReturnTerminal(ctx, descriptor.gssNode,
                    destinationRsmState, rangeToPop.inputTo)) continue
            if (!canResume(ctx, destinationRsmState, rangeToPop.inputTo)) continue
            val leftSubRange = descriptor.sppfNode
            val rightSubRange = ctx.sppfStorage.addNonterminalNode(
                rangeToPop.inputRange!!,
                RsmRange(descriptor.rsmState, destinationRsmState),
                rsmStartState,
                rangeToPop
            )

            val newSppfNode = ctx.sppfStorage.addIntermediateNode(leftSubRange, rightSubRange)

            //TODO why these parameters???
            newDescriptor = Descriptor(
                rangeToPop.inputTo, descriptor.gssNode, destinationRsmState, newSppfNode
            )
            ctx.descriptors.add(newDescriptor)
        }
    }


    fun handleTerminalEdge(
        descriptor: Descriptor<InputNodeType>,
        inputEdge: Edge<InputNodeType, *>,
        destinationRsmState: RsmState,
        terminal: ITerminal
    ) {
        if (ctx.compactRecognition) {
            ctx.descriptors.add(Descriptor(inputEdge.targetVertex, descriptor.gssNode,
                destinationRsmState, ctx.recognitionEmpty))
            return
        }
        val terminalSppfNode = ctx.sppfStorage.addNode(
            InputRange(
                descriptor.inputPosition,
                inputEdge.targetVertex,
            ), RsmRange(
                descriptor.rsmState,
                destinationRsmState,
            ), terminal
        )
        val intermediateOrTerminalSppf = ctx.sppfStorage.addIntermediateNode(descriptor.sppfNode, terminalSppfNode)
        val descriptorForTerminal = Descriptor(
            inputEdge.targetVertex, descriptor.gssNode, destinationRsmState, intermediateOrTerminalSppf
        )
        ctx.descriptors.add(descriptorForTerminal)
    }
}

class DescriptorProbeLimitReached(message: String) : RuntimeException(message)

/** Observational entry counts, not byte estimates or a retaining-path analysis. */
private fun <V, L : ILabel> reportRetention(ctx: Context<V, L>, processed: Long, flushes: Long) {
    val groups = ctx.deferredReturns?.retentionSummary() ?: "return_groups=0"
    val cache = ctx.recognitionCompletions
    val bulkInfo = ctx.bulkLeafReplay?.let { ";" + it.retentionSummary() } ?: ";bulk_leaf_mode=false"
    val epoch = ctx.epochStats
    val epochInfo = if (epoch == null) "" else
        ";retired_components=${epoch.retired};peak_live_handled=${epoch.peakHandled};" +
            "peak_live_completions=${epoch.peakCompletions};history_counters=current_epoch"
    System.err.println("#UCFS-GLL-retention: processed=$processed;flushes=$flushes;" +
        "handled_keys=${ctx.descriptors.handledEntryCount};pending_entries=${ctx.descriptors.pendingEntryCount};" +
        "factored_handled_keys=${ctx.descriptors.factoredHandledEntryCount};factored_handled_rows=${ctx.descriptors.factoredHandledRowCount};" +
        "gss_nodes=${ctx.gss.nodes.size};completion_keys=${ctx.recognitionCompletions?.endpointCount ?: "legacy"};" +
        "ranges=${ctx.sppfStorage.internedNodeCount};materialized_root_pairs=${ctx.parseResults.size};" +
        "selected_pair_emissions=${ctx.selectedPairEmissions?.invoke() ?: "not-streamed"};" +
        "cache_checks=${cache?.cacheChecks ?: 0};cache_control_checks=${cache?.cacheControlChecks ?: 0};" +
        "cache_hits=${cache?.cacheHits ?: 0};cache_rows=${cache?.activeCacheRows ?: 0};" +
        "accepted_column_lookups=${cache?.acceptedColumnLookups ?: 0};" +
        "accepted_column_hits=${cache?.acceptedColumnHits ?: 0};accepted_column_replacements=${cache?.acceptedColumnReplacements ?: 0};" +
        "history_replay_log_entries=${cache?.replayLogEntries ?: 0};" +
        "cache_disabled_rows=${cache?.disabledCacheRows ?: 0};cache_exceptions=${cache?.cachedExceptionCount ?: 0};$groups$epochInfo$bulkInfo")
}

/** Stable for the integer graph IDs and named RSM states used by typed CS exports. */
private fun <InputNodeType> descriptorProbeHash(descriptor: Descriptor<InputNodeType>): Int {
    var hash = descriptor.inputPosition?.hashCode() ?: 0
    hash = 31 * hash + (descriptor.gssNode.inputPosition?.hashCode() ?: 0)
    hash = 31 * hash + descriptor.gssNode.rsm.id.hashCode()
    hash = 31 * hash + descriptor.rsmState.id.hashCode()
    val range = descriptor.sppfNode
    hash = 31 * hash + if (range.type is EmptyType) 0 else 1
    if (range.type !is EmptyType) {
        hash = 31 * hash + (range.inputFrom?.hashCode() ?: 0)
        hash = 31 * hash + (range.inputTo?.hashCode() ?: 0)
        hash = 31 * hash + range.rsmFrom.id.hashCode()
        hash = 31 * hash + range.rsmTo.id.hashCode()
    }
    return hash
}

class ParsingException(msg: String = "Parsing exception") : Exception(msg)
