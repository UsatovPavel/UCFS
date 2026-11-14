package org.ucfs.grammar.combinator.regexp


sealed interface Regexp {
    /*
    Based on Brzozowski derivative
     */
    fun derive(symbol: DerivedSymbol): Regexp

    /*
     Does the expression accept an epsilon
     */
    fun acceptEpsilon(): Boolean {
        return when (this) {
            is Empty -> false
            is Epsilon -> true
            is DerivedSymbol -> false
            is Concat -> head.acceptEpsilon() && tail.acceptEpsilon()
            is Alternative -> left.acceptEpsilon() || right.acceptEpsilon()
            is Many -> true
        }
    }

    fun getAlphabet(): Set<DerivedSymbol> {
        val alphabet = LinkedHashSet<DerivedSymbol>()
        val pending = ArrayDeque<Regexp>()
        pending.addLast(this)
        while (pending.isNotEmpty()) {
            when (val expression = pending.removeLast()) {
                is Empty, is Epsilon -> Unit
                is DerivedSymbol -> alphabet.add(expression)
                is Concat -> {
                    pending.addLast(expression.tail)
                    pending.addLast(expression.head)
                }
                is Alternative -> {
                    pending.addLast(expression.right)
                    pending.addLast(expression.left)
                }
                is Many -> pending.addLast(expression.exp)
            }
        }
        return alphabet
    }

    /** Symbols that can start a word accepted by this expression, in source order. */
    fun getFirstSymbols(): Set<DerivedSymbol> {
        val first = LinkedHashSet<DerivedSymbol>()
        val pending = ArrayDeque<Regexp>()
        pending.addLast(this)
        while (pending.isNotEmpty()) {
            when (val expression = pending.removeLast()) {
                is Empty, is Epsilon -> Unit
                is DerivedSymbol -> first.add(expression)
                is Concat -> {
                    if (expression.head.acceptEpsilon()) pending.addLast(expression.tail)
                    pending.addLast(expression.head)
                }
                is Alternative -> {
                    pending.addLast(expression.right)
                    pending.addLast(expression.left)
                }
                is Many -> pending.addLast(expression.exp)
            }
        }
        return first
    }
}

data object Epsilon : Regexp {
    override fun derive(symbol: DerivedSymbol): Regexp = Empty
}

/*
    Regular expression that does not accept any input string.
 */
data object Empty : Regexp {
    override fun derive(symbol: DerivedSymbol): Regexp = this
}

