package com.example.readtrace.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun `parses standard two-digit millisecond timestamps`() {
        val lrc = """
            [00:12.34]第一行歌词
            [01:05.80]第二行歌词
        """.trimIndent()

        val entries = LrcParser.parse(lrc)
        assertEquals(2, entries.size)
        assertEquals(LyricEntry(12_340L, "第一行歌词"), entries[0])
        assertEquals(LyricEntry(65_800L, "第二行歌词"), entries[1])
    }

    @Test
    fun `parses one-digit and three-digit fractional milliseconds accurately`() {
        val lrc = """
            [00:01.5]十分之一秒
            [00:02.123]千分之一秒
            [00:03]无毫秒后缀
        """.trimIndent()

        val entries = LrcParser.parse(lrc)
        assertEquals(3, entries.size)
        assertEquals(1_500L, entries[0].timeMs)
        assertEquals(2_123L, entries[1].timeMs)
        assertEquals(3_000L, entries[2].timeMs)
    }

    @Test
    fun `expands repeated timestamps on a single lyric line and sorts chronologically`() {
        val lrc = """
            [02:10.00][00:20.00]副歌重复句
            [00:40.00]间奏后的句子
        """.trimIndent()

        val entries = LrcParser.parse(lrc)
        assertEquals(3, entries.size)
        assertEquals(LyricEntry(20_000L, "副歌重复句"), entries[0])
        assertEquals(LyricEntry(40_000L, "间奏后的句子"), entries[1])
        assertEquals(LyricEntry(130_000L, "副歌重复句"), entries[2])
    }

    @Test
    fun `filters metadata header lines case-insensitively`() {
        val lrc = """
            [ti:夜曲]
            [AR:周杰伦]
            [al:十一月的萧邦]
            [by:ReadTrace]
            [offset:0]
            [length:03:46]
            [00:05.00]一群嗜血的蚂蚁
        """.trimIndent()

        val entries = LrcParser.parse(lrc)
        assertEquals(1, entries.size)
        assertEquals(LyricEntry(5_000L, "一群嗜血的蚂蚁"), entries[0])
    }

    @Test
    fun `ignores blank lines corrupt lines and empty lyric payloads`() {
        val lrc = """

            not a timestamp line
            [99:aa.bb]坏时间戳
            [00:10.00]   
            [00:15.20]  保留有效文本  
        """.trimIndent()

        val entries = LrcParser.parse(lrc)
        assertEquals(1, entries.size)
        assertEquals(LyricEntry(15_200L, "保留有效文本"), entries[0])
    }

    @Test
    fun `returns empty list for null or blank input`() {
        assertTrue(LrcParser.parse(null).isEmpty())
        assertTrue(LrcParser.parse("").isEmpty())
        assertTrue(LrcParser.parse("   \n\t  ").isEmpty())
    }

    @Test
    fun `preserves duplicate exact timestamps for same moment`() {
        val lrc = """
            [00:10.00]原唱
            [00:10.00]翻译
        """.trimIndent()

        val entries = LrcParser.parse(lrc)
        assertEquals(2, entries.size)
        assertEquals(10_000L, entries[0].timeMs)
        assertEquals(10_000L, entries[1].timeMs)
    }

    @Test
    fun `binary search lookup boundaries align with sorted parsed entries`() {
        val entries = LrcParser.parse(
            """
            [00:10.00]A
            [00:20.00]B
            [00:30.00]C
            """.trimIndent(),
        )
        fun activeIndexAt(positionMs: Long): Int {
            var lo = 0
            var hi = entries.lastIndex
            var ans = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (entries[mid].timeMs <= positionMs) {
                    ans = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return ans
        }

        assertEquals(-1, activeIndexAt(0L))
        assertEquals(-1, activeIndexAt(9_999L))
        assertEquals(0, activeIndexAt(10_000L))
        assertEquals(0, activeIndexAt(19_999L))
        assertEquals(1, activeIndexAt(20_000L))
        assertEquals(2, activeIndexAt(30_000L))
        assertEquals(2, activeIndexAt(99_999L))
    }
}
