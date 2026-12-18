package com.cmhr.box.core

import org.junit.Assert.*
import org.junit.Test

class GeoReminderTest {
    private val day = 86_400_000L
    private val now = 20 * day

    @Test fun waitsForThreeFullDaysAndValidMetadata() {
        assertFalse(GeoReminder.due(now, 0, 0))
        assertFalse(GeoReminder.due(now, now + day, 0))
        assertFalse(GeoReminder.due(now, now - 3 * day + 1, 0))
        assertTrue(GeoReminder.due(now, now - 3 * day, 0))
    }

    @Test fun suppressesRepeatPromptsAcrossRestartsAndAfterSuccess() {
        assertFalse(GeoReminder.due(now, now - 4 * day, now - day + 1))
        assertTrue(GeoReminder.due(now, now - 4 * day, now - day))
        assertTrue(GeoReminder.due(now, now - 4 * day, now + day))
        assertFalse(GeoReminder.due(now, now - day, now - 2 * day))
    }
}
