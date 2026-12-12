package com.androllm.app

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * Synchronizes the active launcher `<activity-alias>` with the device's system-wide
 * Light/Dark mode, completely independent of AndroLLM's internal theme preference.
 */
object LauncherIconManager {

    private const val ALIAS_LIGHT = "com.androllm.app.MainActivityLight"
    private const val ALIAS_DARK = "com.androllm.app.MainActivityDark"

    fun syncWithSystemTheme(context: Context, configuration: Configuration = context.resources.configuration) {
        val isSystemDark =
            (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        val pm = context.packageManager
        val lightComponent = ComponentName(context.packageName, ALIAS_LIGHT)
        val darkComponent = ComponentName(context.packageName, ALIAS_DARK)

        val desiredLightState = if (isSystemDark) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        val desiredDarkState = if (isSystemDark) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }

        // Enable the target alias first, then disable the other so a launcher entry always exists.
        if (isSystemDark) {
            if (pm.getComponentEnabledSetting(darkComponent) != desiredDarkState) {
                pm.setComponentEnabledSetting(darkComponent, desiredDarkState, PackageManager.DONT_KILL_APP)
            }
            if (pm.getComponentEnabledSetting(lightComponent) != desiredLightState) {
                pm.setComponentEnabledSetting(lightComponent, desiredLightState, PackageManager.DONT_KILL_APP)
            }
        } else {
            if (pm.getComponentEnabledSetting(lightComponent) != desiredLightState) {
                pm.setComponentEnabledSetting(lightComponent, desiredLightState, PackageManager.DONT_KILL_APP)
            }
            if (pm.getComponentEnabledSetting(darkComponent) != desiredDarkState) {
                pm.setComponentEnabledSetting(darkComponent, desiredDarkState, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
