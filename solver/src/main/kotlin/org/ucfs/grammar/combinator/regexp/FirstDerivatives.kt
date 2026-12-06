package org.ucfs.grammar.combinator.regexp

import org.ucfs.rsm.symbol.Term

private data class Derivatives(
    val source: Regexp,
    val values: MutableMap<DerivedSymbol, Regexp>,
)
private data class DerivativeWork(
    val expression: Regexp,
    val phase: Int = 0,
    val prefix: Derivatives? = null,
)

/** Own both maps: preserve scalar Alternative order while merging the smaller map. */
private fun mergeDerivatives(
    left: MutableMap<DerivedSymbol, Regexp>, right: MutableMap<DerivedSymbol, Regexp>,
): MutableMap<DerivedSymbol, Regexp> {
    if (left.size >= right.size) {
        for ((symbol, value) in right) {
            left[symbol] = Alternative.makeAlternative(left[symbol] ?: Empty, value)
        }
        return left
    }
    for ((symbol, value) in left) {
        right[symbol] = Alternative.makeAlternative(value, right[symbol] ?: Empty)
    }
    return right
}

private fun concatenateDerivative(head: Regexp, tail: Regexp): Regexp = when (head) {
    Empty -> Empty
    Epsilon -> tail
    else -> Concat(head, tail)
}

/**
 * The same Brzozowski derivatives as [Regexp.derive], computed together.
 *
 * Maps belong to individual syntax occurrences, including when the AST is a
 * DAG. No expression is mutated. Results keep scalar left/right structure;
 * callers retain their own first-symbol order when constructing an RSM.
 * Unknown DerivedSymbol implementations use their own virtual methods.
 */
fun Regexp.firstDerivatives(
    symbols: Set<DerivedSymbol> = getFirstSymbols(),
): Map<DerivedSymbol, Regexp> {
    if (symbols.isEmpty()) return emptyMap()
    val work = ArrayDeque<DerivativeWork>()
    val results = ArrayDeque<Derivatives>()
    work.addLast(DerivativeWork(this))
    while (work.isNotEmpty()) {
        val task = work.removeLast()
        when (val expression = task.expression) {
            Empty -> results.addLast(Derivatives(expression, HashMap()))
            Epsilon -> results.addLast(Derivatives(expression, HashMap()))
            is DerivedSymbol -> {
                val values = HashMap<DerivedSymbol, Regexp>()
                val literal = expression is Term<*> || expression.javaClass == Nt::class.java
                if (literal) {
                    if (expression in symbols) values[expression] = Epsilon
                } else {
                    for (symbol in symbols) values[symbol] = expression.derive(symbol)
                }
                results.addLast(Derivatives(expression, values))
            }
            is Alternative -> {
                if (task.phase == 0) {
                    work.addLast(DerivativeWork(expression, 1))
                    work.addLast(DerivativeWork(expression.right))
                    work.addLast(DerivativeWork(expression.left))
                } else {
                    val right = results.removeLast()
                    val left = results.removeLast()
                    results.addLast(Derivatives(expression,
                        mergeDerivatives(left.values, right.values)))
                }
            }
            is Concat -> when (task.phase) {
                0 -> {
                    work.addLast(DerivativeWork(expression, 1))
                    work.addLast(DerivativeWork(expression.head))
                }
                1 -> {
                    val head = results.removeLast()
                    for ((symbol, value) in head.values) {
                        head.values[symbol] = concatenateDerivative(value, expression.tail)
                    }
                    if (head.source.acceptEpsilon()) {
                        work.addLast(DerivativeWork(expression, 2, head))
                        work.addLast(DerivativeWork(expression.tail))
                    } else {
                        results.addLast(Derivatives(expression, head.values))
                    }
                }
                else -> {
                    val tail = results.removeLast()
                    results.addLast(Derivatives(expression,
                        mergeDerivatives(requireNotNull(task.prefix).values, tail.values)))
                }
            }
            is Many -> {
                if (task.phase == 0) {
                    work.addLast(DerivativeWork(expression, 1))
                    work.addLast(DerivativeWork(expression.exp))
                } else {
                    val inner = results.removeLast()
                    for ((symbol, value) in inner.values) {
                        inner.values[symbol] = when (value) {
                            Empty -> Empty
                            Epsilon -> Many(expression.exp)
                            else -> Concat(value, Many(expression.exp))
                        }
                    }
                    results.addLast(Derivatives(expression, inner.values))
                }
            }
        }
    }
    val answer = results.single().values
    for (symbol in symbols) answer.putIfAbsent(symbol, Empty)
    return answer
}
