package org.ucfs.sppf.node

import org.ucfs.input.ILabel
import org.ucfs.parser.context.Context
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal

/**
 *
 * A Range node which corresponds to a matched range. It
 * represents all possible ways to get a specific range and can
 * have arbitrary many children. A child node can be of any
 * type, besides a Range node. Nodes of this type can be reused.
 * <p>
 *     Contains two range: in RSM and in Input graph
 *<p>
 * May be used as extended packed sppfNode.
 * @param VertexType - type of vertex in input graph
 */

class RangeSppfNode<VertexType>(
    inputRange: InputRange<VertexType>?,
    rsmRange: RsmRange?,
    val type: RangeType,
) {
    private val hasInputRange = inputRange != null
    private val packedInput = inputRange?.let { it.from is Int && it.to is Int } == true
    private val packedIntEndpoints = if (packedInput) {
        ((inputRange!!.from as Int).toLong() shl 32) or ((inputRange.to as Int).toLong() and 0xffffffffL)
    } else 0L
    private val storedInputFrom = if (packedInput) null else inputRange?.from
    private val storedInputTo = if (packedInput) null else inputRange?.to
    private val storedRsmFrom = rsmRange?.from
    private val storedRsmTo = rsmRange?.to
    // Null, one child, or an ArrayList of two or more children.
    private var storedChildren: Any? = null
    internal var provenanceMarked: Boolean = false

    internal fun childCount(): Int = when (val value = storedChildren) {
        null -> 0
        is RangeSppfNode<*> -> 1
        is ArrayList<*> -> value.size
        else -> error("unexpected SPPF child storage")
    }

    @Suppress("UNCHECKED_CAST")
    internal fun childSnapshot(): List<RangeSppfNode<VertexType>> = when (val value = storedChildren) {
        null -> emptyList()
        is RangeSppfNode<*> -> listOf(value as RangeSppfNode<VertexType>)
        is ArrayList<*> -> value as ArrayList<RangeSppfNode<VertexType>>
        else -> error("unexpected SPPF child storage")
    }

    @Suppress("UNCHECKED_CAST")
    internal fun addChild(child: RangeSppfNode<VertexType>, knownDistinct: Boolean = false): Boolean {
        when (val value = storedChildren) {
            null -> storedChildren = child
            is RangeSppfNode<*> -> {
                val previous = value as RangeSppfNode<VertexType>
                if (!knownDistinct && previous == child) return false
                storedChildren = arrayListOf(previous, child)
            }
            is ArrayList<*> -> {
                val list = value as ArrayList<RangeSppfNode<VertexType>>
                if (!knownDistinct && list.contains(child)) return false
                list.add(child)
            }
            else -> error("unexpected SPPF child storage")
        }
        return true
    }

    /** A marked node has already sent these children to the terminal-provenance collector. */
    @Suppress("UNCHECKED_CAST")
    internal fun drainChildrenTo(stack: ArrayDeque<RangeSppfNode<VertexType>>) {
        val detached = storedChildren
        storedChildren = null
        when (detached) {
            null -> Unit
            is RangeSppfNode<*> -> stack.addLast(detached as RangeSppfNode<VertexType>)
            is ArrayList<*> -> stack.addAll(detached as ArrayList<RangeSppfNode<VertexType>>)
            else -> error("unexpected SPPF child storage")
        }
    }

    @Suppress("UNCHECKED_CAST")
    val inputFrom: VertexType
        get() { check(hasInputRange); return inputFromValue() as VertexType }

    @Suppress("UNCHECKED_CAST")
    val inputTo: VertexType
        get() { check(hasInputRange); return inputToValue() as VertexType }

    private fun inputFromValue(): Any? = if (packedInput) (packedIntEndpoints shr 32).toInt() else storedInputFrom
    private fun inputToValue(): Any? = if (packedInput) packedIntEndpoints.toInt() else storedInputTo

    val rsmFrom: RsmState
        get() = storedRsmFrom ?: error("node has no RSM range")

    val rsmTo: RsmState
        get() = storedRsmTo ?: error("node has no RSM range")

    val inputRange: InputRange<VertexType>?
        get() = if (hasInputRange) InputRange(inputFrom, inputTo) else null

    val rsmRange: RsmRange?
        get() = if (storedRsmFrom != null) RsmRange(storedRsmFrom, storedRsmTo!!) else null

    operator fun component1(): InputRange<VertexType>? = inputRange
    operator fun component2(): RsmRange? = rsmRange
    operator fun component3(): RangeType = type

    fun copy(
        inputRange: InputRange<VertexType>? = this.inputRange,
        rsmRange: RsmRange? = this.rsmRange,
        type: RangeType = this.type,
    ): RangeSppfNode<VertexType> = RangeSppfNode(inputRange, rsmRange, type)

    /** Reachability-only nodes never materialize this list. */
    val children: ArrayList<RangeSppfNode<VertexType>>
        get() {
            return when (val value = storedChildren) {
                null -> ArrayList<RangeSppfNode<VertexType>>().also { storedChildren = it }
                is RangeSppfNode<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    val list = arrayListOf(value as RangeSppfNode<VertexType>)
                    storedChildren = list
                    list
                }
                is ArrayList<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    value as ArrayList<RangeSppfNode<VertexType>>
                }
                else -> error("unexpected SPPF child storage")
            }
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RangeSppfNode<*>) return false
        if (hasInputRange != other.hasInputRange) return false
        if (hasInputRange) {
            if (packedInput && other.packedInput) {
                if (packedIntEndpoints != other.packedIntEndpoints) return false
            } else if (inputFromValue() != other.inputFromValue() || inputToValue() != other.inputToValue()) {
                return false
            }
        }
        return storedRsmFrom == other.storedRsmFrom && storedRsmTo == other.storedRsmTo && type == other.type
    }

    override fun hashCode(): Int {
        val inputHash = when {
            !hasInputRange -> 0
            packedInput -> InputRange.hashOfInts((packedIntEndpoints shr 32).toInt(), packedIntEndpoints.toInt())
            else -> InputRange.hashOf(storedInputFrom, storedInputTo)
        }
        // Polynomial pairs (31 * from + to) collapse grids of grammar slots
        // and middle vertices before the interner can spread the hash. Mix
        // each pair while both components are still available.
        val rsmHash = if (storedRsmFrom == null) 0
            else InputRange.hashOf(storedRsmFrom, storedRsmTo)
        val typeHash = if (type is IntermediateType<*>)
            InputRange.hashOf(type.grammarSlot, type.inputPosition)
        else type.hashCode()
        return InputRange.hashOfInts(InputRange.hashOfInts(inputHash, rsmHash), typeHash)
    }

    override fun toString(): String = "RangeSppfNode(inputRange=$inputRange, rsmRange=$rsmRange, type=$type)"
}

