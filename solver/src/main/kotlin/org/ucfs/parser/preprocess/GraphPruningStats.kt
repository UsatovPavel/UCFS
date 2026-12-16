package org.ucfs.parser.preprocess

/** Counts projected topology/classes, not actual labels, JVM bytes or type-pair relations. */
data class GraphPruningStats(
    val inputVertices: Int,
    val inputEdges: Int,
    val activeVertices: Int,
    val keptEdges: Int,
    val inputLoopClasses: Long,
    val keptLoopClasses: Long,
    val forwardConfigurations: Long,
    val backwardConfigurations: Long,
    val nanos: Long,
)
