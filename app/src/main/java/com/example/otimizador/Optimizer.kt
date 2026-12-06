package com.example.otimizador

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Environment
import android.os.Process
import android.os.StatFs

data class RamInfo(val totalMb: Long, val availMb: Long)
data class BatteryInfo(val level: Int, val tempC: Float, val charging: Boolean)
data class StorageInfo(val totalGb: Float, val freeGb: Float)

object Optimizer {

    fun ram(ctx: Context): RamInfo {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        return RamInfo(mi.totalMem / 1_048_576, mi.availMem / 1_048_576)
    }

    fun battery(ctx: Context): BatteryInfo {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        return BatteryInfo(level * 100 / scale, temp, charging)
    }

    fun storage(): StorageInfo {
        val st = StatFs(Environment.getDataDirectory().path)
        val gb = 1_073_741_824f
        return StorageInfo(st.totalBytes / gb, st.availableBytes / gb)
    }

    fun hasUsageAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = ops.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
        )
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun cleanBackground(ctx: Context): Int {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        val recent = usm.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY, now - 24 * 60 * 60 * 1000, now
        ) ?: return 0

        val pkgs = recent.map { it.packageName }
            .distinct()
            .filter { it != ctx.packageName && isUserApp(ctx, it) }

        pkgs.forEach { am.killBackgroundProcesses(it) }
        return pkgs.size
    }

    private fun isUserApp(ctx: Context, pkg: String): Boolean = runCatching {
        val flags = ctx.packageManager.getApplicationInfo(pkg, 0).flags
        flags and ApplicationInfo.FLAG_SYSTEM == 0
    }.getOrDefault(false)

    fun clearOwnCache(ctx: Context): Boolean = ctx.cacheDir.deleteRecursively()
}
