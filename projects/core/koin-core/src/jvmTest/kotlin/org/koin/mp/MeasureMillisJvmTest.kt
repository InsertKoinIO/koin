package org.koin.mp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MeasureMillisJvmTest {

    @Test
    fun a_block_of_about_twenty_milliseconds_measures_in_milliseconds() {
        val durationMs = measureMillis { Thread.sleep(20) }

        assertTrue(durationMs >= 19.0 && durationMs < 2_000.0, "measured $durationMs")
    }

    @Test
    fun the_duration_keeps_microsecond_precision() {
        val durationMs = measureMillis { Thread.sleep(1) }

        val microseconds = durationMs * 1000
        assertEquals(Math.rint(microseconds), microseconds, absoluteTolerance = 0.001, "measured $durationMs")
    }
}
