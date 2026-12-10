package io.github.ottershelf.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class StarsTest {

    @Test
    fun fills() {
        assertEquals(listOf(1f, 1f, 1f, 0.5f, 0f), Stars.fills(3.5))
        assertEquals(listOf(1f, 1f, 1f, 1f, 1f), Stars.fills(5.0))
        assertEquals(listOf(0f, 0f, 0f, 0f, 0f), Stars.fills(null))
        assertEquals(listOf(0.5f, 0f, 0f, 0f, 0f), Stars.fills(0.5))
        assertEquals(listOf(1f, 1f, 1f, 1f, 1f), Stars.fills(9.0))
    }

    @Test
    fun aTapOnAStarsFirstHalfGivesTheHalfBelow() {
        assertEquals(3.5, Stars.tapped(4, firstHalf = true, halves = true), 0.0)
        assertEquals(4.0, Stars.tapped(4, firstHalf = false, halves = true), 0.0)
        assertEquals(0.5, Stars.tapped(1, firstHalf = true, halves = true), 0.0)
        assertEquals(4.0, Stars.tapped(4, firstHalf = true, halves = false), 0.0)
    }

    @Test
    fun labels() {
        assertEquals("4", Stars.label(4.0))
        assertEquals("3.5", Stars.label(3.5))
    }
}
