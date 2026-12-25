package org.ucfs.parser.preprocess

/** Immutable partial DFA. State and symbol masks use bits 0..62; -1 is a dead transition. */
class FiniteAutomaton(
    val stateCount: Int,
    val symbolCount: Int,
    val initialState: Int,
    val acceptingStates: Long,
    transitions: Array<IntArray>,
) {
    init {
        require(stateCount in 1..63 && symbolCount in 1..63)
        require(initialState in 0 until stateCount)
        require(acceptingStates >= 0 && acceptingStates and stateMask(stateCount).inv() == 0L)
        require(transitions.size == stateCount)
        require(transitions.all { row -> row.size == symbolCount && row.all { it in -1 until stateCount } })
    }
    private val table = Array(stateCount) { transitions[it].copyOf() }
    private val incoming = Array(symbolCount) { LongArray(stateCount) }.also { index ->
        for (q in 0 until stateCount) for (symbol in 0 until symbolCount) {
            val next = table[q][symbol]
            if (next >= 0) index[symbol][next] = index[symbol][next] or (1L shl q)
        }
    }
    fun next(state: Int, symbol: Int): Int = table[state][symbol]
    fun predecessors(state: Int, symbol: Int): Long = incoming[symbol][state]

    private companion object {
        fun stateMask(count: Int): Long = if (count == 63) Long.MAX_VALUE else (1L shl count) - 1
    }
}
