package org.ucfs.parser.recognition

/** Bounded positive witnesses for (end value, control value, physical history ordinal). */
internal class AcceptedColumnCache(
    columnCount: Int = 64,
    ownerSlots: Int = 1024,
    private val maxGeneration: Int = Int.MAX_VALUE,
    private val maxVersion: Long = Long.MAX_VALUE,
) {
    init {
        require(columnCount > 0 && columnCount and (columnCount - 1) == 0)
        require(ownerSlots >= 4 && ownerSlots and (ownerSlots - 1) == 0)
        require(maxGeneration > 0 && maxVersion > 0)
    }

    internal class Column(
        ownerSlots: Int, private val maxGeneration: Int, private val maxVersion: Long,
    ) {
        private val slots = LongArray(ownerSlots)
        private val bucketMask = ownerSlots / 4 - 1
        private var generation = 0
        private var victim = 0
        var version = 0L
            private set
        var exhausted = false
            private set
        var end: Any? = null
            private set
        var control: Any? = null
            private set

        fun select(end: Any, control: Any): Boolean {
            if (exhausted) return false
            if (version == maxVersion) {
                exhausted = true
                slots.fill(0L)
                this.end = null
                this.control = null
                return false
            }
            version++
            if (generation == maxGeneration) {
                slots.fill(0L)
                generation = 1
            } else generation++
            this.end = end
            this.control = control
            return true
        }

        fun contains(owner: Int, expectedVersion: Long): Boolean {
            if (owner <= 0 || exhausted || version != expectedVersion) return false
            val tag = (generation.toLong() shl 32) or owner.toLong()
            val base = (spread(owner) and bucketMask) * 4
            repeat(4) { if (slots[base + it] == tag) return true }
            return false
        }

        fun remember(owner: Int, expectedVersion: Long) {
            if (owner <= 0 || exhausted || version != expectedVersion) return
            val tag = (generation.toLong() shl 32) or owner.toLong()
            val base = (spread(owner) and bucketMask) * 4
            repeat(4) {
                val old = slots[base + it]
                if (old == tag) return
                if ((old ushr 32).toInt() != generation) {
                    slots[base + it] = tag
                    return
                }
            }
            slots[base + (victim++ and 3)] = tag
        }
    }

    private val columns = arrayOfNulls<Column>(columnCount)
    private val ownerSlots = ownerSlots
    private var resolving = false
    private var lastEnd: Any? = null
    private var lastControl: Any? = null
    private var lastColumn: Column? = null
    private var lastVersion = 0L
    var replacements = 0L
        private set

    fun column(end: Any, control: Any): Column? {
        // User equality/hash may reenter the parser. Such an inner lookup must
        // use the authoritative row and must not mutate the key being resolved.
        if (resolving) return null
        val last = lastColumn
        if (end === lastEnd && control === lastControl && last != null &&
            !last.exhausted && last.version == lastVersion) return last
        resolving = true
        try {
            val index = spread(31 * end.hashCode() + control.hashCode()) and (columns.size - 1)
            val column = columns[index] ?: Column(ownerSlots, maxGeneration, maxVersion).also {
                columns[index] = it
            }
            if (column.exhausted) return null
            if (column.end != end || column.control != control) {
                if (column.version != 0L) replacements++
                if (!column.select(end, control)) return null
            }
            lastEnd = end
            lastControl = control
            lastColumn = column
            lastVersion = column.version
            return column
        } finally {
            resolving = false
        }
    }

    private companion object {
        fun spread(value: Int): Int {
            var hash = value
            hash = (hash xor (hash ushr 16)) * 0x85ebca6b.toInt()
            hash = (hash xor (hash ushr 13)) * 0xc2b2ae35.toInt()
            return hash xor (hash ushr 16)
        }
    }
}
