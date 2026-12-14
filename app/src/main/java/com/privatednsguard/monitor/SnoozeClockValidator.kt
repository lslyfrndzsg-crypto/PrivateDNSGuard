package com.privatednsguard.monitor

/**
 * Prevents wall-clock tampering (e.g., rolling the device date backwards during a snooze)
 * from extending protection snooze beyond the allowed 30-minute maximum.
 */
object SnoozeClockValidator {

    const val MAX_SNOOZE_MINUTES = 30
    const val MAX_SNOOZE_MS = MAX_SNOOZE_MINUTES * 60 * 1000L

    /**
     * Computes remaining snooze seconds safely.
     *
     * - On the same boot (elapsedRealtime valid): trusts monotonic elapsedRealtime, immune to clock changes.
     * - Across a reboot (or legacy snooze without elapsedRealtime): falls back to wall clock,
     *   but rejects any remaining time > MAX_SNOOZE_MS as clock rollback tampering.
     */
    fun computeRemainingSnoozeSeconds(
        savedUntilWallMs: Long,
        savedUntilElapsedMs: Long,
        savedBootCount: Int,
        currentWallMs: Long,
        currentElapsedMs: Long,
        currentBootCount: Int
    ): Long {
        if (savedUntilWallMs <= 0L && savedUntilElapsedMs <= 0L) {
            return 0L
        }

        val sameBoot = savedBootCount >= 0 &&
                currentBootCount >= 0 &&
                savedBootCount == currentBootCount &&
                savedUntilElapsedMs > 0L

        val remainingMs = if (sameBoot) {
            val elapsedRemaining = savedUntilElapsedMs - currentElapsedMs
            if (elapsedRemaining <= 0L || elapsedRemaining > MAX_SNOOZE_MS) {
                0L
            } else {
                elapsedRemaining
            }
        } else {
            val wallRemaining = savedUntilWallMs - currentWallMs
            if (wallRemaining <= 0L || wallRemaining > MAX_SNOOZE_MS) {
                // Expired or clock was rolled backwards past the maximum allowed snooze window
                0L
            } else {
                wallRemaining
            }
        }

        return remainingMs / 1000L
    }
}
