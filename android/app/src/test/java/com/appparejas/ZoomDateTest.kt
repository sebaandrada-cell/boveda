package com.appparejas

import org.junit.Assert.*
import org.junit.Test

class ZoomDateTest {
    @Test fun scaleIsClamped() {
        assertEquals(1f, Zoom.scale(1f, 0.2f), 0f)
        assertEquals(1.5f, Zoom.scale(1f, 1.5f), 0f)
        assertEquals(5f, Zoom.scale(4f, 3f), 0f)
    }

    @Test fun noPanAtScaleOne() {
        assertEquals(0f, Zoom.pan(80f, 1f, 1000f), 0f)
    }

    @Test fun panLimitedToImageEdges() {
        // a escala 2 sobre 1000px se puede mover como mucho 500px a cada lado
        assertEquals(500f, Zoom.pan(900f, 2f, 1000f), 0f)
        assertEquals(-500f, Zoom.pan(-900f, 2f, 1000f), 0f)
        assertEquals(120f, Zoom.pan(120f, 2f, 1000f), 0f)
    }

    @Test fun doubleTapTogglesZoom() {
        assertEquals(2.5f, Zoom.doubleTap(1f), 0f)
        assertEquals(1f, Zoom.doubleTap(2.5f), 0f)
    }

    @Test fun calendarMillisToDigits() {
        // 1990-03-07 00:00 UTC
        assertEquals("07031990", Dates.digitsFromUtcMillis(636_768_000_000L))
    }

    @Test fun adultCheckMatchesCalendarBounds() {
        // el calendario no debe permitir fechas futuras ni menores de 18
        val now = 1_760_400_000_000L // 2025-10-14
        assertTrue(Dates.isSelectable(636_768_000_000L, now))
        assertFalse(Dates.isSelectable(now + 86_400_000L, now))
    }
}
