package com.example.readtrace.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestPacerTest {

    @Test
    fun firstCallAndLargeEpochTimestampsNeverOverflowOrSleepForDays() {
        val epoch2026 = 1_798_646_800_000L // 13 位毫秒戳，远超 Int.MAX_VALUE
        assertEquals(0L, RequestPacer.computeDelayMs(epoch2026, 0L, 400L))
        assertEquals(400L, RequestPacer.computeDelayMs(epoch2026, epoch2026, 400L))
        assertEquals(250L, RequestPacer.computeDelayMs(epoch2026 + 150L, epoch2026, 400L))
        assertEquals(0L, RequestPacer.computeDelayMs(epoch2026 + 400L, epoch2026, 400L))
        assertEquals(0L, RequestPacer.computeDelayMs(epoch2026 + 10_000L, epoch2026, 400L))
    }

    @Test
    fun clockRollbackAndInvalidIntervalsReturnZeroDelay() {
        val now = 1_798_646_800_000L
        // 时钟回拨不应触发超长睡眠
        assertEquals(0L, RequestPacer.computeDelayMs(now - 5_000L, now, 300L))
        assertEquals(0L, RequestPacer.computeDelayMs(now, now - 10L, 0L))
        assertEquals(0L, RequestPacer.computeDelayMs(now, now - 10L, -100L))
    }

    @Test
    fun reserveDelaySequenceBoundsSleepToConfiguredInterval() {
        val pacer = RequestPacer(300L)
        val t0 = 1_798_646_800_000L
        assertEquals(0L, pacer.reserveDelayMs(t0))
        val d1 = pacer.reserveDelayMs(t0 + 100L)
        assertEquals(200L, d1)
        val d2 = pacer.reserveDelayMs(t0 + 500L)
        assertEquals(0L, d2)
        val d3 = pacer.reserveDelayMs(t0 + 499L)
        assertTrue("时钟回拨必须返回 0", d3 == 0L)
    }
}
