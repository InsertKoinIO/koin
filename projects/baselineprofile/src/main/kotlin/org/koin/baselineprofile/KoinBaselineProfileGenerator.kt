package org.koin.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KoinBaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(
            packageName = "org.koin.baselineprofile.app",
            includeInStartupProfile = false,
        ) {
            pressHome()
            startActivityAndWait()

            device.wait(Until.hasObject(By.text("ready")), 5_000)
            device.findObject(By.text("resolve_more"))?.click()
            device.wait(Until.hasObject(By.textStartsWith("resolved:")), 5_000)
        }
    }
}
