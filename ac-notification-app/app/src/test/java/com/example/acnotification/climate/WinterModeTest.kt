package com.example.acnotification.climate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WinterModeTest {

    private fun plan(
        manualOn: Boolean = false,
        auto: Boolean = false,
        behavior: String? = WinterMode.BEHAVIOR_HEAT,
        month: Int = 7,
    ) = WinterMode.plan(manualOn, auto, behavior, winterTemp = 25, summerTemp = 21, month = month)

    @Test
    fun offMeansSummerCooling() {
        val p = plan()
        assertFalse(p.winter)
        assertTrue(p.notifyOnArrival)
        assertEquals("cool", p.mode)
        assertEquals(21, p.targetTemp)
    }

    @Test
    fun heatingUsesHeatAtWinterTemperature() {
        val p = plan(manualOn = true)
        assertTrue(p.heating)
        assertTrue(p.notifyOnArrival)
        assertEquals("heat", p.mode)
        assertEquals(25, p.targetTemp)
    }

    @Test
    fun noNotificationSilencesArrivalAndKeepsSummerControls() {
        val p = plan(manualOn = true, behavior = WinterMode.BEHAVIOR_SILENT)
        assertTrue(p.winter)
        assertFalse(p.heating)
        assertFalse(p.notifyOnArrival)
        assertEquals("cool", p.mode)
        assertEquals(21, p.targetTemp)
    }

    @Test
    fun autoFollowsTheCalendarAndOverridesTheSwitch() {
        assertTrue(plan(auto = true, month = 1).winter)
        assertTrue(plan(auto = true, month = 11).winter)
        assertFalse(plan(auto = true, month = 4).winter)
        assertFalse(plan(manualOn = true, auto = true, month = 7).winter)
    }

    @Test
    fun unknownBehaviorFallsBackToHeating() {
        assertEquals(WinterMode.BEHAVIOR_HEAT, plan(manualOn = true, behavior = null).behavior)
        assertEquals(WinterMode.BEHAVIOR_HEAT, plan(manualOn = true, behavior = "bogus").behavior)
    }

    @Test
    fun temperatureIsClampedToTheAcRange() {
        val p = WinterMode.plan(true, false, WinterMode.BEHAVIOR_HEAT, winterTemp = 40, summerTemp = 22, month = 1)
        assertEquals(WinterMode.MAX_TEMP, p.targetTemp)
    }

    @Test
    fun detectsServersThatIgnoreHeat() {
        assertTrue(WinterMode.serverIgnoredHeat("heat", """{"success": true, "ac_on": true}"""))
        assertTrue(WinterMode.serverIgnoredHeat("heat", """{"success": true, "mode": "cool"}"""))
        assertFalse(WinterMode.serverIgnoredHeat("heat", """{"success": true, "mode": "heat"}"""))
        assertFalse(WinterMode.serverIgnoredHeat("cool", """{"success": true}"""))
    }
}
