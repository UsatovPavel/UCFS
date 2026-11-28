package org.ucfs.parser.context

import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.gss.GraphStructuredStack
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.Edge
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.parser.recognition.DeferredReturnGroups
import org.ucfs.parser.recognition.RecognitionCompletions
import org.ucfs.parser.component.PositionEpochStats
import org.ucfs.parser.recognition.BulkLeafReplayState
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.RsmEdge
import org.ucfs.rsm.symbol.Symbol
import java.util.IdentityHashMap
import org.ucfs.sppf.SppfStorage
import org.ucfs.sppf.node.RangeSppfNode


/**
 * @param InputNodeType - type of vertex in input graph
 * @param LabelType - type of label on edges in input graph
 */
class Context<InputNodeType, LabelType : ILabel>(
    /**
     * Starting state of accepting Nonterminal in RSM
     */
    val fictiveStartState: RsmState,
    val fictiveFinalState: RsmState,
    val input: IInputGraph<InputNodeType, LabelType>,
    val sppfStorage: SppfStorage<InputNodeType> = SppfStorage(),
    compactDescriptors: Boolean = false,
    val descriptorProbeLimit: Long? = null,


) {

    // Factory reset follows public context replacement, including an already-used ctx.
    internal var freshContext: (() -> Context<InputNodeType, LabelType>)? = null
    internal var wasParsed = false

    // Selected by the GLL factory only for recognition, never full SPPF.
    internal var prepareMemoization: (() -> Unit)? = null
    internal var compactRecognition = false
    internal var recognitionCompletions: RecognitionCompletions<InputNodeType>? = null
    internal var reportProgress = false
    internal var rootPairSink: ((InputNodeType, InputNodeType) -> Unit)? = null
    internal var querySources: Set<InputNodeType>? = null
    internal var finishPositionEpoch: (() -> Unit)? = null
    internal var epochStats: PositionEpochStats? = null
    internal var bulkLeafReplay: BulkLeafReplayState<InputNodeType>? = null
    // Existing selected sink count, read only when a retention record is emitted.
    internal var selectedPairEmissions: (() -> Long)? = null
    internal var returnLookahead = false
    internal var returnTerminalStep = false
    internal var deferredReturns: DeferredReturnGroups<InputNodeType, LabelType>? = null
    internal lateinit var recognitionEmpty: RangeSppfNode<InputNodeType>
    // Built lazily from the actual ordinary adjacency of this static parse.
    // Context-local lifetime avoids trusting an input's separately maintained index.
    internal val ordinaryTerminalIndex = HashMap<InputNodeType,
        Map<ITerminal, List<Edge<InputNodeType, LabelType>>>>()

    // Same first-match choice as the ordinary engine's linear search.
    // RSM edges are static during a parse; each context owns its lazy index.
    internal val rsmTerminalIndex = IdentityHashMap<RsmState, Map<Symbol, RsmEdge>>()

    /**
     * Collection of descriptors
     */
    val descriptors: DescriptorsStorage<InputNodeType> = DescriptorsStorage(compactDescriptors)

    /**
     * Derivation trees storage
     */

    val gss: GraphStructuredStack<InputNodeType> = GraphStructuredStack()



    var parseResults = HashSet<RangeSppfNode<InputNodeType>>()
}
