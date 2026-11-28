package org.ucfs.descriptors

/** An append-only hash table that returns the stored equal object without per-entry map nodes. */
internal class OpenAddressingInterner<T : Any>(initialCapacity: Int = 16) {
    private var slots: Array<Any?> = arrayOfNulls(capacity(initialCapacity))

    var size: Int = 0
        private set

    @Suppress("UNCHECKED_CAST")
    fun intern(value: T): T {
        var index = locate(value)
        val stored = slots[index]
        if (stored != null) return stored as T
        if (size + 1 > slots.size - slots.size / 4) {
            grow()
            index = locate(value)
        }
        slots[index] = value
        size++
        return value
    }

    fun contains(value: T): Boolean = slots[locate(value)] != null

    /** Nonmutating lookup of the actually stored equal object. */
    @Suppress("UNCHECKED_CAST")
    fun find(value: T): T? = slots[locate(value)] as T?

    /** Visit stored values without allocating an entry wrapper for each key. */
    @Suppress("UNCHECKED_CAST")
    fun forEach(visit: (T) -> Unit) {
        for (stored in slots) if (stored != null) visit(stored as T)
    }

    fun add(value: T): Boolean {
        var index = locate(value)
        if (slots[index] != null) return false
        if (size + 1 > slots.size - slots.size / 4) {
            grow()
            index = locate(value)
        }
        slots[index] = value
        size++
        return true
    }

    private fun locate(value: T): Int {
        val table = slots
        val mask = table.size - 1
        // Spread correlated structured hashes before selecting power-of-two slots.
        // Equal hashes stay equal; equality still resolves actual collisions.
        var hash = value.hashCode()
        hash = (hash xor (hash ushr 16)) * 0x85ebca6b.toInt()
        hash = (hash xor (hash ushr 13)) * 0xc2b2ae35.toInt()
        hash = hash xor (hash ushr 16)
        var index = hash and mask
        while (true) {
            val stored = table[index]
            if (stored == null || stored == value) return index
            index = (index + 1) and mask
        }
    }

    private fun grow() {
        require(slots.size < 1 shl 30) { "open addressing table is too large" }
        val old = slots
        slots = arrayOfNulls(old.size * 2)
        for (value in old) {
            if (value == null) continue
            @Suppress("UNCHECKED_CAST")
            value as T
            slots[locate(value)] = value
        }
    }

    private fun capacity(requested: Int): Int {
        require(requested > 0 && requested <= 1 shl 30)
        var capacity = 4
        while (capacity < requested) capacity *= 2
        return capacity
    }
}
