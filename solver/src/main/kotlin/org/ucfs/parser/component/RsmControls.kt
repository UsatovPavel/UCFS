package org.ucfs.parser.component

import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Nonterminal
import java.util.Collections
import java.util.IdentityHashMap

/** Null means distinct physical controls collide under the parser's value equality. */
internal fun uniqueRsmCallEntries(root: RsmState): Set<RsmState>? {
    val visited = Collections.newSetFromMap(IdentityHashMap<RsmState, Boolean>())
    val entries = Collections.newSetFromMap(IdentityHashMap<RsmState, Boolean>())
    val structural = HashMap<RsmState, RsmState>()
    val pending = ArrayDeque<RsmState>(); pending.add(root)
    while (pending.isNotEmpty()) {
        val state = pending.removeLast()
        if (!visited.add(state)) continue
        val same = structural.putIfAbsent(state, state)
        if (same != null && same !== state) return null
        for (edge in state.terminalEdgesStorage) pending.add(edge.destinationState)
        for (edge in state.nonterminalEdgesStorage) {
            pending.add(edge.destinationState)
            val entry = (edge.symbol as Nonterminal).startState
            entries.add(entry); pending.add(entry)
        }
    }
    return entries
}
