package org.ucfs.parser

import org.ucfs.descriptors.Descriptor
import org.ucfs.gss.GssEdge
import org.ucfs.input.FiniteDomainInput
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.intersection.IIntersectionEngine
import org.ucfs.intersection.IntersectionEngine
import org.ucfs.parser.component.PrefixSccMemo
import org.ucfs.parser.component.uniqueRsmCallEntries
import org.ucfs.parser.context.Context
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.parser.recognition.canResume
import org.ucfs.parser.recognition.composeReturnTerminal
import org.ucfs.parser.recognition.resumeRecognitionReturn
import org.ucfs.rsm.RsmState
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.SppfTerminalEdge
import org.ucfs.sppf.node.*

/**
 * Gll Factory
 * @param VertexType - type of vertex in input graph
 * @param LabelType - type of label on edges in input graph
 */
class Gll<VertexType, LabelType : ILabel> private constructor(
    override var ctx: Context<VertexType, LabelType>, private val engine: IIntersectionEngine
) : IGll<VertexType, LabelType> {

    companion object {
        /** Common recognition GLL with correlated finite-domain payloads and original vertex keys. */
        fun <V> gllWithRelations(
            startState: RsmState, input: FiniteDomainInput<V>, sources: Set<V>, targets: Set<V>,
        ): RelationalGll<V> = RelationalGll(startState, input, sources, targets)

        /**
         * Creates instance of incremental Gll
         * @param startState - starting state of accepting nonterminal in RSM
         * @param inputGraph - input graph
         * @return default instance of gll parser
         */
        fun <VertexType, LabelType : ILabel> gll(
            startState: RsmState, inputGraph: IInputGraph<VertexType, LabelType>
        ): Gll<VertexType, LabelType> = gll(startState, inputGraph, reachabilityOnly = false)

        /** Keep only reachability ranges, without SPPF derivation trees. */
        fun <VertexType, LabelType : ILabel> gll(
            startState: RsmState,
            inputGraph: IInputGraph<VertexType, LabelType>,
            reachabilityOnly: Boolean
        ): Gll<VertexType, LabelType> = gll(startState, inputGraph, reachabilityOnly, false)

        fun <VertexType, LabelType : ILabel> gll(
            startState: RsmState,
            inputGraph: IInputGraph<VertexType, LabelType>,
            reachabilityOnly: Boolean,
            collectTerminalProvenance: Boolean,
        ): Gll<VertexType, LabelType> = gll(
            startState, inputGraph, reachabilityOnly, collectTerminalProvenance, null
        )

        fun <VertexType, LabelType : ILabel> gll(
            startState: RsmState,
            inputGraph: IInputGraph<VertexType, LabelType>,
            reachabilityOnly: Boolean,
            collectTerminalProvenance: Boolean,
            terminalSink: ((SppfTerminalEdge<VertexType>) -> Unit)?,
        ): Gll<VertexType, LabelType> = createGll(startState, inputGraph, reachabilityOnly,
            collectTerminalProvenance, terminalSink, null, false)

        internal fun <V, L : ILabel> gllForBatch(
            start: RsmState, input: IInputGraph<V, L>, reach: Boolean, memo: PrefixSccMemo<V>?,
        ): Gll<V, L> = createGll(start, input, reach, false, null, memo, true)

        internal fun <V, L : ILabel> gllForPairs(
            start: RsmState, input: IInputGraph<V, L>, sink: (V, V) -> Unit,
        ): Gll<V, L> = createGll(start, input, true, false, null, null, false, sink)

        private fun <VertexType, LabelType : ILabel> createGll(
            startState: RsmState, inputGraph: IInputGraph<VertexType, LabelType>,
            reachabilityOnly: Boolean, collectTerminalProvenance: Boolean,
            terminalSink: ((SppfTerminalEdge<VertexType>) -> Unit)?,
            preparedMemo: PrefixSccMemo<VertexType>?, batchPrepared: Boolean,
            pairSink: ((VertexType, VertexType) -> Unit)? = null,
        ): Gll<VertexType, LabelType> {
            val probeLimit = if (reachabilityOnly) System.getProperty("ucfs.reach.probe.nodes")?.toLongOrNull() else null
            val descriptorProbeLimit = if (reachabilityOnly) System.getProperty("ucfs.reach.probe.descriptors")?.toLongOrNull() else null
            require(descriptorProbeLimit == null || descriptorProbeLimit > 0) {
                "ucfs.reach.probe.descriptors must be positive"
            }
            val internReachRanges = !reachabilityOnly || System.getProperty("ucfs.reach.intern") != "false"
            val lookahead = java.lang.Boolean.getBoolean("ucfs.gll.return-lookahead")
            val compact = reachabilityOnly && (pairSink != null || java.lang.Boolean.getBoolean("ucfs.reach.compact"))
            val step = java.lang.Boolean.getBoolean("ucfs.gll.return-terminal-step")
            val grouped = java.lang.Boolean.getBoolean("ucfs.gll.grouped-returns")
            val prefix = compact && java.lang.Boolean.getBoolean("ucfs.gll.prefix-scc")
            val endpointPops = compact && (pairSink != null || java.lang.Boolean.getBoolean("ucfs.reach.endpoint-pops"))
            val shareCompletions = pairSink == null && java.lang.Boolean.getBoolean("ucfs.gll.share-completion-ends")
            val acceptedColumns = java.lang.Boolean.getBoolean("ucfs.gll.accepted-columns")
            val progress = java.lang.Boolean.getBoolean("ucfs.gll.progress")
            fun newContext(usePreparedMemo: Boolean): Context<VertexType, LabelType> {
                val finalState = startState.outgoingEdges[0].destinationState
                val context = Context(
                    startState, finalState, inputGraph,
                    SppfStorage(reachabilityOnly, probeLimit, internReachRanges,
                        collectTerminalProvenance, terminalSink), reachabilityOnly,
                    descriptorProbeLimit,
                )
                context.returnLookahead = lookahead
                context.rootPairSink = pairSink
                context.reportProgress = progress
                if (compact) {
                    context.recognitionEmpty = getEmptyRange()
                    context.compactRecognition = true
                    context.returnTerminalStep = step
                }
                if (compact && step && grouped) {
                    context.deferredReturns = DeferredReturnGroups(inputGraph) { caller, destination, target ->
                        context.descriptors.add(Descriptor(target, caller, destination, context.recognitionEmpty))
                    }
                    if (endpointPops) {
                        if (shareCompletions) context.deferredReturns!!.shareHistories { context.recognitionCompletions }
                        else context.deferredReturns!!.oldEnds = { callee, visit ->
                            val completions = context.recognitionCompletions
                            if (completions == null) callee.popped.forEach { visit(it.inputTo) }
                            else completions.forEach(callee, visit)
                        }
                    }
                }
                if (prefix || endpointPops) {
                    context.prepareMemoization = {
                        if (context.gss.nodes.isEmpty()) {
                            if (endpointPops) {
                                // A change in old-pop order is safe only for distinct controls.
                                // Optional inspection must not turn an unreachable bad box
                                // into a new parse error; the actual parse still sees errors.
                                val safe = try { uniqueRsmCallEntries(startState) != null }
                                    catch (_: RuntimeException) { false }
                                if (safe) {
                                    val completions = RecognitionCompletions<VertexType>(enableColumns = acceptedColumns)
                                    context.bulkLeafReplay?.let(completions::enableBulkLeafReplay)
                                    context.recognitionCompletions = completions
                                    val empty = context.recognitionEmpty
                                    context.descriptors.knownHandled = { descriptor ->
                                        descriptor.sppfNode == empty && completions.wasAcceptedAt(
                                            descriptor.gssNode, descriptor.rsmState, descriptor.inputPosition)
                                    }
                                }
                                if (progress) {
                                    System.err.println("#UCFS-GLL-endpoint-pops: $safe")
                                    System.err.println("#UCFS-GLL-bulk-leaf-replay: enabled=${context.recognitionCompletions?.bulkLeafReplayEnabled == true};")
                                }
                            }
                            if (prefix) {
                                val memo = if (usePreparedMemo && batchPrepared) preparedMemo
                                    else PrefixSccMemo.prepareFromInput(startState, inputGraph, progress)
                                if (memo != null) context.gss.canonicalStart = memo::representative
                            }
                        }
                    }
                }
                // The current public ctx owns its lifetime and factory modes.
                // A caller may replace it with a context from another factory.
                if (prefix || endpointPops) context.freshContext = { newContext(false) }
                return context
            }
            return Gll(newContext(true), IntersectionEngine)
        }
    }

    override fun parse(): Set<RangeSppfNode<VertexType>> {
        if (ctx.wasParsed) ctx.freshContext?.let { ctx = it() }
        ctx.wasParsed = true
        return super<IGll>.parse()
    }

    private fun getEpsilonRange(descriptor: Descriptor<VertexType>): RangeSppfNode<VertexType> {
        val input = InputRange(
            descriptor.inputPosition,
            descriptor.inputPosition,
        )
        val rsm = RsmRange(
            descriptor.rsmState,
            descriptor.rsmState,
        )
        return ctx.sppfStorage.addEpsilonNode(input, rsm, descriptor.gssNode.rsm)
    }

    private fun handlePoppedGssEdge(
        poppedGssEdge: GssEdge<VertexType>, descriptor: Descriptor<VertexType>, childSppf: RangeSppfNode<VertexType>
    ) {
        if (ctx.compactRecognition) {
            resumeRecognitionReturn(ctx, poppedGssEdge.gssNode, poppedGssEdge.state, descriptor.inputPosition)
            return
        }
        if (composeReturnTerminal(ctx, poppedGssEdge.gssNode,
                poppedGssEdge.state, descriptor.inputPosition)) return
        if (!canResume(ctx, poppedGssEdge.state, descriptor.inputPosition)) return
        val leftRange = poppedGssEdge.matchedRange
        val startRsmState = if (poppedGssEdge.matchedRange.type is EmptyType) poppedGssEdge.gssNode.rsm
        else poppedGssEdge.matchedRange.rsmTo
        val rightRange = ctx.sppfStorage.addNonterminalNode(
            InputRange(
                descriptor.gssNode.inputPosition, descriptor.inputPosition
            ), RsmRange(
                startRsmState,
                poppedGssEdge.state,
            ), descriptor.gssNode.rsm, childSppf
        )
        val newRange = ctx.sppfStorage.addIntermediateNode(leftRange, rightRange)
        val newDescriptor = Descriptor(
            descriptor.inputPosition, poppedGssEdge.gssNode, poppedGssEdge.state, newRange
        )
        ctx.descriptors.add(newDescriptor)
    }

    private fun isParseResult(matchedRange: RangeSppfNode<VertexType>): Boolean {
        return matchedRange.inputFrom in (ctx.querySources ?: ctx.input.getInputStartVertices())
                && matchedRange.rsmFrom == ctx.fictiveStartState
                && matchedRange.rsmTo == ctx.fictiveFinalState
    }

    /**
     * Processes descriptor
     * @param descriptor - descriptor to process
     */
    override fun handleDescriptor(descriptor: Descriptor<VertexType>) {
        ctx.descriptors.addToHandled(descriptor)
        if (descriptor.rsmState.isFinal) {
            handleTerminalRsmState(descriptor)
        }
        engine.handleEdges(this, descriptor)
    }

    private fun handleTerminalRsmState(descriptor: Descriptor<VertexType>) {
        val completions = ctx.recognitionCompletions
        if (completions != null) {
            // A public handler may receive a different prefix. Its endpoint is
            // still valid, but cannot prove an empty-prefix key was handled.
            val added = if (descriptor.sppfNode == ctx.recognitionEmpty) {
                completions.recordAccepted(descriptor.gssNode, descriptor.inputPosition, descriptor.rsmState)
            } else completions.record(descriptor.gssNode, descriptor.inputPosition)
            if (added) {
                for (edge in descriptor.gssNode.outgoingEdges) {
                    resumeRecognitionReturn(ctx, edge.gssNode, edge.state, descriptor.inputPosition)
                }
                ctx.deferredReturns?.popped(descriptor.gssNode, descriptor.inputPosition)
            }
            // Even an endpoint already accepted at another final slot may now
            // be the designated wrapper result (notably a nullable wrapper).
            if (descriptor.gssNode.inputPosition in (ctx.querySources ?: ctx.input.getInputStartVertices()) &&
                descriptor.gssNode.rsm == ctx.fictiveStartState && descriptor.rsmState == ctx.fictiveFinalState) {
                val sink = ctx.rootPairSink
                if (sink != null) {
                    sink(descriptor.gssNode.inputPosition, descriptor.inputPosition)
                    return
                }
                val root = ctx.sppfStorage.addNonterminalNode(
                    InputRange(descriptor.gssNode.inputPosition, descriptor.inputPosition),
                    RsmRange(descriptor.gssNode.rsm, descriptor.rsmState), descriptor.gssNode.rsm,
                )
                ctx.parseResults.add(root)
                if (root.inputFrom != root.inputTo) ctx.sppfStorage.markRelevant(root)
            }
            return
        }
        val matchedRange = if (ctx.compactRecognition) {
            // A recognizer prefix is determined by (GSS entry, slot, position).
            // Materialize only the completion needed by pop/result consumers.
            ctx.sppfStorage.addNonterminalNode(
                InputRange(descriptor.gssNode.inputPosition, descriptor.inputPosition),
                RsmRange(descriptor.gssNode.rsm, descriptor.rsmState),
                descriptor.gssNode.rsm,
            )
        } else if (descriptor.sppfNode.type is EmptyType) {
            val node = getEpsilonRange(descriptor)
            //TODO fix
            // dirty hack: in fact it's equivavelnt descriptors
            // but only initial was added in handled set
            ctx.descriptors.addToHandled(
                Descriptor(
                    descriptor.inputPosition,
                    descriptor.gssNode, descriptor.rsmState, node
                )
            )
            node
        } else {
            descriptor.sppfNode
        }
        for (poppedEdge in ctx.gss.pop(descriptor, matchedRange)) {
            handlePoppedGssEdge(poppedEdge, descriptor, matchedRange)
        }
        ctx.deferredReturns?.popped(descriptor.gssNode, descriptor.inputPosition)
        if (isParseResult(matchedRange)) {
            ctx.parseResults.add(matchedRange)
            // cfl-idr extracts terminals only from nontrivial result roots.
            if (matchedRange.inputFrom != matchedRange.inputTo) {
                ctx.sppfStorage.markRelevant(matchedRange)
            }
        }
    }
}
