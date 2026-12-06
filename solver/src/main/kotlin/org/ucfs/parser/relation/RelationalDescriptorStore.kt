package org.ucfs.parser.relation

import org.ucfs.input.relation.FiniteRelation
import org.ucfs.input.relation.FiniteRelationValuePool

internal data class RelationalDescriptorDelta(
    val invocation: Int,
    val state: Int,
    val position: Int,
    val relation: FiniteRelation,
)

/**
 * Exact structural facts with stable IDs. Both record storage and the open-addressed index are
 * segmented; growth never copies all record payloads or needs a single multi-gigabyte JVM array.
 * Zero index/queue IDs are sentinels, while all three key components may themselves be zero.
 * Pending null means the record is not queued. Known facts are never evicted.
 */
internal class RelationalDescriptorStore(
    initialIndexCapacity: Int = 16,
    private val chunkShift: Int = 12,
    private val indexChunkShift: Int = 20,
    private val valuePool: FiniteRelationValuePool = FiniteRelationValuePool(),
) {
    private class Records(capacity: Int) {
        val invocation = IntArray(capacity)
        val state = IntArray(capacity)
        val position = IntArray(capacity)
        val next = IntArray(capacity)
        val known = arrayOfNulls<FiniteRelation>(capacity)
        val pending = arrayOfNulls<FiniteRelation>(capacity)
    }

    private class Index(val capacity: Long, private val shift: Int) {
        val mask = capacity - 1
        private val offsetMask = (1 shl shift) - 1
        private val chunks = Array(((capacity - 1) ushr shift).toInt() + 1) {
            IntArray(minOf(capacity, 1L shl shift).toInt())
        }
        operator fun get(slot: Long): Int = chunks[(slot ushr shift).toInt()][slot.toInt() and offsetMask]
        operator fun set(slot: Long, id: Int) {
            chunks[(slot ushr shift).toInt()][slot.toInt() and offsetMask] = id
        }
    }

    init {
        require(initialIndexCapacity >= 4 && initialIndexCapacity and (initialIndexCapacity - 1) == 0)
        require(chunkShift in 2..20 && indexChunkShift in 2..20)
    }
    private val chunkSize = 1 shl chunkShift
    private val chunkMask = chunkSize - 1
    private val records = ArrayList<Records>()
    private var index = Index(initialIndexCapacity.toLong(), indexChunkShift)
    private var head = 0
    private var tail = 0

    var size: Int = 0
        private set
    var pendingCount: Int = 0
        private set
    var maxPendingCount: Int = 0
        private set

    private fun records(id: Int): Records = records[id ushr chunkShift]
    private fun offset(id: Int): Int = id and chunkMask

    private fun hash(invocation: Int, state: Int, position: Int): Int {
        var h = (invocation * 0x9e3779b9.toInt() + state) * 0x85ebca6b.toInt() + position
        h = (h xor (h ushr 16)) * 0x7feb352d
        h = (h xor (h ushr 15)) * 0x846ca68b.toInt()
        return h xor (h ushr 16)
    }

    /** Positive record ID on a hit; bitwise inverse of the empty bucket on a miss. */
    private fun find(invocation: Int, state: Int, position: Int): Long {
        var slot = hash(invocation, state, position).toLong() and index.mask
        while (true) {
            val id = index[slot]
            if (id == 0) return slot.inv()
            val r = records(id)
            val at = offset(id)
            if (r.invocation[at] == invocation && r.state[at] == state && r.position[at] == position)
                return id.toLong()
            slot = (slot + 1) and index.mask
        }
    }

    private fun growIndex() {
        // At most Int.MAX_VALUE records: 2^32 buckets already exceeds the load needed for them.
        check(index.capacity < (1L shl 32))
        val grown = Index(index.capacity shl 1, indexChunkShift)
        for (id in 1..size) {
            val r = records(id)
            val at = offset(id)
            var slot = hash(r.invocation[at], r.state[at], r.position[at]).toLong() and grown.mask
            while (grown[slot] != 0) slot = (slot + 1) and grown.mask
            grown[slot] = id
        }
        index = grown
    }

    private fun append(id: Int) {
        if (tail == 0) head = id else records(tail).next[offset(tail)] = id
        tail = id
        pendingCount++
        maxPendingCount = maxOf(maxPendingCount, pendingCount)
    }

    fun offer(invocation: Int, state: Int, position: Int, relation: FiniteRelation) {
        require(invocation >= 0 && state >= 0 && position >= 0)
        if (relation.isEmpty) return
        var found = find(invocation, state, position)
        if (found > 0) {
            val id = found.toInt()
            val r = records(id)
            val at = offset(id)
            val known = checkNotNull(r.known[at])
            val novel = relation.minus(known)
            if (novel.isEmpty) return
            val delta = valuePool.intern(novel)
            r.known[at] = valuePool.intern(known.union(delta))
            val waiting = r.pending[at]
            r.pending[at] = if (waiting == null) delta else valuePool.intern(waiting.union(delta))
            if (waiting == null) append(id)
            return
        }
        if (size == Int.MAX_VALUE) throw OutOfMemoryError("descriptor record IDs exhausted")
        if ((size.toLong() + 1) * 4 > index.capacity * 3) {
            growIndex()
            found = find(invocation, state, position)
        }
        val id = size + 1
        while (records.size <= (id ushr chunkShift)) records.add(Records(chunkSize))
        val r = records(id)
        val at = offset(id)
        val value = valuePool.intern(relation)
        r.invocation[at] = invocation
        r.state[at] = state
        r.position[at] = position
        r.known[at] = value
        r.pending[at] = value
        index[found.inv()] = id
        size = id
        append(id)
    }

    fun poll(): RelationalDescriptorDelta? {
        if (head == 0) return null
        val id = head
        val r = records(id)
        val at = offset(id)
        head = r.next[at]
        if (head == 0) tail = 0
        r.next[at] = 0
        val delta = checkNotNull(r.pending[at])
        r.pending[at] = null
        pendingCount--
        return RelationalDescriptorDelta(r.invocation[at], r.state[at], r.position[at], delta)
    }
}
