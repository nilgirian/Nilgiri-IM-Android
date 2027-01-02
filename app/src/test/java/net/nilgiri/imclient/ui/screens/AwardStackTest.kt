package net.nilgiri.imclient.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwardStackTest {
    @Test
    fun newAwardPushesPreviousUpAndFadesIt() {
        val stack = AwardStack().add("+10 XP!", 0L).add("LEVEL!", 1_000L)
        assertEquals(listOf("+10 XP!", "LEVEL!"), stack.entries.map { it.message })
        assertEquals(listOf(1, 0), stack.entries.map { it.lift })
        assertEquals(listOf(true, false), stack.entries.map { it.fading })
    }

    @Test
    fun rapidChainKeepsOnlyThreeNewest() {
        var stack = AwardStack()
        for (n in 1..5) stack = stack.add("+$n XP!", n * 1_000L)
        assertEquals(listOf("+3 XP!", "+4 XP!", "+5 XP!"), stack.entries.map { it.message })
        assertEquals(listOf(2, 1, 0), stack.entries.map { it.lift })
        stack = stack.remove(stack.entries[0].id)
        assertEquals(2, stack.entries.size)
        stack = stack.beginFade(stack.entries.last().id)
        assertTrue(stack.entries.last().fading)
        assertEquals(0, stack.entries.last().lift)
    }

    @Test
    fun awardsWaitWhileDeathIsShowing() {
        var stack = AwardStack().add("+10 XP!", 0L).beginDeath().add("+20 XP!", 100L)
        assertTrue(stack.entries.isEmpty())
        assertTrue(stack.deathActive)
        assertEquals(listOf("+10 XP!", "+20 XP!"), stack.waiting)
        stack = stack.endDeath(5_000L)
        assertFalse(stack.deathActive)
        assertTrue(stack.waiting.isEmpty())
        // Released together: the first takes the center, the second waits its turn.
        assertEquals(listOf("+10 XP!"), stack.entries.map { it.message })
        assertEquals(listOf("+20 XP!"), stack.queued)
        stack = stack.promoteQueued(5_800L)
        assertEquals(listOf("+10 XP!", "+20 XP!"), stack.entries.map { it.message })
        assertEquals(listOf(1, 0), stack.entries.map { it.lift })
    }

    @Test
    fun sameInstantAwardsKeepFirstPrimaryForMinimumTime() {
        val t = 100_000L
        var stack = AwardStack().add("+83 XP!", t).add("+3 XP!", t)
        assertEquals(listOf("+83 XP!"), stack.entries.map { it.message })
        assertEquals("+83 XP!", stack.primary?.message)
        assertFalse(stack.entries.first().fading)
        assertEquals(listOf("+3 XP!"), stack.queued)

        stack = stack.promoteQueued(t + 790)
        assertEquals("+83 XP!", stack.primary?.message)
        assertEquals(400L, stack.timeUntilPromotionMs(t + 400))

        stack = stack.promoteQueued(t + 800)
        assertEquals(listOf("+83 XP!", "+3 XP!"), stack.entries.map { it.message })
        assertEquals(listOf(1, 0), stack.entries.map { it.lift })
        assertEquals(listOf(true, false), stack.entries.map { it.fading })
        assertTrue(stack.entries[0].id != stack.entries[1].id)
        assertTrue(stack.queued.isEmpty())
        assertEquals(null, stack.timeUntilPromotionMs(t + 800))
    }

    @Test
    fun queuedAwardsPromoteInOrderEachWithMinimumTime() {
        var stack = AwardStack()
        for (m in listOf("+1 XP!", "+2 XP!", "+3 XP!")) stack = stack.add(m, 0L)
        assertEquals("+1 XP!", stack.primary?.message)
        assertEquals(listOf("+2 XP!", "+3 XP!"), stack.queued)
        stack = stack.promoteQueued(800L)
        assertEquals(listOf("+1 XP!", "+2 XP!"), stack.entries.map { it.message })
        stack = stack.promoteQueued(1_000L)
        assertEquals("+2 XP!", stack.primary?.message)
        stack = stack.promoteQueued(1_600L)
        assertEquals(listOf("+1 XP!", "+2 XP!", "+3 XP!"), stack.entries.map { it.message })
        assertEquals(listOf(2, 1, 0), stack.entries.map { it.lift })
    }

    @Test
    fun deathKeepsQueuedAwardsAndReleasesThemInOrder() {
        var stack = AwardStack().add("+83 XP!", 0L).add("+3 XP!", 0L).beginDeath()
        assertTrue(stack.entries.isEmpty())
        assertTrue(stack.queued.isEmpty())
        assertEquals(listOf("+83 XP!", "+3 XP!"), stack.waiting)
        stack = stack.add("LEVEL!", 200L)
        assertEquals(listOf("+83 XP!", "+3 XP!", "LEVEL!"), stack.waiting)
        stack = stack.endDeath(3_000L)
        assertEquals("+83 XP!", stack.primary?.message)
        assertEquals(listOf("+3 XP!", "LEVEL!"), stack.queued)
        stack = stack.promoteQueued(3_500L)
        assertEquals("+83 XP!", stack.primary?.message)
        stack = stack.promoteQueued(3_800L)
        assertEquals("+3 XP!", stack.primary?.message)
    }
}
