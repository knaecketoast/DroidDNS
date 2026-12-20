package io.droiddns.app

import android.os.BatteryManager
import org.junit.Assert.*
import org.junit.Test

class BatteryAlertsTest {
    @Test fun warnAtThresholdAndRearmOnlyAfterCooling() {
        val limit = 40
        val hot = BatteryReading(temperatureTenths = 400)
        val justBelow = hot.copy(temperatureTenths = 399)
        assertNull(BatteryAlert.next(justBelow, limit, null))
        assertEquals(BatteryAlert.HOT, BatteryAlert.next(hot, limit, null))
        assertEquals(BatteryAlert.HOT, BatteryAlert.next(justBelow, limit, BatteryAlert.HOT))
        assertNull(BatteryAlert.next(hot.copy(temperatureTenths = 380), limit, BatteryAlert.HOT))
        assertNull(BatteryAlert.next(hot, 41, null))
    }

    @Test fun androidFaultHasPriorityOverHeatAndLowCharge() {
        val reading = BatteryReading(low = true, temperatureTenths = 420,
            health = BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE)
        assertEquals(BatteryAlert.FAULT, BatteryAlert.next(reading, 40, BatteryAlert.HOT))
        assertEquals(BatteryAlert.HOT, BatteryAlert.next(reading.copy(health = BatteryManager.BATTERY_HEALTH_GOOD), 40, null))
        assertEquals(BatteryAlert.LOW, BatteryAlert.next(BatteryReading(low = true), 40, null))
        assertNull(BatteryAlert.next(reading.copy(present = false), 40, BatteryAlert.FAULT))
        assertNull(BatteryAlert.next(BatteryReading(), 40, BatteryAlert.HOT))
    }
}