fun <VertexType> getEmptyRange( isStart: Boolean = false): RangeSppfNode<VertexType>  {
    val type = EmptyType()
    if(isStart) {
        type.isStart = isStart
    }
    return RangeSppfNode(null, null, type)
}

data class InputRange<VertexType>(
    val from: VertexType,
    val to: VertexType,
) {
    companion object {
        internal fun hashOfInts(from: Int, to: Int): Int {
            var hash = from * 0x9e3779b9.toInt()
            hash = hash xor Integer.rotateLeft(to * 0x85ebca6b.toInt(), 16)
            hash = hash xor (hash ushr 16)
            hash *= 0x7feb352d
            hash = hash xor (hash ushr 15)
            hash *= 0x846ca68b.toInt()
            return hash xor (hash ushr 16)
        }

        internal fun hashOf(from: Any?, to: Any?): Int {
            var hash = (from?.hashCode() ?: 0) * 0x9e3779b9.toInt()
            hash = hash xor Integer.rotateLeft((to?.hashCode() ?: 0) * 0x85ebca6b.toInt(), 16)
            hash = hash xor (hash ushr 16)
            hash *= 0x7feb352d
            hash = hash xor (hash ushr 15)
            hash *= 0x846ca68b.toInt()
            return hash xor (hash ushr 16)
        }
    }

    // Dense integer graph IDs make the default 31 * from + to collide heavily.
    // Mix both endpoint hashes before this range becomes a HashMap key in SPPF storage.
    override fun hashCode(): Int = hashOf(from, to)

    override fun toString(): String = "input:[$from;$to]"
}

data class RsmRange(
    val from: RsmState,
    val to: RsmState,
) {
    override fun toString(): String = "rsm:[${from.id};${to.id}]"
}

interface RangeType

object Range : RangeType
data class TerminalType<T : ITerminal>(val terminal: T) : RangeType
data class NonterminalType(val startState: RsmState) : RangeType
data class EpsilonNonterminalType(val startState: RsmState) : RangeType
data class IntermediateType<VertexType>(val grammarSlot: RsmState, val inputPosition: VertexType) : RangeType
class EmptyType : RangeType {
    var isStart = false

    @Override
    override fun equals(other: Any?): Boolean {
        return other is EmptyType
    }

    @Override
    override fun hashCode(): Int {
        return 12
    }
}
