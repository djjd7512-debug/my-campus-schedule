package com.personal.campus.schedule

import com.personal.campus.schedule.util.WeekMaskUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekMaskUtilsTest {

    @Test
    fun parseContinuousAndSingleWeeks() {
        val m1 = WeekMaskUtils.parseExpression("5-18周")
        assertEquals((5..18).toList(), WeekMaskUtils.toWeekList(m1))
        assertEquals("5-18周", WeekMaskUtils.format(m1))

        val m2 = WeekMaskUtils.parseExpression("16周")
        assertEquals(listOf(16), WeekMaskUtils.toWeekList(m2))
        assertEquals("16周", WeekMaskUtils.format(m2))
    }

    @Test
    fun parseDiscontinuousWeeks() {
        val m1 = WeekMaskUtils.parseExpression("6,10-16周")
        assertEquals(listOf(6, 10, 11, 12, 13, 14, 15, 16), WeekMaskUtils.toWeekList(m1))
        assertEquals("6,10-16周", WeekMaskUtils.format(m1))

        val m2 = WeekMaskUtils.parseExpression("7-15,17-18周")
        assertEquals((7..15).toList() + listOf(17, 18), WeekMaskUtils.toWeekList(m2))
        assertEquals("7-15,17-18周", WeekMaskUtils.format(m2))

        val m3 = WeekMaskUtils.parseExpression("5-8,10-16周")
        assertEquals((5..8).toList() + (10..16).toList(), WeekMaskUtils.toWeekList(m3))
        assertEquals("5-8,10-16周", WeekMaskUtils.format(m3))
    }

    @Test
    fun parseOddAndEvenWeeks() {
        val odd = WeekMaskUtils.parseExpression("1-15周(单)")
        assertEquals(listOf(1, 3, 5, 7, 9, 11, 13, 15), WeekMaskUtils.toWeekList(odd))
        assertEquals("1-15周(单)", WeekMaskUtils.format(odd))

        val even = WeekMaskUtils.parseExpression("2-16双周")
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16), WeekMaskUtils.toWeekList(even))
        assertEquals("2-16周(双)", WeekMaskUtils.format(even))
    }

    @Test
    fun addAndRemoveSingleWeekFromMask() {
        var mask = WeekMaskUtils.fromRange(1, 5)
        assertTrue(WeekMaskUtils.hasWeek(mask, 3))
        mask = WeekMaskUtils.removeWeek(mask, 3)
        assertFalse(WeekMaskUtils.hasWeek(mask, 3))
        assertEquals("1-2,4-5周", WeekMaskUtils.format(mask))
        mask = WeekMaskUtils.addWeek(mask, 8)
        assertEquals("1-2,4-5,8周", WeekMaskUtils.format(mask))
    }
}
