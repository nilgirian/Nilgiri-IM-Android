package net.nilgiri.imclient.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwardStackTest {
    @Test
    fun newAwardPushesPreviousUpAndFadesIt() {
        val stack = AwardStack().add("+10 XP!").add("LEVEL!")
        assertEquals(listOf("+10 XP!", "LEVEL!"), stack.entries.map { it.message })
        assertEquals(listOf(1, 0), stack.entries.map { it.lift })
        assertEquals(listOf(true, false), stack.entries.map { it.fading })
    }

    @Test
    fun rapidChainKeepsOnlyThreeNewest() {
        var stack = AwardStack()
        for (n in 1..5) stack = stack.add("+$n XP!")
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
        var stack = AwardStack().add("+10 XP!").beginDeath().add("+20 XP!")
        assertTrue(stack.entries.isEmpty())
        assertTrue(stack.deathActive)
        assertEquals(listOf("+10 XP!", "+20 XP!"), stack.waiting)
        stack = stack.endDeath()
        assertFalse(stack.deathActive)
        assertTrue(stack.waiting.isEmpty())
        assertEquals(listOf("+10 XP!", "+20 XP!"), stack.entries.map { it.message })
        assertEquals(listOf(1, 0), stack.entries.map { it.lift })
    }
}
