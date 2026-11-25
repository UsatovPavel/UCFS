package org.ucfs.parser

/** Stored recognition continuations and actual union queries, not total JVM memory or path counts. */
data class RelationalReturnGroupStats(
    val groups: Long = 0,
    val labelMemberships: Long = 0,
    val weightPayloadWords: Long = 0,
    val matcherStorageUnits: Long = 0,
    val overflowRecords: Long = 0,
    val regularCallerRecords: Long = 0,
    val historySetQueries: Long = 0,
    val freshSetQueries: Long = 0,
)
