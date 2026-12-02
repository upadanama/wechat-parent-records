package com.jz.chatshot.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeparatorPosTest {

    private val screenWidth = 1240

    @Test
    fun centeredWeekdaySeparator() {
        assertTrue(SeparatorPos.isCentered(537, 703, screenWidth))
    }

    @Test
    fun centeredTimeSeparator() {
        assertTrue(SeparatorPos.isCentered(575, 665, screenWidth))
    }

    @Test
    fun leftAlignedOtherBubble() {
        assertFalse(SeparatorPos.isCentered(186, 706, screenWidth))
    }

    @Test
    fun rightAlignedSelfBubble() {
        assertFalse(SeparatorPos.isCentered(810, 1054, screenWidth))
    }

    @Test
    fun rightAlignedShortSelfBubble() {
        assertFalse(SeparatorPos.isCentered(900, 1054, screenWidth))
    }

    @Test
    fun tooWideIsNotSeparator() {
        assertFalse(SeparatorPos.isCentered(100, 1140, screenWidth))
    }

    @Test
    fun zeroOrNegativeWidthIsNotSeparator() {
        assertFalse(SeparatorPos.isCentered(500, 500, screenWidth))
        assertFalse(SeparatorPos.isCentered(500, 400, screenWidth))
    }

    @Test
    fun unknownScreenWidthDoesNotFilter() {
        assertTrue(SeparatorPos.isCentered(0, 0, 0))
        assertTrue(SeparatorPos.isCentered(100, 1140, 0))
    }
}
