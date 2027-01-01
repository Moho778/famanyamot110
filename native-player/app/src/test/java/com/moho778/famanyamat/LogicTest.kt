package com.moho778.famanyamat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {

    // ---------- پلی‌لیست ----------
    @Test fun addDistinct_removesDuplicatesAndKeepsOrder() {
        assertEquals(listOf("a", "b", "c"), addDistinct(listOf("a", "b"), listOf("b", "c", "c")))
    }

    @Test fun removeItem_removesOnlyThatItem() {
        assertEquals(listOf("a", "c"), removeItem(listOf("a", "b", "c"), "b"))
        assertEquals(listOf("a"), removeItem(listOf("a"), "zzz"))
    }

    @Test fun toggleItem_addsThenRemoves() {
        val once = toggleItem(emptyList(), "x")
        assertEquals(listOf("x"), once)
        assertEquals(emptyList<String>(), toggleItem(once, "x"))
    }

    @Test fun moveItem_movesUpAndDown() {
        val l = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), moveItem(l, "b", -1))
        assertEquals(listOf("a", "c", "b"), moveItem(l, "b", 1))
    }

    @Test fun moveItem_outOfRangeOrUnknownDoesNothing() {
        val l = listOf("a", "b", "c")
        assertEquals(l, moveItem(l, "a", -1))
        assertEquals(l, moveItem(l, "c", 1))
        assertEquals(l, moveItem(l, "nope", 1))
    }

    // ---------- آمار پخش ----------
    @Test fun recordPlay_incrementsAndStampsTime() {
        val s1 = recordPlay(emptyMap(), "a", 100L)
        val s2 = recordPlay(s1, "a", 200L)
        assertEquals(PlayStat(2, 200L), s2["a"])
    }

    @Test fun mostPlayed_sortsByCountThenRecency() {
        val stats = mapOf(
            "a" to PlayStat(3, 10L), "b" to PlayStat(5, 5L),
            "c" to PlayStat(3, 20L), "d" to PlayStat(0, 0L)
        )
        assertEquals(listOf("b", "c", "a"), mostPlayed(stats, 10))
        assertEquals(listOf("b"), mostPlayed(stats, 1))
    }

    @Test fun recentlyPlayed_sortsByLastPlayedDescending() {
        val stats = mapOf("a" to PlayStat(1, 10L), "b" to PlayStat(1, 30L), "c" to PlayStat(1, 20L))
        assertEquals(listOf("b", "c", "a"), recentlyPlayed(stats, 5))
    }

    @Test fun recentlyPlayed_ignoresNeverPlayed() {
        assertEquals(emptyList<String>(), recentlyPlayed(mapOf("a" to PlayStat(0, 0L)), 5))
    }

    // ---------- تایمر خواب ----------
    @Test fun sleepRemaining_roundsUpAndStopsAtZero() {
        assertEquals(0, sleepRemainingMinutes(0L, 1_000L))
        assertEquals(0, sleepRemainingMinutes(1_000L, 1_000L))
        assertEquals(1, sleepRemainingMinutes(1_001L, 1_000L))
        assertEquals(15, sleepRemainingMinutes(15 * 60_000L, 0L))
        assertEquals(15, sleepRemainingMinutes(14 * 60_000L + 1L, 0L))
    }

    // ---------- ادامه‌ی پخش ----------
    @Test fun safeResumePosition_handlesEdges() {
        assertEquals(0L, safeResumePosition(-5L, 100_000L))
        assertEquals(0L, safeResumePosition(99_000L, 100_000L)) // نزدیک پایان آهنگ
        assertEquals(50_000L, safeResumePosition(50_000L, 100_000L))
        assertEquals(50_000L, safeResumePosition(50_000L, 0L))  // مدت نامعلوم
    }

    // ---------- جست‌وجو ----------
    @Test fun matchesQuery_searchesAllFieldsIgnoringCase() {
        assertTrue(matchesQuery("", "x"))
        assertTrue(matchesQuery("Ali", "Song", "ali reza", ""))
        assertTrue(matchesQuery("حسین", "نوحه", "مداح", "یا حسین"))
        assertFalse(matchesQuery("zzz", "Song", "Artist", "Album"))
    }

    // ---------- ویرایش امن تگ ----------
    @Test fun changedField_unchangedReturnsNullSoNothingIsWritten() {
        assertEquals(null, changedField("Song", "Song"))
        assertEquals(null, changedField("Song", "  Song  "))
        assertEquals(null, changedField("", "   "))
    }

    @Test fun changedField_returnsTrimmedNewValue() {
        assertEquals("نوحه‌ی جدید", changedField("قدیمی", "  نوحه‌ی جدید "))
    }

    @Test fun changedField_clearingAFieldIsAnExplicitChange() {
        // کاربر عمداً مقدار موجود را پاک کرده؛ مقدار خالی یعنی حذف تگ
        assertEquals("", changedField("Artist", ""))
    }
}

