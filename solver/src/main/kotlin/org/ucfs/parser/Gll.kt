package org.ucfs.parser

import org.ucfs.descriptors.Descriptor
import org.ucfs.gss.GssEdge
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.intersection.IIntersectionEngine
import org.ucfs.intersection.IntersectionEngine
import org.ucfs.parser.context.Context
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
    override var ctx: Context<VertexType, LabelType>, private val engine: IIntersectionEngine,
    private val freshContext: (() -> Context<VertexType, LabelType>)? = null
) : IGll<VertexType, LabelType> {

    companion object {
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

        private fun <VertexType, LabelType : ILabel> createGll(
            startState: RsmState, inputGraph: IInputGraph<VertexType, LabelType>,
            reachabilityOnly: Boolean, collectTerminalProvenance: Boolean,
            terminalSink: ((SppfTerminalEdge<VertexType>) -> Unit)?,
            preparedMemo: PrefixSccMemo<VertexType>?, batchPrepared: Boolean,
        ): Gll<VertexType, LabelType> {
            val probeLimit = if (reachabilityOnly) System.getProperty("ucfs.reach.probe.nodes")?.toLongOrNull() else null
            val descriptorProbeLimit = if (reachabilityOnly) System.getProperty("ucfs.reach.probe.descriptors")?.toLongOrNull() else null
            require(descriptorProbeLimit == null || descriptorProbeLimit > 0) {
                "ucfs.reach.probe.descriptors must be positive"
            }
            val internReachRanges = !reachabilityOnly || System.getProperty("ucfs.reach.intern") != "false"
            val lookahead = java.lang.Boolean.getBoolean("ucfs.gll.return-lookahead")
            val compact = reachabilityOnly && java.lang.Boolean.getBoolean("ucfs.reach.compact")
            val step = java.lang.Boolean.getBoolean("ucfs.gll.return-terminal-step")
            val grouped = java.lang.Boolean.getBoolean("ucfs.gll.grouped-returns")
            val prefix = compact && java.lang.Boolean.getBoolean("ucfs.gll.prefix-scc")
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
                if (compact) {
                    context.recognitionEmpty = getEmptyRange()
                    context.compactRecognition = true
                    context.returnTerminalStep = step
                }
                if (compact && step && grouped) {
                    context.deferredReturns = DeferredReturnGroups(inputGraph) { caller, destination, target ->
                        context.descriptors.add(Descriptor(target, caller, destination, context.recognitionEmpty))
                    }
                }
                if (prefix) {
                    context.prepareMemoization = {
                        if (context.gss.nodes.isEmpty()) {
                            val memo = if (usePreparedMemo && batchPrepared) preparedMemo
                                else PrefixSccMemo.prepareFromInput(startState, inputGraph, progress)
                            if (memo != null) context.gss.canonicalStart = memo::representative
                        }
                    }
                }
                return context
            }
            // Opt-in canonical summaries cannot survive edits between parse calls.
            // Every repeat starts a fresh recognition context with the captured modes.
            return Gll(newContext(true), IntersectionEngine,
                if (prefix) { { newContext(false) } } else null)
        }
    }

    private var parsed = false

    override fun parse(): Set<RangeSppfNode<VertexType>> {
        if (parsed) freshContext?.let { ctx = it() }
        parsed = true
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
        if (composeReturnTerminal(ctx, poppedGssEdge.gssNode,
                poppedGssEdge.state, descriptor.inputPosition)) return
        if (!canResume(ctx, poppedGssEdge.state, descriptor.inputPosition)) return
        if (ctx.compactRecognition) {
            ctx.descriptors.add(Descriptor(descriptor.inputPosition, poppedGssEdge.gssNode,
                poppedGssEdge.state, ctx.recognitionEmpty))
            return
        }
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
        return matchedRange.inputFrom in ctx.input.getInputStartVertices()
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

