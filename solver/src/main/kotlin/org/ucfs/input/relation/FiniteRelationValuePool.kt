package org.ucfs.input.relation

/** Bounds describe this cache's owned relation payload, not the parser's complete retained heap. */
data class RelationValuePoolStats(
    val retainedEntries: Int = 0,
    val retainedPayloadWords: Long = 0,
    val hits: Long = 0,
    val misses: Long = 0,
    val bypassed: Long = 0,
)

/**
 * Parse-local sharing of exact immutable values. Saturation only bypasses caching: it never drops
 * pairs or changes the candidate. Keys use full relation equality, including hash collisions.
 * A separate cumulative 65,536-row limit bounds map metadata hidden by shared target bitmaps.
 */
internal class FiniteRelationValuePool(
    private val maxEntries: Int = 4096,
    private val maxPayloadWords: Long = 131072,
) {
    private val values = HashMap<FiniteRelation, FiniteRelation>()
    private var words = 0L
    private var storedRows = 0L
    private val maxStoredRows = 65_536L
    private var hits = 0L
    private var misses = 0L
    private var bypassed = 0L

    init {
        require(maxEntries >= 0) { "negative relation value cache entry limit" }
        require(maxPayloadWords >= 0) { "negative relation value cache payload limit" }
    }

    fun intern(value: FiniteRelation): FiniteRelation {
        if (value.isEmpty) return FiniteRelation.EMPTY
        values[value]?.let { hits++; return it }
        misses++
        if (values.size >= maxEntries || value.payloadWords > maxPayloadWords - words ||
            value.storedRowCount.toLong() > maxStoredRows - storedRows) {
            bypassed++
            return value
        }
        values[value] = value
        words += value.payloadWords
        storedRows += value.storedRowCount
        return value
    }

    fun snapshot(): RelationValuePoolStats =
        RelationValuePoolStats(values.size, words, hits, misses, bypassed)
}
