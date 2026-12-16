package org.ucfs.parser.boundary

import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal
import java.util.IdentityHashMap

/** Certify the wrapped D = epsilon | neutral D | open_i D close_i D by inspecting the RSM. */
internal class DyckBoundary(root: RsmState) {
    private val openings = mutableSetOf<ITerminal>()
    private val neutral = mutableSetOf<ITerminal>()
    private val openingFor = mutableMapOf<ITerminal, ITerminal>()
    private val required = IdentityHashMap<RsmState, ITerminal>()
    private val body: RsmState

    init {
        val (entry, finish) = call(root)
        require(finish.isFinish() && entry.isFinal && entry.nonterminalEdgesStorage.isEmpty())
        body = entry
        for ((symbol, afterOpen) in body.terminalEdgesStorage) {
            val label = symbol as ITerminal
            require(label !in neutral && label !in openings)
            val beforeClose = afterBody(afterOpen)
            if (beforeClose.isFinish()) {
                neutral.add(label)
                continue
            }
            require(!beforeClose.isFinal && beforeClose.nonterminalEdgesStorage.isEmpty())
            val close = requireNotNull(beforeClose.terminalEdgesStorage.singleOrNull())
            require(afterBody(close.destinationState).isFinish())
            val terminal = close.symbol as ITerminal
            require(openingFor.put(terminal, label) == null)
            openings.add(label)
            // D is nullable. Only these two slots need one more close in this frame.
            required[afterOpen] = terminal
            required[beforeClose] = terminal
        }
        require(openingFor.keys.none { it in openings || it in neutral })
    }

    private fun call(state: RsmState): Pair<RsmState, RsmState> {
        require(!state.isFinal && state.terminalEdgesStorage.isEmpty())
        val edge = requireNotNull(state.nonterminalEdgesStorage.singleOrNull())
        return (edge.symbol as Nonterminal).startState to edge.destinationState
    }

    private fun afterBody(state: RsmState): RsmState {
        val (target, next) = call(state)
        require(target === body)
        return next
    }

    private fun RsmState.isFinish() = isFinal && outgoingEdges.isEmpty()

    fun checkPrefix(labels: Set<ITerminal>) {
        require(labels.all { it in openings || it in neutral }) { "Expected opening or neutral labels" }
    }

    fun canSupply(close: ITerminal, labels: Set<ITerminal>): Boolean =
        openingFor[close]?.let { it in labels } ?: false

    fun checkSuffix(labels: Set<ITerminal>) {
        require(labels.all { it in openingFor || it in neutral }) { "Expected closing or neutral labels" }
    }

    fun canFinish(state: RsmState, labels: Set<ITerminal>): Boolean =
        required[state]?.let { it in labels } ?: true
}
