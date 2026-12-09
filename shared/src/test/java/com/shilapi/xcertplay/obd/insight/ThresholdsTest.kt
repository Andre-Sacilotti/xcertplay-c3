package com.shilapi.xcertplay.obd.insight

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Defaults follow the fan measured on the C3 (stage 2 at 104-105 °C). */
class ThresholdsTest {
    @Test fun defaultsSitAboveTheMeasuredFan() {
        val thresholds = AlertThresholds()
        assertEquals(108.0, thresholds.coolantWarnC, 0.0)
        assertEquals(112.0, thresholds.coolantCriticalC, 0.0)
        assertEquals(106.0, thresholds.fanSuspectC, 0.0)
    }

    @Test fun legacyValuesFromTheFirstBuildMoveToTheMeasuredOnes() {
        val legacy = CarInsights(
            InsightSettings(
                thresholds = AlertThresholds(coolantWarnC = 105.0, coolantCriticalC = 110.0, fanSuspectC = 103.0),
            ),
        )
        assertTrue(legacy.migrateLegacyCoolantThresholds())
        assertEquals(108.0, legacy.settings.thresholds.coolantWarnC, 0.0)
        assertEquals(112.0, legacy.settings.thresholds.coolantCriticalC, 0.0)
        assertEquals(106.0, legacy.settings.thresholds.fanSuspectC, 0.0)
        // Running it again does nothing.
        assertFalse(legacy.migrateLegacyCoolantThresholds())
    }

    @Test fun aCustomSettingIsLeftAlone() {
        val custom = CarInsights(InsightSettings(thresholds = AlertThresholds(coolantWarnC = 104.0)))
        assertFalse(custom.migrateLegacyCoolantThresholds())
        assertEquals(104.0, custom.settings.thresholds.coolantWarnC, 0.0)
    }
}
