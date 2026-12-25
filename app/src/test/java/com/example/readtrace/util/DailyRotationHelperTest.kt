package com.example.readtrace.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyRotationHelperTest {

    @Test
    fun `rotateForToday returns same order on repeated calls within same day`() {
        val items = listOf("甲", "乙", "丙", "丁", "戊")
        val first = DailyRotationHelper.rotateForToday(items)
        val second = DailyRotationHelper.rotateForToday(items)
        assertEquals(first, second)
        assertEquals(items.toSet(), first.toSet())
    }

    @Test
    fun `rotateForToday with distinct offsets produces rotated views`() {
        val items = listOf("a", "b", "c", "d", "e")
        val r0 = DailyRotationHelper.rotateForToday(items, offset = 0)
        val r1 = DailyRotationHelper.rotateForToday(items, offset = 1)
        assertEquals(items.size, r1.size)
        assertNotEquals(r0.first(), r1.first())
        assertEquals(r0[1], r1[0])
    }

    @Test
    fun `rotateForToday handles negative offset via floorMod`() {
        val items = listOf(1, 2, 3, 4)
        val neg = DailyRotationHelper.rotateForToday(items, offset = -1)
        val pos = DailyRotationHelper.rotateForToday(items, offset = 3)
        assertEquals(pos, neg)
    }

    @Test
    fun `rotateForToday returns empty and singleton lists untouched`() {
        assertTrue(DailyRotationHelper.rotateForToday(emptyList<String>()).isEmpty())
        assertEquals(listOf("唯一"), DailyRotationHelper.rotateForToday(listOf("唯一")))
        assertEquals(listOf("唯一"), DailyRotationHelper.rotateForToday(listOf("唯一"), offset = 7))
    }

    @Test
    fun `pickToday handles empty singleton and offsets consistently`() {
        assertNull(DailyRotationHelper.pickToday(emptyList<String>()))
        assertEquals("单品", DailyRotationHelper.pickToday(listOf("单品"), offset = 5))

        val items = listOf("one", "two", "three", "four")
        assertEquals(DailyRotationHelper.rotateForToday(items, 0).first(), DailyRotationHelper.pickToday(items, 0))
        assertEquals(DailyRotationHelper.rotateForToday(items, 2).first(), DailyRotationHelper.pickToday(items, 2))
    }

    @Test
    fun `todayKey uses iso yyyy-MM-dd format`() {
        val key = DailyRotationHelper.todayKey()
        assertTrue("Expected yyyy-MM-dd format, got '$key'", Regex("""^\d{4}-\d{2}-\d{2}$""").matches(key))
    }
}
