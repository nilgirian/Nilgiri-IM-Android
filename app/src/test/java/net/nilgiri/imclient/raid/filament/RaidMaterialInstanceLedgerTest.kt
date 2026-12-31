package net.nilgiri.imclient.raid.filament

import org.junit.Assert.assertEquals
import org.junit.Test

class RaidMaterialInstanceLedgerTest {
    @Test
    fun releasesEveryTrackedInstanceOnceIncludingUnattachedOnes() {
        val ledger = RaidMaterialInstanceLedger<String>()
        // Attached body, plus a box front instance and a wall fade instance that are never attached.
        ledger.track("body")
        ledger.track("unused-front")
        ledger.track("wall-fade")
        val destroyed = mutableListOf<String>()
        ledger.releaseAll { destroyed += it }
        assertEquals(listOf("body", "unused-front", "wall-fade"), destroyed)
        assertEquals(0, ledger.size)

        // A second teardown must not destroy them again.
        ledger.releaseAll { destroyed += it }
        assertEquals(3, destroyed.size)
    }
}
