package rs.synctube

import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MobileExperienceTest {
    @Test fun notificationsNeverDuckVolume() {
        val groupDuck = Engine.focusOutcome(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, solo = false)
        assertTrue(groupDuck.held)
        assertEquals(1f, groupDuck.factor, 0f)
        assertFalse(groupDuck.pauseSolo)

        val soloDuck = Engine.focusOutcome(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, solo = true)
        assertTrue(soloDuck.held)
        assertEquals(1f, soloDuck.factor, 0f)
        assertFalse(soloDuck.pauseSolo)
    }

    @Test fun fullFocusLossStillMutesOrPausesSolo() {
        val groupLoss = Engine.focusOutcome(AudioManager.AUDIOFOCUS_LOSS, solo = false)
        assertFalse(groupLoss.held)
        assertEquals(0f, groupLoss.factor, 0f)
        assertFalse(groupLoss.pauseSolo)

        val soloLoss = Engine.focusOutcome(AudioManager.AUDIOFOCUS_LOSS, solo = true)
        assertFalse(soloLoss.held)
        assertEquals(0f, soloLoss.factor, 0f)
        assertTrue(soloLoss.pauseSolo)

        val callTransient = Engine.focusOutcome(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, solo = true)
        assertTrue(callTransient.held)
        assertEquals(0f, callTransient.factor, 0f)
        assertFalse(callTransient.pauseSolo)
    }

    @Test fun relativeSeekClampsToTrackBounds() {
        assertEquals(0L, Engine.clampSeek(-5_000L, 180_000L))
        assertEquals(180_000L, Engine.clampSeek(195_000L, 180_000L))
        assertEquals(70_000L, Engine.clampSeek(70_000L, 180_000L))
        assertEquals(25_000L, Engine.clampSeek(25_000L, null))
        assertEquals(0L, Engine.clampSeek(-10_000L, null))
    }
}
