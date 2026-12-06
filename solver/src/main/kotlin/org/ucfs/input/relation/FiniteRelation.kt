package org.ucfs.input.relation

import java.util.BitSet

/**
 * Immutable relation between finite integer domains. Isolated identity pairs use one bitmap;
 * other rows retain all their targets (including a diagonal target) so equal rows can share storage.
 * No graph positions, grammar states, or application-specific types are encoded here.
 */
class FiniteRelation private constructor(diagonalSource: BitSet, rowSource: Map<Int, BitSet>) {
    private val diagonal: BitSet
    private val rows: Map<Int, BitSet>
    private val structuralHash: Int

    /** Distinct owned bitmap backing words, excluding maps, headers and references. */
    val payloadWords: Long
    /** Mixed-row map entries are metadata even when all targets share one bitmap. */
    internal val storedRowCount: Int get() = rows.size
    val isEmpty: Boolean get() = diagonal.isEmpty && rows.isEmpty()

    init {
        val isolated = diagonalSource.clone() as BitSet
        val pool = HashMap<BitSet, BitSet>()
        fun snapshot(value: BitSet): BitSet {
            val owned = BitSet.valueOf(value.toLongArray())
            return pool.getOrPut(owned) { owned }
        }
        val ownedRows = HashMap<Int, BitSet>()
        for ((from, original) in rowSource) {
            require(from >= 0) { "negative relation source" }
            val full = original.clone() as BitSet
            if (isolated[from]) full.set(from)
            isolated.clear(from)
            if (full.isEmpty) continue
            if (full.cardinality() == 1 && full[from]) isolated.set(from)
            else ownedRows[from] = snapshot(full)
        }
        rows = if (ownedRows.isEmpty()) emptyMap() else ownedRows
        diagonal = snapshot(isolated)
        structuralHash = 31 * diagonal.hashCode() + rows.hashCode()
        // Every pool value is a trimmed immutable bitmap retained by diagonal or rows.
        payloadWords = pool.values.sumOf { it.toLongArray().size.toLong() }
    }

    override fun equals(other: Any?): Boolean = this === other ||
        (other is FiniteRelation && structuralHash == other.structuralHash &&
            diagonal == other.diagonal && rows == other.rows)

    override fun hashCode(): Int = structuralHash

    fun contains(from: Int, to: Int): Boolean = from >= 0 && to >= 0 &&
        ((from == to && diagonal[from]) || rows[from]?.get(to) == true)

    fun domain(): BitSet = (diagonal.clone() as BitSet).apply { rows.keys.forEach(::set) }

    fun range(): BitSet = (diagonal.clone() as BitSet).apply {
        rows.values.forEach(::or)
    }

    /** All actual diagonal pairs, including those owned by mixed rows. */
    fun diagonalTags(): BitSet = (diagonal.clone() as BitSet).apply {
        for ((from, targets) in rows) if (targets[from]) set(from)
    }

    fun pairs(): Sequence<Pair<Int, Int>> = sequence {
        var tag = diagonal.nextSetBit(0)
        while (tag >= 0) {
            yield(tag to tag)
            tag = if (tag == Int.MAX_VALUE) -1 else diagonal.nextSetBit(tag + 1)
        }
        for ((from, targets) in rows) {
            var to = targets.nextSetBit(0)
            while (to >= 0) {
                yield(from to to)
                to = if (to == Int.MAX_VALUE) -1 else targets.nextSetBit(to + 1)
            }
        }
    }

    fun union(other: FiniteRelation): FiniteRelation {
        if (other.isEmpty || this == other) return this
        if (isEmpty) return other
        val result = Builder()
        result.addDiagonal(diagonal)
        result.addDiagonal(other.diagonal)
        rows.forEach(result::addRow)
        other.rows.forEach(result::addRow)
        return result.build()
    }

