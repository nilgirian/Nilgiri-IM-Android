package net.nilgiri.imclient.raid

import net.nilgiri.imclient.data.game.RaidBannerLedger
import net.nilgiri.imclient.session.ProgressPulse
import net.nilgiri.imclient.ui.screens.AwardStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidProgressPulseTest {
    private fun makeSession() =
        RaidSession("Nilgirian", autoLive = true, logStore = RaidLogStore(), initialRaidId = "raid-awards")

    private fun text(session: RaidSession, line: String) {
        session.receiveInboundForTesting(RaidInbound.Text(RaidTextMessage(type = "text", lines = listOf(line))))
    }

    @Test
    fun backToBackXPLinesRetainBothAwardsInOrder() {
        RaidBannerLedger.shared.setRaidPresented(false)
        val session = makeSession()
        try {
            text(session, "You gain 83 experience points!")
            val first = session.state.value.progressPulse!!
            text(session, "The beastly fido is dead.")
            text(session, "You gain 3 experience points!")
            // The screen may only observe the latest state.
            val latest = session.state.value.progressPulse!!

            assertEquals(listOf("+83 XP!"), first.messages)
            assertTrue(latest.id > first.id)
            val delivered = latest.messagesToShow(0)
            assertEquals(listOf("+83 XP!", "+3 XP!"), delivered)

            var stack = AwardStack()
            for (message in delivered) stack = stack.add(message, 0L)
            assertEquals(listOf("+83 XP!"), stack.entries.map { it.message })
            assertEquals(listOf("+3 XP!"), stack.queued)
            stack = stack.promoteQueued(800L)
            assertEquals(listOf("+83 XP!", "+3 XP!"), stack.entries.map { it.message })

            assertEquals(listOf("+3 XP!"), latest.messagesToShow(first.id))
            // A recreated screen starts at the latest id and replays nothing.
            assertEquals(emptyList<String>(), latest.messagesToShow(latest.id))
        } finally {
            session.shutdown()
        }
    }

    @Test
    fun awardHistoryIsBoundedAndClearedWithThePulse() {
        RaidBannerLedger.shared.setRaidPresented(false)
        val session = makeSession()
        try {
            assertNull(session.state.value.progressPulse)
            for (n in 1..40) text(session, "You gain $n experience points!")
            val latest = session.state.value.progressPulse!!
            assertEquals(32, latest.history.size)
            assertEquals((9..40).map { "+$it XP!" }, latest.messagesToShow(0))

            val next = ProgressPulse.appending(50, listOf("+5 XP!"), null)
            assertEquals(listOf("+5 XP!"), next.messagesToShow(0))
        } finally {
            session.shutdown()
        }
    }
}
