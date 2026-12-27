package com.blizzard225.wallpapersetter

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], qualifiers = "land")
class HostSystemConfigTest {
    private fun withHost(active: Boolean, check: (Activity, HostSystemConfig) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        activity.setTheme(R.style.Theme_WallpaperTool)
        activity.setContentView(R.layout.card_host_system)
        val config = HostSystemConfig(activity) { active }
        try {
            config.setup()
            check(activity, config)
        } finally {
            config.teardown()
            controller.pause().stop().destroy()
        }
    }

    @Test fun manualTabletResolutionSurvivesReopeningAndPresetStillWorks() {
        withHost(active = false) { screen, config ->
            screen.findViewById<RadioGroup>(R.id.rgHost).check(R.id.rbHostOs4)
            screen.findViewById<RadioGroup>(R.id.rgDevice).check(R.id.rbDeviceTablet)
            screen.findViewById<RadioGroup>(R.id.rgRes).check(R.id.rbResCustom)
            screen.findViewById<EditText>(R.id.editResWidth).setText("2880")
            screen.findViewById<EditText>(R.id.editResHeight).setText("1800")
            assertArrayEquals(intArrayOf(2880, 1800), config.requireExpandResolution())
        }
        withHost(active = false) { screen, config ->
            assertEquals(4, config.hostSystem)
            assertEquals(HostSystemConfig.DEVICE_TABLET, config.deviceType)
            assertFalse(config.tabletPreset)
            assertArrayEquals(intArrayOf(2880, 1800), config.requireExpandResolution())
            screen.findViewById<RadioGroup>(R.id.rgRes).check(R.id.rbResPreset)
            assertArrayEquals(intArrayOf(3200, 2136), config.requireExpandResolution())
        }
    }

    @Test fun activeModuleDisplaysVersionFromHostBroadcast() {
        withHost(active = true) { screen, _ ->
            val status = screen.findViewById<TextView>(R.id.tvHostWorking)
            assertEquals(screen.getString(R.string.working_unselected), status.text)
            screen.sendBroadcast(Intent(AppContracts.ACTION_WALLPAPER_STATE)
                .setPackage(screen.packageName).putExtra("host_os4", 1))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(screen.getString(R.string.working_status, "HyperOS4"), status.text)
        }
    }
}
