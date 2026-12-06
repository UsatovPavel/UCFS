package org.ucfs.sppf

import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.sppf.node.*
import org.ucfs.descriptors.OpenAddressingInterner
import java.util.Collections
import java.util.IdentityHashMap

class StateProbeLimitReached(message: String) : RuntimeException(message)

data class SppfTerminalEdge<V>(val from: V, val terminal: ITerminal, val to: V)

/**
 * @param InputEdgeType - type of vertex in input graph
 */
open class SppfStorage<InputEdgeType>(
    private val reachabilityOnly: Boolean = false,
    private val probeLimit: Long? = null,
    private val internReachRanges: Boolean = true,
    private val collectTerminalProvenance: Boolean = false,
    private val terminalSink: ((SppfTerminalEdge<InputEdgeType>) -> Unit)? = null,
) {
    init {
        require(probeLimit == null || probeLimit > 0)
        require(!reachabilityOnly || !collectTerminalProvenance) {
            "terminal provenance requires full SPPF mode"
        }
        require(!reachabilityOnly || internReachRanges || probeLimit == null) {
            "ucfs.reach.probe.nodes requires interned reachability ranges"
        }
    }

    /**
     * Collection of created sppfNodes with access and search in O(1) time
     */
    private val createdSppfNodes: OpenAddressingInterner<RangeSppfNode<InputEdgeType>>? =
        if (reachabilityOnly && !internReachRanges) null else OpenAddressingInterner()
    /** Retained canonical nodes; zero when global interning is disabled. */
    internal val internedNodeCount: Int
        get() = createdSppfNodes?.size ?: 0

    private val collectedTerminals: HashSet<SppfTerminalEdge<InputEdgeType>>? =
        if (collectTerminalProvenance && terminalSink == null) HashSet() else null
    private val childIndexes = IdentityHashMap<RangeSppfNode<InputEdgeType>, MutableSet<RangeSppfNode<InputEdgeType>>>()

    private fun identityChildren(parent: RangeSppfNode<InputEdgeType>): MutableSet<RangeSppfNode<InputEdgeType>> =
        Collections.newSetFromMap(IdentityHashMap<RangeSppfNode<InputEdgeType>, Boolean>()).apply {
            addAll(parent.childSnapshot())
        }

    val terminalProvenance: Set<SppfTerminalEdge<InputEdgeType>>
        get() = collectedTerminals ?: emptySet()

    /** Mark all derivations reachable from a successful root, including alternatives added later. */
    fun markRelevant(root: RangeSppfNode<InputEdgeType>) {
        if (!collectTerminalProvenance) return
        val stack = ArrayDeque<RangeSppfNode<InputEdgeType>>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.provenanceMarked) continue
            node.provenanceMarked = true
            childIndexes.remove(node)
            val type = node.type
            if (type is TerminalType<*>) {
                val edge = SppfTerminalEdge(node.inputFrom, type.terminal, node.inputTo)
                if (terminalSink != null) terminalSink.invoke(edge)
                else collectedTerminals!!.add(edge)
            }
            node.drainChildrenTo(stack)
        }
    }

    private fun attachChild(
        parent: RangeSppfNode<InputEdgeType>, child: RangeSppfNode<InputEdgeType>
    ) {
        if (collectTerminalProvenance && parent.provenanceMarked) {
            markRelevant(child)
        } else {
            val count = parent.childCount()
            var index = childIndexes[parent]
            if (index != null && index.size != count) {
                index = identityChildren(parent)
                childIndexes[parent] = index
            }
            if (index != null) {
                if (index.add(child)) parent.addChild(child, knownDistinct = true)
            } else if (parent.addChild(child, knownDistinct = false)) {
                if (parent.childCount() >= 64) childIndexes[parent] = identityChildren(parent)
            }
        }
    }
    private var probeTotal = 0L
    private val probeFrom = if (probeLimit != null) HashMap<RsmState, Long>() else null
    private val probeTo = if (probeLimit != null) HashMap<RsmState, Long>() else null
    private val probeTypes = if (probeLimit != null) HashMap<String, Long>() else null
    private val probeInputFrom = if (probeLimit != null) HashMap<InputEdgeType, Long>() else null

    private fun addNode(node: RangeSppfNode<InputEdgeType>): RangeSppfNode<InputEdgeType> {
        val stored = createdSppfNodes?.intern(node) ?: node
        if (probeLimit != null && stored === node) recordNewRange(node)
        return stored
    }

    private fun recordNewRange(node: RangeSppfNode<InputEdgeType>) {
        val range = node.rsmRange ?: return
        probeTotal++
        probeFrom!![range.from] = (probeFrom[range.from] ?: 0L) + 1
        probeTo!![range.to] = (probeTo[range.to] ?: 0L) + 1
        val type = node.type.javaClass.simpleName
        probeTypes!![type] = (probeTypes[type] ?: 0L) + 1
        val inputFrom = node.inputRange?.from
        if (inputFrom != null) probeInputFrom!![inputFrom] = (probeInputFrom[inputFrom] ?: 0L) + 1
        if (probeTotal == probeLimit) {
            fun top(counts: Map<RsmState, Long>) = counts.entries
                .sortedByDescending { it.value }.take(20)
                .joinToString(",") {
                    val state = it.key
                    "${state.id}[start=${state.isStart},final=${state.isFinal}," +
                        "term=${state.terminalEdgesStorage.size},nt=${state.nonterminalEdgesStorage.size}]:${it.value}"
                }
            val typeTop = probeTypes.entries.sortedByDescending { it.value }
                .joinToString(",") { "${it.key}:${it.value}" }
            val inputFromTop = probeInputFrom!!.entries.sortedByDescending { it.value }.take(10)
                .joinToString(",") { "${it.key}:${it.value}" }
            throw StateProbeLimitReached(
                "state-probe total=$probeTotal fromDistinct=${probeFrom.size} toDistinct=${probeTo.size} " +
                    "fromTop=[${top(probeFrom)}] toTop=[${top(probeTo)}] typeTop=[$typeTop] " +
                    "inputFromDistinct=${probeInputFrom.size} inputFromTop=[$inputFromTop]",
            )
        }
    }

    /**
     * Add nonterminal node after pop
     */
    fun addNonterminalNode(
        input: InputRange<InputEdgeType>,
        rsm: RsmRange,
        startState: RsmState,
        childSppf: RangeSppfNode<InputEdgeType>? = null
    ): RangeSppfNode<InputEdgeType> {
        return if (childSppf == null) addNode(input, rsm, NonterminalType(startState))
        else addNode(input, rsm, NonterminalType(startState), listOf(childSppf))
    }

    fun addEpsilonNode(
        input: InputRange<InputEdgeType>,
        rsmRange: RsmRange,
        rsmState: RsmState
    ): RangeSppfNode<InputEdgeType> {
        return addNode(
            input, rsmRange, EpsilonNonterminalType(rsmState)
        )
    }

    /**
     * Add temrminal node
     */
    fun addNode(
        input: InputRange<InputEdgeType>, rsm: RsmRange, terminal: ITerminal
    ): RangeSppfNode<InputEdgeType> {
        return addNode(input, rsm, TerminalType(terminal))
    }

    fun addIntermediateNode(
        leftSubtree: RangeSppfNode<InputEdgeType>,
        rightSubtree: RangeSppfNode<InputEdgeType>
    ): RangeSppfNode<InputEdgeType> {
        if (leftSubtree.type is EmptyType) {
            return rightSubtree
        }
        return addNode(
            InputRange(
                leftSubtree.inputFrom, rightSubtree.inputTo
            ), RsmRange(
                leftSubtree.rsmFrom, rightSubtree.rsmTo
            ), IntermediateType(
                leftSubtree.rsmTo, leftSubtree.inputTo
            ), listOf(leftSubtree, rightSubtree)
        )
    }

    private fun addNode(
        input: InputRange<InputEdgeType>,
        rsm: RsmRange,
        rangeType: RangeType,
        children: List<RangeSppfNode<InputEdgeType>> = listOf()
    ): RangeSppfNode<InputEdgeType> {
        val rangeNode = addNode(if (reachabilityOnly) LeafSppfNode(input, rsm, Range)
            else RangeSppfNode(input, rsm, Range))
        if (reachabilityOnly) return rangeNode
        val valueRsm = if (rangeType is TerminalType<*>) null else rsm
        val valueNode = addNode(RangeSppfNode(input, valueRsm, rangeType))
        attachChild(rangeNode, valueNode)
        for (child in children) {
            attachChild(valueNode, child)
        }
        return rangeNode
    }
}
