package com.privatednsguard

import com.privatednsguard.monitor.SnoozeClockValidator
import org.junit.Assert.assertEquals
import org.junit.Test

class SnoozeClockValidatorTest {

    @Test
    fun sameBootValidSnooze_usesMonotonicElapsedRealtime() {
        val nowWall = 1_700_000_000_000L
        val nowElapsed = 500_000L
        val durationMs = 10 * 60 * 1000L

        val remaining = SnoozeClockValidator.computeRemainingSnoozeSeconds(
            savedUntilWallMs = nowWall + durationMs,
            savedUntilElapsedMs = nowElapsed + durationMs,
            savedBootCount = 5,
            currentWallMs = nowWall - 86_400_000L * 365L, // User rolled clock back 1 year!
            currentElapsedMs = nowElapsed + 60_000L,      // Only 1 real minute elapsed
            currentBootCount = 5
        )

        assertEquals(9 * 60L, remaining)
    }

    @Test
    fun sameBootExpiredSnooze_returnsZeroEvenIfWallClockRolledBack() {
        val nowWall = 1_700_000_000_000L
        val nowElapsed = 500_000L
        val durationMs = 10 * 60 * 1000L

        val remaining = SnoozeClockValidator.computeRemainingSnoozeSeconds(
            savedUntilWallMs = nowWall + durationMs,
            savedUntilElapsedMs = nowElapsed + durationMs,
            savedBootCount = 5,
            currentWallMs = nowWall - 3_600_000L,         // Wall clock rolled back 1 hour
            currentElapsedMs = nowElapsed + durationMs + 1000L, // Real elapsed time expired
            currentBootCount = 5
        )

        assertEquals(0L, remaining)
    }

    @Test
    fun acrossRebootClockRollbackBeyondMax_isRejected() {
        val nowWall = 1_700_000_000_000L
        val durationMs = 15 * 60 * 1000L

        val remaining = SnoozeClockValidator.computeRemainingSnoozeSeconds(
            savedUntilWallMs = nowWall + durationMs,
            savedUntilElapsedMs = 900_000L,
            savedBootCount = 5,
            currentWallMs = nowWall - 60 * 60 * 1000L, // Rolled back 1 hour after reboot -> 75 min remaining (> 30m max)
            currentElapsedMs = 30_000L,
            currentBootCount = 6
        )

        assertEquals(0L, remaining)
    }

    @Test
    fun acrossRebootLegitimateRemainingSnooze_isHonored() {
        val nowWall = 1_700_000_000_000L
        val durationMs = 15 * 60 * 1000L

        val remaining = SnoozeClockValidator.computeRemainingSnoozeSeconds(
            savedUntilWallMs = nowWall + durationMs,
            savedUntilElapsedMs = 900_000L,
            savedBootCount = 5,
            currentWallMs = nowWall + 5 * 60 * 1000L, // 5 real mins passed across reboot -> 10 mins left
            currentElapsedMs = 30_000L,
            currentBootCount = 6
        )

        assertEquals(10 * 60L, remaining)
    }
}
