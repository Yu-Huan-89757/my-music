package com.himusic.player

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * Background-playback survival helpers for aggressive OEM ROMs.
 *
 * Honor MagicOS and OPPO ColorOS ignore stock Android background rules: they
 * freeze or kill apps that are not explicitly whitelisted. No amount of
 * foreground-service code can override that, so we guide the user to the two
 * switches that actually matter on those devices.
 */
object BatteryOptimizationHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.getSystemService(PowerManager::class.java) ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * Opens the system "ignore battery optimizations" dialog. Falls back to the
     * app-details screen when the ROM has replaced this dialog.
     */
    fun requestIgnoreBatteryOptimizations(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return

        val direct = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        )

        val ok = runCatching {
            context.startActivity(direct)
            true
        }.getOrDefault(false)

        if (!ok) {
            openAppDetails(context)
        }
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    /**
     * Vendor-specific autostart / background-management screens. These intents
     * are unofficial and change between ROM versions, so each is attempted
     * defensively and we fall back to the app details page.
     */
    fun openAutostartSettings(context: Context) {
        val candidates = buildList {
            // Honor / Huawei (MagicOS is Huawei-derived)
            add(Component("com.hihonor.systemmanager",
                "com.hihonor.systemmanager.appcontrol.activity.StartupNormalAppActivity"))
            add(Component("com.hihonor.systemmanager",
                "com.hihonor.systemmanager.ui.application.StartupAppActivity"))
            add(Component("com.huawei.systemmanager",
                "com.huawei.systemmanager.appcontrol.activity.StartupNormalAppActivity"))
            add(Component("com.huawei.systemmanager",
                "com.huawei.systemmanager.appcontrol.activity.StartupNormalAppActivity"))
            // OPPO / OnePlus / realme (ColorOS)
            add(Component("com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppActivity"))
            add(Component("com.coloros.safecenter",
                "com.coloros.safecenter.permission.startupmanager.ui.AppStartupManagerActivity"))
            add(Component("com.coloros.ophmgr",
                "com.coloros.ophmgr.ui.appfunctions.autostartup.AutoStartupActivity"))
            add(Component("com.oplus.safecenter",
                "com.oplus.safecenter.permission.startup.StartupAppActivity"))
            // Generic
            add(Component("com.android.settings",
                "com.android.settings.Settings\$ManageApplicationsActivity"))
        }

        for (c in candidates) {
            val intent = Intent().apply {
                setComponent(c.packageName, c.className)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) return
        }

        openAppDetails(context)
    }

    private data class Component(val packageName: String, val className: String)
}
