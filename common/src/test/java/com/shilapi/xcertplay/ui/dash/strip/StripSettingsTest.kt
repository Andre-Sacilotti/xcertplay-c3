package com.shilapi.xcertplay.ui.dash.strip

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Hidden (swiped away) keeps the strip's area declared, so the swipe back needs no reconnect. */
class StripSettingsTest {
    @After
    fun restore() {
        StripSettings.changeEnabled(true)
        StripSettings.changeHidden(false)
    }

    @Test
    fun hiddenKeepsTheAreaDeclaredButShowsNoStrip() {
        StripSettings.changeEnabled(true)
        StripSettings.changeHidden(true)
        assertEquals(StripSettings.side, StripSettings.declaredSide)
        assertNull(StripSettings.wantedSide)
    }

    @Test
    fun offDeclaresNothing() {
        StripSettings.changeEnabled(false)
        assertNull(StripSettings.declaredSide)
        assertNull(StripSettings.wantedSide)
    }

    @Test
    fun turningItOnBringsItBack() {
        StripSettings.changeHidden(true)
        StripSettings.changeEnabled(false)
        StripSettings.changeEnabled(true)
        assertFalse(StripSettings.hidden)
        assertEquals(StripSettings.side, StripSettings.wantedSide)
    }
}
