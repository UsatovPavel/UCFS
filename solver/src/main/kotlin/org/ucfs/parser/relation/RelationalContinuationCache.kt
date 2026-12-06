package org.ucfs.parser.relation

/**
 * Bounded parse-local memo of a fixed input/control predicate. Direct-map collisions replace
 * entries; the full pair is always checked before reusing either a positive or negative result.
 * Zero is an ordinary key, and false is an ordinary answer, separate from an unoccupied cell.
 */
internal class RelationalContinuationCache(capacity: Int = 1 shl 18) {
    init {
        require(capacity >= 0 && (capacity == 0 || capacity and (capacity - 1) == 0))
    }
    private val keys = LongArray(capacity)
    private val answers = ByteArray(capacity)
    private val mask = capacity - 1

    internal inline fun allows(state: Int, position: Int, compute: () -> Boolean): Boolean {
        require(state >= 0 && position >= 0)
        if (answers.isEmpty()) return compute()
        val key = (state.toLong() shl 32) or position.toLong()
        var hash = key
        hash = (hash xor (hash ushr 33)) * 0xff51afd7ed558ccdUL.toLong()
        hash = (hash xor (hash ushr 33)) * 0xc4ceb9fe1a85ec53UL.toLong()
        hash = hash xor (hash ushr 33)
        val at = hash.toInt() and mask
        val answer = answers[at].toInt()
        if (answer != 0 && keys[at] == key) return answer == 1
        val allowed = compute()
        keys[at] = key
        answers[at] = if (allowed) 1 else 2
        return allowed
    }
}
