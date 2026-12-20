package io.droiddns.app

import android.os.BatteryManager
import org.junit.Assert.*
import org.junit.Test

class BatteryCareTest {
    @Test fun ordinaryChargePauseShowsAdviceAndRealWarningsTakePriority() {
        val paused = BatteryReading(percent = 80, present = true, status = BatteryManager.BATTERY_STATUS_NOT_CHARGING)
        assertTrue(paused.showChargeAdvice(40))
        assertTrue(paused.copy(status = BatteryManager.BATTERY_STATUS_DISCHARGING).showChargeAdvice(40))
        assertFalse(paused.copy(temperatureTenths = 400).showChargeAdvice(40))
        assertFalse(paused.copy(health = BatteryManager.BATTERY_HEALTH_DEAD).showChargeAdvice(40))
        assertFalse(paused.copy(low = true).showChargeAdvice(40))
        assertFalse(paused.copy(present = false).showChargeAdvice(40))
    }

    @Test fun scalesAndroidLevelsWithoutOverflowOrInventedReadings() {
        assertEquals(80, BatteryCare.percentage(8, 10))
        assertEquals(0, BatteryCare.percentage(0, 100))
        assertEquals(100, BatteryCare.percentage(Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(BatteryCare.percentage(-1, 100))
        assertNull(BatteryCare.percentage(10, 0))
        assertNull(BatteryCare.percentage(101, 100))
        val unknown = BatteryCare.from(null)
        assertNull(unknown.percent)
        assertNull(unknown.temperatureTenths)
        assertFalse(unknown.warning(BatteryCare.DEFAULT))
    }

    @Test fun temperatureWarningIsInclusiveAtEachConfiguredDegree() {
        assertEquals(40, BatteryCare.DEFAULT)
        for (limit in BatteryCare.range) {
            assertFalse(BatteryReading(temperatureTenths = limit * 10 - 1).hot(limit))
            assertTrue(BatteryReading(temperatureTenths = limit * 10).hot(limit))
        }
        val reading = BatteryReading(temperatureTenths = 401)
        assertTrue(reading.warning(40))
        assertFalse(reading.warning(41))
        assertFalse(BatteryReading(temperatureTenths = -11).hot(30))
    }

    @Test fun systemBatteryFaultsAndLowBatteryAreIndependentOfTemperature() {
        for (health in listOf(BatteryManager.BATTERY_HEALTH_COLD, BatteryManager.BATTERY_HEALTH_DEAD,
            BatteryManager.BATTERY_HEALTH_OVERHEAT, BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE,
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE)) {
            val reading = BatteryReading(health = health)
            assertTrue(reading.abnormal)
            assertTrue(reading.warning(50))
            assertFalse(reading.hot(50))
        }
        assertTrue(BatteryReading(low = true).warning(40))
        assertFalse(BatteryReading(health = BatteryManager.BATTERY_HEALTH_GOOD).warning(40))
        assertFalse(BatteryReading(present = false).warning(40))
    }

    @Test fun chargeControlRequiresTheSpecificSystemPackageAndEnabledExportedPage() {
        val parts = "org.lineageos.lineageparts"
        assertTrue(BatteryPage.CONTROL.accepts(parts, true, true, true))
        assertFalse(BatteryPage.CONTROL.accepts("other.vendor", true, true, true))
        for (page in BatteryPage.entries) {
            assertFalse(page.accepts(parts, false, true, true))
            assertFalse(page.accepts(parts, true, false, true))
            assertFalse(page.accepts(parts, true, true, false))
        }
        assertTrue(BatteryPage.BATTERY.accepts("other.vendor", true, true, true))
    }
}
