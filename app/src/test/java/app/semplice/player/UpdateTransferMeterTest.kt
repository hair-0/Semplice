package app.semplice.player

import app.semplice.player.updates.TransferEstimate
import app.semplice.player.updates.UpdateTransferMeter
import org.junit.Assert.*
import org.junit.Test

class UpdateTransferMeterTest {
    @Test fun resumedBytesAreExcludedAndShortBurstsAreSmoothed() {
        val meter = UpdateTransferMeter(16_001)
        assertNull(meter.sample(10_000, 123))
        assertNull(meter.sample(10_990, 1_122))
        val first = TransferEstimate(1_000, 6, 1_123)
        assertEquals(first, meter.sample(11_000, 1_123))
        assertEquals(first, meter.sample(11_080, 1_130))
        assertEquals(TransferEstimate(2_000, 2, 2_123), meter.sample(14_000, 2_123))
        assertNull(meter.sample(16_001, 2_143))
    }

    @Test fun staleSpeedsExpireEvenWithoutProgressAndStartFreshWhenTrafficResumes() {
        val meter = UpdateTransferMeter(10_000)
        meter.sample(0, 1_000)
        val first = requireNotNull(meter.sample(1_000, 2_000))
        assertEquals(5_000L, first.visibleFor(2_000))
        assertEquals(1L, first.visibleFor(6_999))
        assertEquals(0L, first.visibleFor(7_000))
        assertEquals(0L, first.visibleFor(1_000))
        assertEquals(first, meter.sample(1_000, 6_999))
        assertNull(meter.sample(2_000, 7_000))
        assertEquals(TransferEstimate(2_000, 3, 8_000), meter.sample(4_000, 8_000))
    }

    @Test fun offsetOrClockResetStartsANewInterval() {
        val meter = UpdateTransferMeter(20_000)
        meter.sample(15_000, 0)
        assertNotNull(meter.sample(16_000, 1_000))
        assertNull(meter.sample(0, 1_010))
        assertEquals(TransferEstimate(500, 39, 2_010), meter.sample(500, 2_010))
        assertNull(meter.sample(600, 1_000))
        assertEquals(TransferEstimate(400, 48, 2_000), meter.sample(1_000, 2_000))
    }
}
