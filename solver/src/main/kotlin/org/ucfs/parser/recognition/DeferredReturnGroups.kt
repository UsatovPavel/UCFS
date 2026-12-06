package org.ucfs.parser.recognition

import org.ucfs.gss.GssNode
import org.ucfs.input.DefaultTerminalSetMatcher
import org.ucfs.input.IInputGraph
import org.ucfs.input.ILabel
import org.ucfs.input.ITerminalSetInputGraph
import org.ucfs.input.TerminalSetMatcher
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import java.util.ArrayDeque
import java.util.ConcurrentModificationException
import java.util.Collections
import java.util.IdentityHashMap

/** Compact GLL return delivery; the ordinary descriptor worklist executes successors. */
internal class DeferredReturnGroups<V, L : ILabel>(
    private val input: IInputGraph<V, L>,
    private val send: (GssNode<V>, RsmState, V) -> Unit,
) {
    private data class Key<V>(val caller: GssNode<V>, val destination: RsmState)
    private class Node<V>(
        private val initialOwner: GssNode<V>,
        oldEnds: ((GssNode<V>, (V) -> Unit) -> Unit)?,
        source: RecognitionCompletions<V>?,
        cursorMode: Boolean,
    ) {
        private var replay = source?.replayView(initialOwner)
        private var notified = replay?.size ?: 0
        private var owned = if (replay == null) HashSet<V>().apply {
            if (oldEnds == null) initialOwner.popped.forEach { add(it.inputTo) }
            else oldEnds(initialOwner) { add(it) }
        } else null
        private var version = 0L
        private var cursorEnds = if (cursorMode) ArrayList(checkNotNull(owned)) else null
        var epoch = 0L
            private set
        val isShared: Boolean get() = replay != null
        val size: Int get() = owned?.size ?: notified

        fun forEachEnd(visit: (V) -> Unit) {
            owned?.let { it.forEach(visit); return }
            val view = checkNotNull(replay)
            val count = notified
            val expectedVersion = version
            repeat(count) { index ->
                if (version != expectedVersion) throw ConcurrentModificationException()
                visit(view.at(index))
                // A final reentrant visit has no next iterator probe. Do not
                // clear a newly requeued all-ends task after that mutation.
                if (version != expectedVersion) throw ConcurrentModificationException()
            }
        }

        /** Capture a notified prefix; callbacks cannot silently extend or retire it. */
        fun forEachCursorEnd(from: Int, visit: (V) -> Unit): Int {
            val values = checkNotNull(cursorEnds)
            val limit = values.size
            check(from in 0..limit)
            val expectedVersion = version
            for (index in from until limit) {
                if (version != expectedVersion) throw ConcurrentModificationException()
                visit(values[index])
                if (version != expectedVersion) throw ConcurrentModificationException()
            }
            return limit
        }

        fun add(owner: GssNode<V>, end: V): Boolean {
            val view = replay
            if (view != null) {
                if (owner === initialOwner) {
                    if (view.size == notified + 1 && view.lastMatches(end)) {
                        notified++
                        version++
                        return true
                    }
                    if (view.size == notified && view.lastMatches(end)) return false
                }
                // A duplicate notification is not a mutation and must not close
                // a view which an active flush is still reading.
                if (view.containsPrefix(notified, end)) return false
                // A value alias or an out-of-order/direct event must not import
                // other unnotified source records. Preserve exactly the old prefix.
                val snapshot = HashSet<V>()
                repeat(notified) { snapshot.add(view.at(it)) }
                owned = snapshot
                view.close()
                replay = null
                notified = 0
            }
            val added = owned!!.add(end)
            if (added) {
                cursorEnds?.add(end)
                version++
            }
            return added
        }
        val groups = HashMap<Key<V>, Group<V>>()

        fun retireEnds() {
            check(replay == null) { "borrowed completion logs cannot be retired" }
            if (cursorEnds != null) {
                check(epoch != Long.MAX_VALUE) { "return cursor epoch exhausted" }
                cursorEnds = ArrayList()
                epoch++
            }
            owned = HashSet()
            version++
        }
    }
    private class Group<V>(val node: Node<V>, val key: Key<V>, val matcher: TerminalSetMatcher<V>, cursorMode: Boolean) {
        var allEnds = false
        var queued = false
        val pendingEnds = if (cursorMode) null else HashSet<V>()
        var nextEnd = 0
        var epoch = 0L
        var terminalRevision = 0L
    }
    private val nodes = HashMap<GssNode<V>, Node<V>>()
    private val queue = ArrayDeque<Group<V>>()
    internal var oldEnds: ((GssNode<V>, (V) -> Unit) -> Unit)? = null
    private var sharedSource: (() -> RecognitionCompletions<V>?)? = null
    private var sharedProvider: ((GssNode<V>, (V) -> Unit) -> Unit)? = null
    private var sharedNodeCount = 0L
    private var sharedEndCount = 0L
    private var groupCount = 0L
    private var terminalCount = 0L
    private var endCount = 0L
    private var cursorMode = false
    private var flushDepth = 0
    private var mutationDepth = 0
    private var epochTouched: MutableSet<Node<V>>? = null
    private fun touch(node: Node<V>) {
        epochTouched?.add(node)
    }
    val hasPending: Boolean get() = queue.isNotEmpty()
    internal val retainedEndCount: Long get() = endCount
    internal val cursorsEnabled: Boolean get() = cursorMode

    internal fun enableEpochRetirement(useCursors: Boolean = java.lang.Boolean.getBoolean("ucfs.gll.return-log-cursors")) {
        check(nodes.isEmpty() && sharedSource == null)
        check(flushDepth == 0 && mutationDepth == 0) { "cannot configure active return delivery" }
        cursorMode = useCursors
        epochTouched = Collections.newSetFromMap(IdentityHashMap())
    }

    /** Keep persistent caller/matcher registrations; only fully delivered ends expire. */
    internal fun retireCompletedEnds() {
        check(!cursorMode || (flushDepth == 0 && mutationDepth == 0)) { "cannot retire active return delivery" }
        check(queue.isEmpty() && sharedSource == null)
        val touched = checkNotNull(epochTouched)
        for (node in touched) {
            endCount -= node.size
            node.retireEnds()
        }
        touched.clear()
    }

    internal fun retentionSummary(): String =
        "return_nodes=${nodes.size};return_groups=$groupCount;return_terminals=$terminalCount;return_ends=$endCount;" +
            "return_shared_nodes=$sharedNodeCount;return_borrowed_ends=$sharedEndCount;return_owned_end_entries=${endCount-sharedEndCount};" +
            "pending_groups=${queue.size};return_cursor_mode=$cursorMode;return_cursor_log_entries=${if (cursorMode) endCount else 0}"

    /** Only the explicit recognition-history provider may use a replay view. */
    internal fun shareHistories(source: () -> RecognitionCompletions<V>?) {
        check(nodes.isEmpty()) { "shared histories must be configured before return nodes" }
        check(!cursorMode) { "return cursors require owned epoch histories" }
        val provider: (GssNode<V>, (V) -> Unit) -> Unit = { owner, visit ->
            val history = source()
            if (history == null) owner.popped.forEach { visit(it.inputTo) }
            else history.forEach(owner, visit)
        }
        oldEnds = provider
        sharedProvider = provider
        sharedSource = source
    }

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
    private inline fun cursorMutation(action: () -> Unit) {
        if (!cursorMode) { action(); return }
        check(mutationDepth == 0) { "recursive return cursor mutation" }
        mutationDepth++
        try { action() } finally { mutationDepth-- }
    }

    fun add(callee: GssNode<V>, caller: GssNode<V>, returnState: RsmState) =
        cursorMutation { addGroup(callee, caller, returnState) }

    private fun addGroup(callee: GssNode<V>, caller: GssNode<V>, returnState: RsmState) {
        require(isEligible(returnState))
        val edge = returnState.terminalEdgesStorage.single()
        val node = nodes.getOrPut(callee) {
            val shared = sharedSource != null && oldEnds === sharedProvider
            val source = if (shared) sharedSource!!.invoke() else null
            // The chosen null source means the legacy popped list. Do not
            // evaluate a stateful provider again through the wrapper.
            val initialEnds = if (shared) null else oldEnds
            Node(callee, initialEnds, source, cursorMode).also {
                endCount += it.size
                if (it.size > 0) touch(it)
                if (it.isShared) { sharedNodeCount++; sharedEndCount += it.size }
            }
        }
        val key = Key(caller, edge.destinationState)
        val group = node.groups.getOrPut(key) { Group(node, key, matcher(), cursorMode).also { groupCount++ } }
        if (group.matcher.add(edge.symbol as ITerminal)) {
            terminalCount++
            if (cursorMode) {
                check(group.terminalRevision != Long.MAX_VALUE) { "return matcher revision exhausted" }
                group.terminalRevision++
            }
            group.allEnds = true
            group.pendingEnds?.clear()
            schedule(group)
        }
    }
    /** Called after the normal GSS has stored the completion and delivered ordinary edges. */
    fun popped(callee: GssNode<V>, end: V) = cursorMutation { recordPop(callee, end) }

    private fun recordPop(callee: GssNode<V>, end: V) {
        val node = nodes[callee] ?: return
        val wasShared = node.isShared
        val oldSize = node.size
        val added = node.add(callee, end)
        if (wasShared && !node.isShared) {
            sharedNodeCount--
            sharedEndCount -= oldSize
        }
        if (!added) return
        touch(node)
        endCount++
        if (node.isShared) sharedEndCount++
        for (group in node.groups.values) {
            if (!group.allEnds) group.pendingEnds?.add(end)
            schedule(group)
        }
    }
    /** True means a task was processed, including a task producing no successor. */
    fun flushOne(): Boolean {
        check(!cursorMode || (flushDepth == 0 && mutationDepth == 0)) { "recursive return cursor flush" }
        val group = queue.pollFirst() ?: return false
        group.queued = false
        if (cursorMode) return flushCursorGroup(group)
        val targets = HashSet<V>()
        if (group.allEnds) group.node.forEachEnd { end -> targets.addAll(group.matcher.targets(end)) }
        else for (end in checkNotNull(group.pendingEnds)) targets.addAll(group.matcher.targets(end))
        group.allEnds = false
        checkNotNull(group.pendingEnds).clear()
        // Union across the entire flush: DescriptorsStorage does not deduplicate pending entries.
        for (target in targets) send(group.key.caller, group.key.destination, target)
        return true
    }

    /** Acknowledge the captured prefix only; callbacks may have queued later work. */
    private fun flushCursorGroup(group: Group<V>): Boolean {
        flushDepth++
        try {
            val epoch = group.node.epoch
            val revision = group.terminalRevision
            val from = if (group.allEnds || group.epoch != epoch) 0 else group.nextEnd
            val targets = HashSet<V>()
            val limit = group.node.forEachCursorEnd(from) { end -> targets.addAll(group.matcher.targets(end)) }
            for (target in targets) send(group.key.caller, group.key.destination, target)
            group.nextEnd = limit
            group.epoch = epoch
            if (group.terminalRevision == revision) group.allEnds = false
            return true
        } catch (failure: Exception) {
            // Collection/send did not complete: retain the old acknowledgement.
            schedule(group)
            throw failure
        } finally {
            flushDepth--
        }
    }
}