    /** Exact new pairs, not a difference of independent source/range domains. */
    fun minus(other: FiniteRelation): FiniteRelation {
        if (isEmpty || this == other) return EMPTY
        if (other.isEmpty) return this
        val result = Builder()
        val remainingDiagonal = diagonal.clone() as BitSet
        remainingDiagonal.andNot(other.diagonal)
        for ((from, targets) in other.rows) if (targets[from]) remainingDiagonal.clear(from)
        result.addDiagonal(remainingDiagonal)
        for ((from, targets) in rows) {
            val remaining = targets.clone() as BitSet
            other.rows[from]?.let(remaining::andNot)
            if (other.diagonal[from]) remaining.clear(from)
            result.addRow(from, remaining)
        }
        return result.build()
    }

    fun intersect(other: FiniteRelation): FiniteRelation {
        if (this == other) return this
        if (isEmpty || other.isEmpty) return EMPTY
        val result = Builder()
        // A diagonal pair can be in a mixed row on either side of this operation.
        result.addDiagonal(diagonalTags().apply { and(other.diagonalTags()) })
        for ((from, targets) in rows) {
            val right = other.rows[from] ?: continue
            result.addRow(from, (targets.clone() as BitSet).apply { and(right) })
        }
        return result.build()
    }

    /** Relational composition: this(entry, middle) followed by other(middle, exit). */
    fun compose(other: FiniteRelation): FiniteRelation {
        if (isEmpty || other.isEmpty) return EMPTY
        // Restricted identities are units only when they cover the actual correlated endpoints.
        // Keep an existing immutable value rather than constructing it again for the value pool.
        if (rows.isEmpty() && other.sourcesWithin(diagonal)) return other
        if (other.rows.isEmpty() && targetsWithin(other.diagonal)) return this
        val result = Builder()
        result.addDiagonal((diagonal.clone() as BitSet).apply { and(other.diagonal) })
        for ((from, targets) in other.rows) if (diagonal[from]) result.addRow(from, targets)
        for ((from, middles) in rows) {
            result.addRow(from, (middles.clone() as BitSet).apply { and(other.diagonal) })
            var middle = middles.nextSetBit(0)
            while (middle >= 0) {
                other.rows[middle]?.let { result.addRow(from, it) }
                middle = if (middle == Int.MAX_VALUE) -1 else middles.nextSetBit(middle + 1)
            }
        }
        return result.build()
    }

    private fun sourcesWithin(allowed: BitSet): Boolean {
        if (!coveredBy(diagonal, allowed)) return false
        for (from in rows.keys) if (!allowed[from]) return false
        return true
    }

    private fun targetsWithin(allowed: BitSet): Boolean {
        if (!coveredBy(diagonal, allowed)) return false
        for (targets in rows.values) if (!coveredBy(targets, allowed)) return false
        return true
    }

    /** Allocation-free inclusion; skip whole runs of allowed bits, including dense domains. */
    private fun coveredBy(required: BitSet, allowed: BitSet): Boolean {
        if (required == allowed) return true
        var tag = required.nextSetBit(0)
        while (tag >= 0) {
            if (!allowed[tag]) return false
            val nextGap = allowed.nextClearBit(tag)
            // A BitSet ending in a set Integer.MAX_VALUE bit can overflow the next index.
            if (nextGap < 0) return true
            tag = required.nextSetBit(nextGap)
        }
        return true
    }

    /** Used by Path-style APIs; a same original vertex can still have off-diagonal answers. */
    fun withoutDiagonal(): FiniteRelation {
        if (rows.isEmpty()) return EMPTY
        val result = Builder()
        for ((from, targets) in rows) {
            result.addRow(from, (targets.clone() as BitSet).apply { clear(from) })
        }
        return result.build()
    }

    class Builder {
        private val diagonal = BitSet()
        private val rows = HashMap<Int, BitSet>()

        fun addRow(from: Int, targets: BitSet) {
            require(from >= 0) { "negative relation source" }
            if (!targets.isEmpty) rows.getOrPut(from) { BitSet() }.or(targets)
        }

        fun addDiagonal(tags: BitSet) { diagonal.or(tags) }

        fun build(): FiniteRelation = if (diagonal.isEmpty && rows.isEmpty()) EMPTY
            else FiniteRelation(diagonal, rows)
    }

    companion object {
        val EMPTY = FiniteRelation(BitSet(), emptyMap())

        fun identity(tags: BitSet): FiniteRelation = if (tags.isEmpty) EMPTY
            else FiniteRelation(tags, emptyMap())
    }
}
