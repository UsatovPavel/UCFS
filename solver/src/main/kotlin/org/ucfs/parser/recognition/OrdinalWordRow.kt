package org.ucfs.parser.recognition

import java.util.ConcurrentModificationException

/**
 * Active-cache charge model for compressed references/alignment16 in the goal
 * configuration. Process limits are enforced separately; these are not heap samples.
 */
internal class OrdinalCacheBudget(val limitBytes: Long) {
    init { require(limitBytes >= 0) }
    var currentBytes = 0L
        private set
    var peakBytes = 0L
        private set

    fun reserve(bytes: Long): Boolean {
        require(bytes >= 0)
        if (bytes > limitBytes - currentBytes) return false
        currentBytes += bytes
        peakBytes = maxOf(peakBytes, currentBytes)
        return true
    }

    fun release(bytes: Long) {
        require(bytes >= 0 && bytes <= currentBytes)
        currentBytes -= bytes
    }
}

/**
 * Exact sparse words of nonnegative ordinals. No generic vertex is canonicalized
 * here; the completion interner remains the authority for original objects.
 */
internal class OrdinalWordRow private constructor(private val budget: OrdinalCacheBudget) {
    enum class AddResult { Added, Present, Refused }

    private var keys = EMPTY_KEYS
    private var words = EMPTY_WORDS
    private var version = 0L
    private var closed = false
    var retainedBytes = ROW_BYTES
        private set
    var entryCount = 0
        private set
    var wordCount = 0
        private set
    var differenceWordProbes = 0L
        private set

    fun contains(ordinal: Int): Boolean {
        checkOpen(); require(ordinal >= 0)
        val key = (ordinal ushr 6) + 1
        return wordBits(key) and (1L shl (ordinal and 63)) != 0L
    }

    fun add(ordinal: Int): AddResult {
        checkOpen(); require(ordinal >= 0)
        val key = (ordinal ushr 6) + 1
        val bit = 1L shl (ordinal and 63)
        var slot = if (keys.isEmpty()) 0 else locate(key, keys)
        if (keys.isNotEmpty() && keys[slot] != 0 && words[slot] and bit != 0L) return AddResult.Present
        check(version != Long.MAX_VALUE) { "ordinal row version exhausted" }
        check(entryCount != Int.MAX_VALUE) { "ordinal row endpoint capacity exhausted" }
        if (keys.isEmpty() || (keys[slot] == 0 && wordCount + 1 > keys.size - keys.size / 4)) {
            if (!grow()) return AddResult.Refused
            slot = locate(key, keys)
        }
        if (keys[slot] == 0) {
            keys[slot] = key
            wordCount++
        }
        words[slot] = words[slot] or bit
        entryCount++
        version++
        return AddResult.Added
    }

    fun forEach(visit: (Int) -> Unit) {
        checkOpen()
        val expectedVersion = version
        val snapshotKeys = keys
        val snapshotWords = words
        for (i in snapshotKeys.indices) {
            checkVersion(expectedVersion)
            if (snapshotKeys[i] == 0) continue
            val base = (snapshotKeys[i] - 1) shl 6
            var bits = snapshotWords[i]
            while (bits != 0L) {
                checkVersion(expectedVersion)
                visit(base + java.lang.Long.numberOfTrailingZeros(bits))
                checkVersion(expectedVersion)
                bits = bits and (bits - 1)
            }
        }
        checkVersion(expectedVersion)
    }

    fun forEachNotIn(other: OrdinalWordRow, visit: (Int) -> Unit) {
        checkOpen(); other.checkOpen()
        val expectedVersion = version
        val otherVersion = other.version
        val snapshotKeys = keys
        val snapshotWords = words
        for (i in snapshotKeys.indices) {
            checkVersion(expectedVersion); other.checkVersion(otherVersion)
            val key = snapshotKeys[i]
            if (key == 0) continue
            differenceWordProbes++
            var bits = snapshotWords[i] and other.wordBits(key).inv()
            val base = (key - 1) shl 6
            while (bits != 0L) {
                checkVersion(expectedVersion); other.checkVersion(otherVersion)
                visit(base + java.lang.Long.numberOfTrailingZeros(bits))
                checkVersion(expectedVersion); other.checkVersion(otherVersion)
                bits = bits and (bits - 1)
            }
        }
        checkVersion(expectedVersion); other.checkVersion(otherVersion)
    }

    fun close() {
        if (closed) return
        closed = true
        version++
        keys = EMPTY_KEYS; words = EMPTY_WORDS
        budget.release(retainedBytes)
        retainedBytes = 0
    }

    private fun wordBits(key: Int): Long {
        if (keys.isEmpty()) return 0
        val slot = locate(key, keys)
        return if (keys[slot] == key) words[slot] else 0
    }

    private fun grow(): Boolean {
        // All Int ordinals have at most2^25 distinct word IDs; this capacity
        // already accommodates that universe below the75%load threshold.
        if (keys.size >= 1 shl 26) return false
        val capacity = if (keys.isEmpty()) 4 else keys.size * 2
        val replacementBytes = arrayBytes(capacity)
        // Reserve BOTH old and replacement arrays, including the transient peak.
        if (!budget.reserve(replacementBytes)) return false
        var installed = false
        try {
            val nextKeys = IntArray(capacity)
            val nextWords = LongArray(capacity)
            for (i in keys.indices) {
                val key = keys[i]
                if (key == 0) continue
                val slot = locate(key, nextKeys)
                nextKeys[slot] = key; nextWords[slot] = words[i]
            }
            val oldBytes = arrayBytes(keys.size)
            keys = nextKeys; words = nextWords
            installed = true
            retainedBytes += replacementBytes - oldBytes
            budget.release(oldBytes)
            return true
        } finally {
            if (!installed) budget.release(replacementBytes)
        }
    }

    private fun checkOpen() = check(!closed) { "closed ordinal word row" }
    private fun checkVersion(expected: Long) {
        if (closed || version != expected) throw ConcurrentModificationException()
    }

    companion object {
        private const val ROW_BYTES = 64L
        private val EMPTY_KEYS = IntArray(0)
        private val EMPTY_WORDS = LongArray(0)
        fun create(budget: OrdinalCacheBudget): OrdinalWordRow? {
            if (!budget.reserve(ROW_BYTES)) return null
            try {
                return OrdinalWordRow(budget)
            } catch (failure: Throwable) {
                budget.release(ROW_BYTES)
                throw failure
            }
        }
        private fun arrayBytes(capacity: Int) = if (capacity == 0) 0L else 32L + 12L * capacity
        private fun locate(key: Int, table: IntArray): Int {
            var hash = key * 0x9e3779b9.toInt()
            hash = hash xor (hash ushr 16)
            var slot = hash and (table.size - 1)
            while (table[slot] != 0 && table[slot] != key) slot = (slot + 1) and (table.size - 1)
            return slot
        }
    }
}
