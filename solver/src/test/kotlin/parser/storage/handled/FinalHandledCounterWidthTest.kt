package parser.storage.handled

import org.junit.jupiter.api.Test
import org.ucfs.descriptors.DescriptorsStorage
import org.ucfs.descriptors.FinalHandledKeys
import kotlin.test.assertIs

/** Pins wide aggregate counters without allocating billions of logical keys. */
class FinalHandledCounterWidthTest {
    @Test fun groupedAuthorityUsesWideKeyAndRowCounts() {
        val keys=FinalHandledKeys<Int>()
        assertIs<Long>(keys.size as Any)
        assertIs<Long>(keys.rowCount as Any)
    }
    @Test fun unionAndReportedFactoredCountsAreWideEvenInAnEmptyStore() {
        val storage=DescriptorsStorage<Int>(compact=true)
        assertIs<Long>(storage.handledEntryCount as Any)
        assertIs<Long>(storage.factoredHandledEntryCount as Any)
        assertIs<Long>(storage.factoredHandledRowCount as Any)
    }
}
