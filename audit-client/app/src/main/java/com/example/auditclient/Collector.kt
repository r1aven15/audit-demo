package com.example.auditclient

import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Собирает один снимок состояния устройства для отправки на сервер.
 * Только чтение открытых системных API, никаких обходов индикаторов.
 */
object Collector {

    private const val TAG = "AuditClient"

    private val DANGEROUS_PERMISSIONS = linkedMapOf(
        "android.permission.CAMERA" to "CAMERA",
        "android.permission.RECORD_AUDIO" to "MIC",
        "android.permission.ACCESS_FINE_LOCATION" to "LOCATION",
        "android.permission.ACCESS_COARSE_LOCATION" to "LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION" to "LOCATION",
        "android.permission.SEND_SMS" to "SMS",
        "android.permission.READ_SMS" to "SMS",
        "android.permission.RECEIVE_SMS" to "SMS",
        "android.permission.READ_CONTACTS" to "CONTACTS",
        "android.permission.WRITE_CONTACTS" to "CONTACTS",
        "android.permission.CALL_PHONE" to "CALL",
        "android.permission.READ_CALL_LOG" to "CALL",
        "android.permission.READ_PHONE_STATE" to "CALL"
    )

    fun collect(context: Context): JSONObject {
        val report = JSONObject()
        report.put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        report.put("android", Build.VERSION.RELEASE)
        report.put("battery", batteryPercent(context))
        report.put("apps", collectApps(context))
        report.put("admins", collectAdmins(context))
        report.put("notifAccess", hasNotificationAccess(context))
        report.put("accessibility", accessibilityServices(context))
        report.put("usageAccess", hasUsageAccess(context))
        report.put("notifications", JSONArray().apply {
            NotifListener.snapshot().forEach { put(it) }
        })
        report.put("ts", System.currentTimeMillis())
        return report
    }

    private fun batteryPercent(context: Context): Int {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (capacity in 0..100) return capacity

        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) level * 100 / scale else -1
    }

    @Suppress("DEPRECATION")
    private fun collectApps(context: Context): JSONArray {
        val pm = context.packageManager
        val rows = mutableListOf<JSONObject>()
        val installed = try {
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        } catch (e: Exception) {
            Log.e(TAG, "getInstalledPackages failed", e)
            emptyList()
        }

        for (info in installed) {
            val requested = info.requestedPermissions ?: continue
            val hits = requested.mapNotNull { DANGEROUS_PERMISSIONS[it] }.distinct()
            if (hits.isEmpty()) continue

            val label = try {
                info.applicationInfo.loadLabel(pm).toString()
            } catch (e: Exception) {
                info.packageName
            }

            rows += JSONObject().apply {
                put("name", label)
                put("pkg", info.packageName)
                put("perms", JSONArray().apply { hits.forEach { put(it) } })
            }
        }

        rows.sortBy { it.optString("name").lowercase() }
        return JSONArray().apply { rows.forEach { put(it) } }
    }

    private fun collectAdmins(context: Context): JSONArray {
        val result = JSONArray()
        try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val admins: List<ComponentName> = dpm.activeAdmins ?: emptyList()
            admins.forEach { result.put(it.flattenToString()) }
        } catch (e: Exception) {
            Log.e(TAG, "activeAdmins failed", e)
        }
        return result
    }

    fun hasNotificationAccess(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val expected = ComponentName(context, NotifListener::class.java)
        return enabled.split(':')
            .mapNotNull { ComponentName.unflattenFromString(it) }
            .any { it == expected }
    }

    private fun accessibilityServices(context: Context): String =
        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean = try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        Log.e(TAG, "usage access check failed", e)
        false
    }
}
