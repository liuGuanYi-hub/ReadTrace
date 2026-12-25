package com.example.readtrace.util

import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinSearchHelperTest {

    private val threeBody = Book(
        title = "三体",
        author = "刘慈欣",
        category = "科幻文学",
        tags = listOf("硬科幻", "宇宙"),
        mediaType = MediaType.BOOK,
    )

    private val persona5 = Book(
        title = "Persona 5 Royal / 女神异闻录5皇家版",
        author = "Atlus",
        category = "JRPG",
        tags = listOf("回合制", "都市"),
        mediaType = MediaType.GAME,
    )

    @Test
    fun `empty or blank query matches every book`() {
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, ""))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "   "))
    }

    @Test
    fun `matches direct chinese title author and category substrings`() {
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "三体"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "刘慈"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "科幻"))
        assertFalse(PinyinSearchHelper.matchesBook(threeBody, "百年孤独"))
    }

    @Test
    fun `matches chinese title acronym via special pinyin map`() {
        assertEquals("st", PinyinSearchHelper.getPinyinAcronym("三体"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "st"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "ST"))
    }

    @Test
    fun `matches chinese author acronym`() {
        assertEquals("lcx", PinyinSearchHelper.getPinyinAcronym("刘慈欣"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "lcx"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "cx"))
    }

    @Test
    fun `matches mixed english and digit queries case-insensitively`() {
        assertTrue(PinyinSearchHelper.matchesBook(persona5, "persona"))
        assertTrue(PinyinSearchHelper.matchesBook(persona5, "ROYAL"))
        assertTrue(PinyinSearchHelper.matchesBook(persona5, "nsywl5"))
    }

    @Test
    fun `matches tags by raw text and acronym`() {
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "宇宙"))
        assertTrue(PinyinSearchHelper.matchesBook(threeBody, "ykh"))
        assertFalse(PinyinSearchHelper.matchesBook(persona5, "ykh"))
    }

    @Test
    fun `special symbols are stripped in acronym generation and do not crash`() {
        assertEquals("p5r", PinyinSearchHelper.getPinyinAcronym("P-5·R! / ()"))
        assertFalse(PinyinSearchHelper.matchesBook(threeBody, "@#$%^&*"))
    }

    @Test
    fun `handles gbk table initials for common unmapped chinese characters`() {
        assertEquals("mysjz", PinyinSearchHelper.getPinyinAcronym("明月松间照"))
        assertEquals("bngd", PinyinSearchHelper.getPinyinAcronym("百年孤独"))
    }
}
