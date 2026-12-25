package org.ucfs.sppf

import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import org.ucfs.sppf.node.BinarySppfNode
import org.ucfs.sppf.node.EmptyType
import org.ucfs.sppf.node.EpsilonNonterminalType
import org.ucfs.sppf.node.IntermediateType
import org.ucfs.sppf.node.LeafSppfNode
import org.ucfs.sppf.node.NonterminalType
import org.ucfs.sppf.node.Range
import org.ucfs.sppf.node.RangeSppfNode
import org.ucfs.sppf.node.TerminalType
import org.ucfs.sppf.node.VariadicSppfNode
import java.util.IdentityHashMap

internal data class SppfLink(val parent: String, val child: String, val position: Int?)

internal data class SppfSnapshot(
    val roots: Map<String, Int>,
    val nodes: Map<String, Int>,
    val links: Map<SppfLink, Int>,
)

/** Compare the full forest in a correctness run, outside measured JVM runs. */
internal fun <V> snapshotSppf(
    startState: RsmState,
    roots: Collection<RangeSppfNode<V>>,
    vertexKey: (V) -> String,
    terminalKey: (ITerminal) -> String,
): SppfSnapshot {
    val stateIds = identityStateIds(startState)
    fun stateKey(state: RsmState) = requireNotNull(stateIds[state]) { "State outside the input RSM" }.toString()
    val labels = IdentityHashMap<RangeSppfNode<V>, String>()
    val pending = ArrayDeque<RangeSppfNode<V>>()
    fun key(node: RangeSppfNode<V>) = labels.getOrPut(node) {
        pending.addLast(node)
        val form = when (node) {
            is LeafSppfNode -> "leaf"
            is BinarySppfNode -> "binary"
            is VariadicSppfNode -> "variadic"
        }
        val input = node.inputRange?.let { signature(vertexKey(it.from), vertexKey(it.to)) }
        val rsm = node.rsmRange?.let { signature(stateKey(it.from), stateKey(it.to)) }
        val kind = when (val type = node.type) {
            Range -> signature("range")
            is EmptyType -> signature("empty", type.isStart.toString())
            is TerminalType<*> -> signature("terminal", terminalKey(type.terminal))
            is NonterminalType -> signature("nonterminal", stateKey(type.startState))
            is EpsilonNonterminalType -> signature("epsilon", stateKey(type.startState))
            is IntermediateType<*> -> {
                @Suppress("UNCHECKED_CAST")
                val position = vertexKey(type.inputPosition as V)
                signature("intermediate", stateKey(type.grammarSlot), position)
            }
            else -> error("Unsupported SPPF node type ${type::class.java.name}")
        }
        signature(form, input, rsm, kind)
    }

    val rootsByKey = roots.groupingBy(::key).eachCount()
    val nodes = HashMap<String, Int>()
    val links = HashMap<SppfLink, Int>()
    while (pending.isNotEmpty()) {
        val node = pending.removeFirst()
        val parent = key(node)
        nodes[parent] = nodes.getOrDefault(parent, 0) + 1
        node.children.forEachIndexed { index, child ->
            val link = SppfLink(parent, key(child), index.takeIf { node is BinarySppfNode })
            links[link] = links.getOrDefault(link, 0) + 1
        }
    }
    return SppfSnapshot(rootsByKey, nodes, links)
}

private fun identityStateIds(start: RsmState): IdentityHashMap<RsmState, Int> {
    val ids = IdentityHashMap<RsmState, Int>()
    val pending = ArrayDeque<RsmState>()
    fun add(state: RsmState) {
        if (state in ids) return
        ids[state] = ids.size
        pending.addLast(state)
    }
    add(start)
    while (pending.isNotEmpty()) {
        for (edge in pending.removeFirst().outgoingEdges) {
            add(edge.destinationState)
            (edge.symbol as? Nonterminal)?.let { add(it.startState) }
        }
    }
    return ids
}

private fun signature(vararg parts: String?): String = buildString {
    for (part in parts) {
        if (part == null) append("-1:")
        else append(part.length).append(':').append(part)
    }
}
