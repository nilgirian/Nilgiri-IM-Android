package net.nilgiri.imclient.data.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidBannerLedgerTest {
    @Test
    fun raidLineProducesBanners() {
        val ledger = RaidBannerLedger()
        assertEquals(listOf("+87 XP!"), ledger.raidShows("You gain 87 experience points!"))
        assertEquals(listOf("LEVEL!"), ledger.raidShows("\u001B[1;33mYou raise a level!\u001B[0m"))
        assertEquals(listOf("YOU ARE DEAD!"), ledger.raidShows("Sorry, you are dead."))
        assertEquals(emptyList<String>(), ledger.raidShows("The beastly fido misses you."))
        assertEquals(emptyList<String>(), ledger.raidShows("You gain 11 hit points."))
    }

    @Test
    fun raidFirstThenImCopyIsSuppressedOnce() {
        val ledger = RaidBannerLedger()
        ledger.setRaidPresented(true)
        ledger.raidShows("You gain 87 experience points!")
        ledger.raidShows("Sorry, you are dead.")
        ledger.setRaidPresented(false)
        assertEquals(emptyList<String>(), ledger.filterImProgress("You gain 87 experience points! <3h 100m 90v>"))
        assertTrue(ledger.suppressImDeath("Sorry, you are dead."))
        // A later identical award in normal play still flashes.
        assertEquals(listOf("+87 XP!"), ledger.filterImProgress("You gain 87 experience points!"))
        assertFalse(ledger.suppressImDeath("Sorry, you are dead."))
    }

    @Test
    fun imFirstWhileRaidOpenIsHeldBack() {
        val ledger = RaidBannerLedger()
        ledger.setRaidPresented(true)
        assertEquals(emptyList<String>(), ledger.filterImProgress("You gain 12 experience points!"))
        assertTrue(ledger.suppressImDeath("You are DEAD!!"))
        assertTrue(ledger.suppressImPromptDeath())
        assertEquals(listOf("+12 XP!"), ledger.raidShows("You gain 12 experience points!"))
        ledger.setRaidPresented(false)
        assertEquals(listOf("+12 XP!"), ledger.filterImProgress("You gain 12 experience points!"))
        assertFalse(ledger.suppressImPromptDeath())
    }

    @Test
    fun normalTextPlayUnaffected() {
        val ledger = RaidBannerLedger()
        assertEquals(listOf("+5 XP!"), ledger.filterImProgress("You gain 5 experience points!"))
        assertFalse(ledger.suppressImDeath("Sorry, you are dead."))
        assertFalse(ledger.suppressImPromptDeath())
    }
}
