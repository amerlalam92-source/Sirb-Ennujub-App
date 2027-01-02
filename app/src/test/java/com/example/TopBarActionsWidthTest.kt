package com.example

import com.example.presentation.common.maxTopBarActionsWidthDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TopBarActionsWidthTest {

    @Test
    fun `at 267dp effective width actions cap leaves readable space for title`() {
        val barWidth = 267f
        val maxActions = maxTopBarActionsWidthDp(barWidth)
        assertEquals(120.15f, maxActions, 0.01f)
        val remainingForTitle = barWidth - 8f - 48f - maxActions
        assertTrue("Expected >= 90dp for title, got $remainingForTitle", remainingForTitle >= 90f)
    }

    @Test
    fun `at standard phone width actions cap stays proportional`() {
        assertEquals(162f, maxTopBarActionsWidthDp(360f), 0.01f)
        assertEquals(185.4f, maxTopBarActionsWidthDp(412f), 0.01f)
    }

    @Test
    fun `very narrow or zero widths never collapse below one 48dp button`() {
        assertEquals(48f, maxTopBarActionsWidthDp(0f), 0.01f)
        assertEquals(48f, maxTopBarActionsWidthDp(60f), 0.01f)
        assertEquals(48f, maxTopBarActionsWidthDp(100f), 0.01f)
    }

    @Test
    fun `custom fraction is respected`() {
        assertEquals(100f, maxTopBarActionsWidthDp(250f, maxFraction = 0.4f), 0.01f)
    }
}
