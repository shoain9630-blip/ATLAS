package com.example.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Test

class AtlasNotificationsTest {
    @Test
    fun missionChannelIdIsStable() {
        assertEquals("atlas_mission_updates", AtlasNotifications.MISSION_CHANNEL_ID)
    }
}
