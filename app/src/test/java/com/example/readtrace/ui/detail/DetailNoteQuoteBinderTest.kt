package com.example.readtrace.ui.detail

import com.example.readtrace.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test

class DetailNoteQuoteBinderTest {

    @Test
    fun notePositionLabel_formatsPerMediaType() {
        assertEquals("第 12 章 · 终局", DetailNoteQuoteBinder.notePositionLabel("12", "终局", MediaType.BOOK))
        assertEquals("第 3 集 · 雨夜", DetailNoteQuoteBinder.notePositionLabel("3", "雨夜", MediaType.ANIME))
        assertEquals("尾声", DetailNoteQuoteBinder.notePositionLabel("45", "尾声", MediaType.MOVIE))
        assertEquals("", DetailNoteQuoteBinder.notePositionLabel("8", "", MediaType.GAME))
        assertEquals("小王子 · 玫瑰", DetailNoteQuoteBinder.notePositionLabel("小王子", "玫瑰", MediaType.BOOK))
    }
}
