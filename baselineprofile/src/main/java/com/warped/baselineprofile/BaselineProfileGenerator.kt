package com.warped.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Baseline Profile generator (PERF-16).
 *
 * Drives the app's critical user journey so ART pre-compiles the startup +
 * chat path into the release Baseline Profile:
 *
 * 1. Cold start (`pressHome` + `startActivityAndWait`, `includeInStartupProfile = true`)
 * 2. Fresh-install wizard dismissal ("Skip all" -> confirm "Skip" in the "Skip wizard" dialog;
 *    no-op on later runs where the wizard is already complete)
 * 3. Wait for the chat screen (model-picker chevron, contentDescription "Select model")
 * 4. Scroll the chat list (no-op on an empty conversation — the scrollable is absent then)
 * 5. Open the model picker ("Select model") and return (covers the selector destination)
 *
 * Generate on a connected device (Android 14+, no root needed):
 *   ./gradlew :app:generateReleaseBaselineProfile
 * The plugin writes the result into app/src/release/generated/baselineProfiles/
 * (committed), which is merged into the release build.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(
            packageName = "com.warped.app",
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()

            dismissWizardIfPresent()

            // Critical journey: chat list visible.
            device.wait(Until.hasObject(By.desc("Select model")), 5_000)

            // Scroll the chat list when it is scrollable (non-empty conversation).
            val scrollable = UiScrollable(UiSelector().scrollable(true))
            if (scrollable.exists()) {
                repeat(3) { scrollable.flingForward() }
                repeat(3) { scrollable.flingBackward() }
            }

            // Drawer (conversation list) open/close.
            device.findObject(By.desc("Open drawer"))?.let {
                it.click()
                device.waitForIdle()
                device.pressBack()
                device.waitForIdle()
            }

            // Image templates sheet (only on devices that support local image generation).
            device.findObject(By.text("Create an image"))?.let {
                it.click()
                device.wait(Until.hasObject(By.text("Templates")), 3_000)
                device.findObject(By.text("Templates"))?.click()
                device.waitForIdle()
                device.pressBack()
                device.waitForIdle()
            }

            // Open the model picker, let it settle, return to chat.
            device.findObject(By.desc("Select model"))?.click()
            device.waitForIdle()
            device.pressBack()
            device.wait(Until.hasObject(By.desc("Select model")), 5_000)
        }
    }

    /**
     * Fresh installs land on the onboarding wizard (NavGraph navigates to
     * Screen.Wizard while `isWizardComplete == false`). Dismiss it via the
     * "Skip all" TopAppBar action + the "Skip" confirm button so the profile
     * covers the real post-wizard startup path. No-op when the wizard is
     * already complete (texts absent).
     */
    private fun androidx.benchmark.macro.MacrobenchmarkScope.dismissWizardIfPresent() {
        val skipAll = device.findObject(By.text("Skip all"))
        if (skipAll != null) {
            skipAll.click()
            device.wait(Until.hasObject(By.text("Skip wizard")), 5_000)
            device.findObject(By.text("Skip"))?.click()
        }
    }
}
