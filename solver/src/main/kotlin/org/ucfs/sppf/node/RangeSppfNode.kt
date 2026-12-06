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

sealed class RangeSppfNode<VertexType>(
    inputRange: InputRange<VertexType>?,
    rsmRange: RsmRange?,
    val type: RangeType,
    @Suppress("UNUSED_PARAMETER") specializedStorage: Unit,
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
    internal var provenanceMarked: Boolean = false

    internal abstract fun childCount(): Int
    protected abstract fun childAt(index: Int): RangeSppfNode<VertexType>
    protected abstract fun clearChildren()
    abstract fun hasChild(target: RangeSppfNode<VertexType>): Boolean
    abstract fun addChild(child: RangeSppfNode<VertexType>)

    internal fun childSnapshot(): List<RangeSppfNode<VertexType>> = children

    internal fun addChild(child: RangeSppfNode<VertexType>, knownDistinct: Boolean): Boolean {
        if (!knownDistinct && hasChild(child)) return false
        addChild(child)
        return true
    }

    /** Detach successful derivations after sending their terminal provenance. */
    internal fun drainChildrenTo(stack: ArrayDeque<RangeSppfNode<VertexType>>) {
        for (i in 0 until childCount()) stack.addLast(childAt(i))
        clearChildren()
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

    /** A mutable compatibility view; full parsing stores children in the specialized nodes. */
    val children: MutableList<RangeSppfNode<VertexType>>
        get() = object : AbstractMutableList<RangeSppfNode<VertexType>>() {
            override val size: Int get() = childCount()
            override fun get(index: Int): RangeSppfNode<VertexType> {
                checkElementIndex(index)
                return childAt(index)
            }
            override fun add(index: Int, element: RangeSppfNode<VertexType>) {
                require(index in 0..size) { "child index out of bounds: $index" }
                if (index == size) addChild(element)
                else replaceChildren(toMutableList().apply { add(index, element) })
                modCount++
            }
            override fun removeAt(index: Int): RangeSppfNode<VertexType> {
                checkElementIndex(index)
                val previous = childAt(index)
                replaceChildren(toMutableList().apply { removeAt(index) })
                modCount++
                return previous
            }
            override fun set(index: Int, element: RangeSppfNode<VertexType>): RangeSppfNode<VertexType> {
                checkElementIndex(index)
                val previous = childAt(index)
                replaceChildren(toMutableList().apply { set(index, element) })
                return previous
            }
            override fun clear() {
                clearChildren()
                modCount++
            }
            private fun checkElementIndex(index: Int) {
                if (index !in 0 until size) throw IndexOutOfBoundsException("child index: $index, size: $size")
            }
        }

    private fun replaceChildren(values: List<RangeSppfNode<VertexType>>) {
        val limit = when (this) {
            is LeafSppfNode -> 0
            is BinarySppfNode -> 2
            is VariadicSppfNode -> Int.MAX_VALUE
        }
        require(values.size <= limit) { "too many children for ${javaClass.simpleName}" }
        clearChildren()
        values.forEach { addChild(it) }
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

/** PR50 node selection, also retaining the former Kotlin construction syntax. */
@Suppress("FunctionName")
fun <V> RangeSppfNode(inputRange: InputRange<V>?, rsmRange: RsmRange?, type: RangeType): RangeSppfNode<V> =
    when (type) {
        is TerminalType<*>, is EpsilonNonterminalType, is EmptyType -> LeafSppfNode(inputRange, rsmRange, type)
        is IntermediateType<*> -> BinarySppfNode(inputRange, rsmRange, type)
        else -> VariadicSppfNode(inputRange, rsmRange, type)
    }

class LeafSppfNode<V>(input: InputRange<V>?, rsm: RsmRange?, type: RangeType) :
    RangeSppfNode<V>(input, rsm, type, Unit) {
    override fun hasChild(target: RangeSppfNode<V>) = false
    override fun addChild(child: RangeSppfNode<V>): Unit = throw UnsupportedOperationException("leaf SPPF node")
    internal override fun childCount() = 0
    override fun childAt(index: Int): RangeSppfNode<V> = throw IndexOutOfBoundsException("leaf SPPF node")
    override fun clearChildren() = Unit
}

class BinarySppfNode<V>(input: InputRange<V>?, rsm: RsmRange?, type: RangeType) :
    RangeSppfNode<V>(input, rsm, type, Unit) {
    var child0: RangeSppfNode<V>? = null
    var child1: RangeSppfNode<V>? = null
    override fun hasChild(target: RangeSppfNode<V>) = child0 === target || child1 === target
    override fun addChild(child: RangeSppfNode<V>) {
        when {
            child0 == null -> child0 = child
            child1 == null -> child1 = child
            else -> error("BinarySppfNode already has 2 children")
        }
    }
    internal override fun childCount() = if (child1 != null) 2 else if (child0 != null) 1 else 0
    override fun childAt(index: Int): RangeSppfNode<V> = when (index) {
        0 -> checkNotNull(child0)
        1 -> checkNotNull(child1)
        else -> throw IndexOutOfBoundsException("binary child: $index")
    }
    override fun clearChildren() { child0 = null; child1 = null }
}

class VariadicSppfNode<V>(input: InputRange<V>?, rsm: RsmRange?, type: RangeType) :
    RangeSppfNode<V>(input, rsm, type, Unit) {
    private var child0: RangeSppfNode<V>? = null
    private var child1: RangeSppfNode<V>? = null
    private var rest: ArrayList<RangeSppfNode<V>>? = null
    private var count = 0
    override fun hasChild(target: RangeSppfNode<V>): Boolean =
        child0 === target || child1 === target || rest?.any { it === target } == true
    override fun addChild(child: RangeSppfNode<V>) {
        when (count) {
            0 -> child0 = child
            1 -> child1 = child
            else -> (rest ?: ArrayList<RangeSppfNode<V>>(2).also { rest = it }).add(child)
        }
        count++
    }
    internal override fun childCount() = count
    override fun childAt(index: Int): RangeSppfNode<V> = when (index) {
        0 -> checkNotNull(child0)
        1 -> checkNotNull(child1)
        else -> checkNotNull(rest)[index - 2]
    }
    override fun clearChildren() { child0 = null; child1 = null; rest = null; count = 0 }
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
