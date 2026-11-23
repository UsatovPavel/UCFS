package org.ucfs.parser

import org.ucfs.gss.GssNode
import org.ucfs.input.DefaultTerminalSetMatcher
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalSetInputGraph
import org.ucfs.input.TerminalSetMatcher
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import java.util.ArrayDeque

/** Compact GLL return delivery; the ordinary descriptor worklist executes successors. */
internal class DeferredReturnGroups<V, L : ILabel>(
    private val input: IInputGraph<V, L>,
    private val send: (GssNode<V>, RsmState, V) -> Unit,
) {
    private data class Key<V>(val caller: GssNode<V>, val destination: RsmState)
    private class Node<V>(callee: GssNode<V>, oldEnds: ((GssNode<V>, (V) -> Unit) -> Unit)?) {
        val ends = HashSet<V>().apply {
            if (oldEnds == null) callee.popped.forEach { add(it.inputTo) }
            else oldEnds(callee) { add(it) }
        }
        val groups = HashMap<Key<V>, Group<V>>()
    }
    private class Group<V>(val node: Node<V>, val key: Key<V>, val matcher: TerminalSetMatcher<V>) {
        var allEnds = false
        var queued = false
        val pendingEnds = HashSet<V>()
    }
    private val nodes = HashMap<GssNode<V>, Node<V>>()
    private val queue = ArrayDeque<Group<V>>()
    internal var oldEnds: ((GssNode<V>, (V) -> Unit) -> Unit)? = null
    private var groupCount = 0L
    private var terminalCount = 0L
    private var endCount = 0L
    val hasPending: Boolean get() = queue.isNotEmpty()

    internal fun retentionSummary(): String =
        "return_nodes=${nodes.size};return_groups=$groupCount;return_terminals=$terminalCount;return_ends=$endCount;pending_groups=${queue.size}"

    fun isEligible(state: RsmState): Boolean = !state.isFinal &&
        state.nonterminalEdgesStorage.isEmpty() && state.terminalEdgesStorage.size == 1 &&
        state.terminalEdgesStorage.single().symbol is ITerminal

    private fun matcher(): TerminalSetMatcher<V> {
        @Suppress("UNCHECKED_CAST")
        val provider = input as? ITerminalSetInputGraph<V, L>
        return provider?.newTerminalSetMatcher() ?: DefaultTerminalSetMatcher(input)
    }
    private fun schedule(group: Group<V>) {
        if (!group.queued) { group.queued = true; queue.addLast(group) }
    }
    fun add(callee: GssNode<V>, caller: GssNode<V>, returnState: RsmState) {
        require(isEligible(returnState))
        val edge = returnState.terminalEdgesStorage.single()
        val node = nodes.getOrPut(callee) { Node(callee, oldEnds).also { endCount += it.ends.size } }
        val key = Key(caller, edge.destinationState)
        val group = node.groups.getOrPut(key) { Group(node, key, matcher()).also { groupCount++ } }
        if (group.matcher.add(edge.symbol as ITerminal)) {
            terminalCount++
            group.allEnds = true
            group.pendingEnds.clear()
            schedule(group)
        }
    }
    /** Called after the normal GSS has stored the completion and delivered ordinary edges. */
    fun popped(callee: GssNode<V>, end: V) {
        val node = nodes[callee] ?: return
        if (!node.ends.add(end)) return
        endCount++
        for (group in node.groups.values) {
            if (!group.allEnds) group.pendingEnds.add(end)
            schedule(group)
        }
    }
    /** True means a task was processed, including a task producing no successor. */
    fun flushOne(): Boolean {
        val group = queue.pollFirst() ?: return false
        group.queued = false
        val ends = if (group.allEnds) group.node.ends else group.pendingEnds
        val targets = HashSet<V>()
        for (end in ends) targets.addAll(group.matcher.targets(end))
        group.allEnds = false
        group.pendingEnds.clear()
        // Union across the entire flush: DescriptorsStorage does not deduplicate pending entries.
        for (target in targets) send(group.key.caller, group.key.destination, target)
        return true
    }
}
