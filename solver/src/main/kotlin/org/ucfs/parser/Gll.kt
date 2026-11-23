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
    override var ctx: Context<VertexType, LabelType>, private val engine: IIntersectionEngine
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
        ): Gll<VertexType, LabelType> {
            val finalState = startState.outgoingEdges[0].destinationState
            val probeLimit = if (reachabilityOnly) System.getProperty("ucfs.reach.probe.nodes")?.toLongOrNull() else null
            val descriptorProbeLimit = if (reachabilityOnly) System.getProperty("ucfs.reach.probe.descriptors")?.toLongOrNull() else null
            require(descriptorProbeLimit == null || descriptorProbeLimit > 0) {
                "ucfs.reach.probe.descriptors must be positive"
            }
            val internReachRanges = !reachabilityOnly || System.getProperty("ucfs.reach.intern") != "false"
            val context = Context(
                startState, finalState, inputGraph,
                SppfStorage(reachabilityOnly, probeLimit, internReachRanges,
                    collectTerminalProvenance, terminalSink), reachabilityOnly,
                descriptorProbeLimit,
            )
            context.returnLookahead = java.lang.Boolean.getBoolean("ucfs.gll.return-lookahead")
            if (reachabilityOnly && java.lang.Boolean.getBoolean("ucfs.reach.compact")) {
                context.recognitionEmpty = getEmptyRange()
                context.compactRecognition = true
                context.returnTerminalStep = java.lang.Boolean.getBoolean("ucfs.gll.return-terminal-step")
            }
            if (context.compactRecognition && context.returnTerminalStep &&
                java.lang.Boolean.getBoolean("ucfs.gll.grouped-returns")) {
                context.deferredReturns = DeferredReturnGroups(inputGraph) { caller, destination, target ->
                    context.descriptors.add(Descriptor(target, caller, destination, context.recognitionEmpty))
                }
            }
            return Gll(context, IntersectionEngine)
        }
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

